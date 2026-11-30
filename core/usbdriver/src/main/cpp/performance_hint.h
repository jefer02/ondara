#pragma once

#include <array>
#include <atomic>
#include <cerrno>
#include <cstdint>
#include <dlfcn.h>
#include <poll.h>
#include <pthread.h>
#include <sys/eventfd.h>
#include <unistd.h>
#include <android/performance_hint.h>

namespace ondara::usb {

// ADPF puede entrar en Binder. Un auxiliar hace todas las llamadas de plataforma;
// el hilo ISO publica mediciones en una cola SPSC fija sin esperar al servicio.
class PerformanceHint {
public:
    void start(int32_t tid, int64_t targetNs) {
        library_ = dlopen("libandroid.so", RTLD_NOW | RTLD_LOCAL);
        if (!library_) return;
        auto manager = symbol<APerformanceHintManager* (*)()>("APerformanceHint_getManager");
        auto create = symbol<APerformanceHintSession* (*)(APerformanceHintManager*, const int32_t*, size_t, int64_t)>(
            "APerformanceHint_createSession");
        report_ = symbol<decltype(report_)>("APerformanceHint_reportActualWorkDuration");
        close_ = symbol<decltype(close_)>("APerformanceHint_closeSession");
        if (!manager || !create || !report_ || !close_) return;
        auto* service = manager();
        if (!service || !(session_ = create(service, &tid, 1, targetNs))) return;
        fd_ = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
        if (fd_ >= 0 && pthread_create(&worker_, nullptr, consume, this) == 0)
            enabled_.store(true, std::memory_order_release);
    }

    void record(int64_t ns) {
        if (!enabled_.load(std::memory_order_acquire)) return;
        unsigned w = write_.load(std::memory_order_relaxed);
        if (w - read_.load(std::memory_order_acquire) == queue_.size()) return;
        queue_[w % queue_.size()] = ns;
        write_.store(w + 1, std::memory_order_release);
        signal();
    }

    ~PerformanceHint() {
        if (enabled_.load()) {
            stop_.store(true);
            signal();
            pthread_join(worker_, nullptr);
        }
        if (fd_ >= 0) ::close(fd_);
        if (session_) close_(session_);
        if (library_) dlclose(library_);
    }

private:
    template<class T> T symbol(const char* name) { return reinterpret_cast<T>(dlsym(library_, name)); }
    void signal() {
        const uint64_t one = 1;
        while (::write(fd_, &one, sizeof(one)) < 0 && errno == EINTR) {}
    }
    static void* consume(void* self) {
        auto& hint = *static_cast<PerformanceHint*>(self);
        while (!hint.stop_.load()) {
            pollfd pfd{hint.fd_, POLLIN, 0};
            if (poll(&pfd, 1, -1) < 0) continue;
            uint64_t ignored;
            (void)::read(hint.fd_, &ignored, sizeof(ignored));
            unsigned r = hint.read_.load(std::memory_order_relaxed);
            while (r != hint.write_.load(std::memory_order_acquire)) {
                hint.report_(hint.session_, hint.queue_[r % hint.queue_.size()]);
                hint.read_.store(++r, std::memory_order_release);
            }
        }
        return nullptr;
    }
    void* library_ = nullptr;
    APerformanceHintSession* session_ = nullptr;
    int (*report_)(APerformanceHintSession*, int64_t) = nullptr;
    void (*close_)(APerformanceHintSession*) = nullptr;
    pthread_t worker_{};
    int fd_ = -1;
    std::atomic<bool> enabled_{false}, stop_{false};
    std::array<int64_t, 256> queue_{};
    std::atomic<unsigned> read_{0}, write_{0};
};

}  // namespace ondara::usb
