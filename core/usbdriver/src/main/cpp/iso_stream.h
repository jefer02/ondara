#pragma once

#include "iso_packetizer.h"
#include "pcm_ring.h"

#include <array>
#include <atomic>
#include <condition_variable>
#include <memory>
#include <mutex>
#include <pthread.h>

struct usbdevfs_urb;

namespace ondara::usb {

struct Config {
    int fd;
    int endpoint;
    int maxPacketBytes;
    bool highSpeed;
    int interval;
    int sampleRate;
    int frameBytes;
    int feedbackEndpoint;  // 0 si no hay realimentación explícita.
    int feedbackInterval;
    int bufferMs;
};

struct Stats {
    uint64_t underruns;
    int64_t feedbackRate16;
    uint64_t urbErrors;
};

class IsoStream {
public:
    explicit IsoStream(Config config);
    ~IsoStream();

    int start(int urbCount, int urbDurationMs);
    size_t write(const uint8_t* data, size_t size);
    size_t bufferedBytes() const { return ring_.bufferedBytes(); }
    uint64_t playedFrames() const { return playedFrames_.load(std::memory_order_relaxed); }
    void setPaused(bool paused);
    void flush();
    Stats stats() const;
    int error() const { return error_.load(std::memory_order_acquire); }

private:
    static constexpr int kMaxUrbsPerEndpoint = 16;
    static constexpr int kMaxPacketsPerUrb = 128;
    enum class Control { None, Pause, Resume, Flush };

    struct Transfer {
        std::unique_ptr<usbdevfs_urb, decltype(&std::free)> urb{nullptr, std::free};
        std::unique_ptr<uint8_t[]> data;
        std::array<unsigned int, kMaxPacketsPerUrb> realBytes{};
        uint64_t generation = 0;
        bool inFlight = false;

        bool allocate(int endpoint, int packets, int bytesPerPacket);
        bool isFeedback() const;
    };

    int prepare(int urbCount, int urbDurationMs);
    static void* entry(void* stream);
    void run();
    int prime();
    int submit(Transfer& transfer);
    void fillOutput(Transfer& transfer);
    void reapReady();
    Transfer* findTransfer(const usbdevfs_urb* urb);
    void complete(Transfer& transfer);
    void applyFeedback(const uint8_t* data, size_t size);
    void cancelAndDrain();
    void fail(int error);
    void wake();
    void request(Control command);
    void applyControl();

    const Config config_;
    IsoPacketizer packetizer_;
    PcmRing ring_;
    std::array<Transfer, 2 * kMaxUrbsPerEndpoint> transfers_;
    size_t transferCount_ = 0;
    size_t inFlight_ = 0;
    unsigned int feedbackBytes_ = 4;
    int fd_ = -1;
    int wakeFd_ = -1;
    pthread_t thread_{};
    bool startedThread_ = false;

    // Los controles esperan confirmación. El hilo no toma el mutex si no hay un comando pendiente.
    std::mutex controlMutex_;
    std::condition_variable controlDone_;
    std::atomic<Control> control_{Control::None};
    int startupResult_ = -1;
    bool finished_ = false;
    std::atomic<bool> stopping_{false};
    bool paused_ = false;
    uint64_t generation_ = 0;
    unsigned int outputErrorStreak_ = 0;
    unsigned int feedbackErrorStreak_ = 0;

    std::atomic<int> error_{0};
    std::atomic<uint64_t> playedFrames_{0};
    std::atomic<uint64_t> underruns_{0};
    std::atomic<int64_t> feedbackRate16_{0};
    std::atomic<uint64_t> urbErrors_{0};
};

}  // namespace ondara::usb
