#include "iso_stream.h"

#include <cerrno>
#include <climits>
#include <fcntl.h>
#include <linux/usbdevice_fs.h>
#include <new>
#include <poll.h>
#include <sys/eventfd.h>
#include <sys/ioctl.h>
#include <sys/resource.h>
#include <unistd.h>

namespace ondara::usb {
namespace {

constexpr unsigned int kMaxConsecutiveErrors = 50;
constexpr int kCompletionTimeoutMs = 2000;
constexpr int kFeedbackPacketBytes = 4;

int usbIoctl(int fd, unsigned long request, void* argument) {
    int result;
    do {
        result = ::ioctl(fd, request, argument);
    } while (result < 0 && errno == EINTR);
    return result < 0 ? errno : 0;
}

bool disconnected(int error) { return error == ENODEV || error == ESHUTDOWN; }

void raisePriority() {
    sched_param priority{};
    priority.sched_priority = sched_get_priority_min(SCHED_FIFO);
    if (pthread_setschedparam(pthread_self(), SCHED_FIFO, &priority) != 0) {
        // Linux aplica nice al hilo actual. Ambas prioridades dependen de los permisos.
        setpriority(PRIO_PROCESS, 0, -19);
    }
}

}  // namespace

bool IsoStream::Transfer::allocate(int endpoint, int packets, int bytesPerPacket) {
    // El ABI exige un descriptor contiguo por paquete justo después de la URB.
    urb.reset(static_cast<usbdevfs_urb*>(
        std::calloc(1, sizeof(usbdevfs_urb) + packets * sizeof(usbdevfs_iso_packet_desc))));
    data.reset(new (std::nothrow) uint8_t[packets * bytesPerPacket]);
    if (!urb || !data) return false;
    urb->type = USBDEVFS_URB_TYPE_ISO;
    urb->endpoint = static_cast<unsigned char>(endpoint);
    // El controlador USB encadena las URB al mantener la cola del endpoint llena.
    urb->flags = USBDEVFS_URB_ISO_ASAP;
    urb->buffer = data.get();
    urb->number_of_packets = packets;
    return true;
}

bool IsoStream::Transfer::isFeedback() const { return (urb->endpoint & 0x80) != 0; }

IsoStream::IsoStream(Config config)
    : config_(config), packetizer_(config.sampleRate, config.highSpeed, config.interval) {}

IsoStream::~IsoStream() {
    if (startedThread_) {
        stopping_.store(true, std::memory_order_release);
        wake();
        pthread_join(thread_, nullptr);
    }
    if (wakeFd_ >= 0) ::close(wakeFd_);
    if (fd_ >= 0) ::close(fd_);
}

int IsoStream::prepare(int urbCount, int urbDurationMs) {
    if (config_.fd < 0 || config_.endpoint < 1 || config_.endpoint > 0x0f ||
        config_.sampleRate <= 0 || config_.frameBytes <= 0 || config_.bufferMs <= 0 ||
        config_.interval < 1 || config_.interval > (config_.highSpeed ? 4 : 1) ||
        urbCount < 2 || urbCount > kMaxUrbsPerEndpoint || urbDurationMs < 1 || urbDurationMs > 16) {
        return EINVAL;
    }
    const bool feedback = config_.feedbackEndpoint != 0;
    if (feedback && (config_.feedbackEndpoint < 0x81 || config_.feedbackEndpoint > 0x8f ||
                     config_.feedbackInterval < 1 || config_.feedbackInterval > 16)) {
        return EINVAL;
    }
    if (config_.maxPacketBytes <= 0 ||
        config_.maxPacketBytes > (config_.highSpeed ? 3072 : 1023) ||
        packetizer_.maxFrames() > config_.maxPacketBytes / config_.frameBytes) {
        return EMSGSIZE;
    }
    const int64_t frames = (static_cast<int64_t>(config_.sampleRate) * config_.bufferMs + 999) / 1000;
    if (frames > (INT_MAX / 2) / config_.frameBytes) return EINVAL;
    if (!ring_.allocate(static_cast<size_t>(frames) * config_.frameBytes)) return ENOMEM;

    // dup comparte la sesión usbfs y sus interfaces reclamadas, y evita reutilizar un fd cerrado.
    fd_ = fcntl(config_.fd, F_DUPFD_CLOEXEC, 0);
    if (fd_ < 0) return errno;
    wakeFd_ = eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK);
    if (wakeFd_ < 0) return errno;

    const int outPackets = std::max(1, urbDurationMs * packetizer_.packetsPerSecond() / 1000);
    const int ticksPerMs = config_.highSpeed ? 8 : 1;
    int feedbackPackets = 0;
    if (feedback) {
        const int ticksPerFeedback = 1 << (config_.feedbackInterval - 1);
        feedbackPackets = std::max(1, urbDurationMs * ticksPerMs / ticksPerFeedback);
    }
    // Se envía primero la realimentación, que puede empezar a llegar al iniciar la salida.
    for (int i = 0; feedback && i < urbCount; ++i) {
        if (!transfers_[transferCount_++].allocate(config_.feedbackEndpoint, feedbackPackets, kFeedbackPacketBytes)) {
            return ENOMEM;
        }
    }
    for (int i = 0; i < urbCount; ++i) {
        if (!transfers_[transferCount_++].allocate(config_.endpoint, outPackets, config_.maxPacketBytes)) {
            return ENOMEM;
        }
    }
    return 0;
}

int IsoStream::start(int urbCount, int urbDurationMs) {
    const int result = prepare(urbCount, urbDurationMs);
    if (result != 0) return result;
    const int threadResult = pthread_create(&thread_, nullptr, entry, this);
    if (threadResult != 0) return threadResult;
    startedThread_ = true;

    // start solo confirma tras comprobar que el kernel acepta las URB iniciales.
    std::unique_lock lock(controlMutex_);
    controlDone_.wait(lock, [this] { return startupResult_ >= 0; });
    return startupResult_;
}

void* IsoStream::entry(void* stream) {
    static_cast<IsoStream*>(stream)->run();
    return nullptr;
}

void IsoStream::run() {
    raisePriority();
    const int result = prime();
    {
        std::lock_guard lock(controlMutex_);
        startupResult_ = result;
        controlDone_.notify_all();
    }
    if (result != 0) fail(result);

    while (!stopping_.load(std::memory_order_acquire) && error() == 0) {
        applyControl();
        // En usbfs POLLOUT indica URB completadas; eventfd despierta para un control o cierre.
        pollfd fds[] = {{fd_, POLLOUT, 0}, {wakeFd_, POLLIN, 0}};
        const int ready = poll(fds, 2, kCompletionTimeoutMs);
        if (ready < 0 && errno == EINTR) continue;
        if (ready <= 0) {
            fail(ready == 0 ? ETIMEDOUT : errno);
            break;
        }
        if (fds[1].revents & POLLIN) {
            uint64_t ignored;
            while (::read(wakeFd_, &ignored, sizeof(ignored)) < 0 && errno == EINTR) {}
            applyControl();
        }
        if (fds[0].revents & (POLLHUP | POLLERR | POLLNVAL)) {
            fail(ENODEV);
            break;
        }
        if (fds[0].revents & POLLOUT) reapReady();
    }
    cancelAndDrain();
    {
        std::lock_guard lock(controlMutex_);
        finished_ = true;
        controlDone_.notify_all();
    }
}

int IsoStream::prime() {
    // Verifica el permiso de recolección antes de entregar memoria al kernel.
    usbdevfs_urb* completed = nullptr;
    const int ready = usbIoctl(fd_, USBDEVFS_REAPURBNDELAY, &completed);
    if (ready != EAGAIN) return ready == 0 ? EBUSY : ready;
    // Una URB propia aún no enviada debe dar EINVAL; comprueba también el permiso de cancelación.
    const int discard = usbIoctl(fd_, USBDEVFS_DISCARDURB, transfers_[0].urb.get());
    if (discard != EINVAL) return discard == 0 ? EBUSY : discard;

    for (size_t i = 0; i < transferCount_; ++i) {
        auto& transfer = transfers_[i];
        int result = submit(transfer);
        // Algunos DAC FS anuncian un máximo de 3 bytes. Se intenta 4 primero para
        // aceptar también los FS que envían 16.16. usbcore devuelve EMSGSIZE si no cabe.
        if (i == 0 && transfer.isFeedback() && !config_.highSpeed && result == EMSGSIZE) {
            feedbackBytes_ = 3;
            result = submit(transfer);
        }
        if (result != 0) return result;
    }
    return 0;
}

int IsoStream::submit(Transfer& transfer) {
    auto& urb = *transfer.urb;
    urb.start_frame = 0;
    if (transfer.isFeedback()) {
        urb.buffer_length = urb.number_of_packets * feedbackBytes_;
        for (int i = 0; i < urb.number_of_packets; ++i) {
            urb.iso_frame_desc[i] = {feedbackBytes_, 0, 0};
        }
    } else {
        fillOutput(transfer);
    }
    // SUBMITURB entrega el buffer y las longitudes al kernel. La dirección de la URB
    // se usa para identificarla al recogerla o cancelarla; se mantiene estable.
    const int result = usbIoctl(fd_, USBDEVFS_SUBMITURB, &urb);
    if (result == 0) {
        transfer.inFlight = true;
        ++inFlight_;
    }
    return result;
}

void IsoStream::fillOutput(Transfer& transfer) {
    auto& urb = *transfer.urb;
    transfer.generation = generation_;
    unsigned int offset = 0;
    unsigned int underruns = 0;
    // usbfs calcula los offsets ISO sumando las longitudes, sin huecos entre paquetes.
    for (int i = 0; i < urb.number_of_packets; ++i) {
        const unsigned int length = packetizer_.nextFrames() * config_.frameBytes;
        auto* packet = transfer.data.get() + offset;
        const auto copied = paused_ ? 0u : static_cast<unsigned int>(ring_.read(packet, length));
        std::memset(packet + copied, 0, length - copied);
        underruns += !paused_ && copied < length;
        transfer.realBytes[i] = copied;
        urb.iso_frame_desc[i] = {length, 0, 0};
        offset += length;
    }
    urb.buffer_length = offset;
    underruns_.fetch_add(underruns, std::memory_order_relaxed);
}

IsoStream::Transfer* IsoStream::findTransfer(const usbdevfs_urb* urb) {
    // No se dereferencia una dirección devuelta por usbfs hasta comprobar que es propia.
    for (size_t i = 0; i < transferCount_; ++i) {
        auto& transfer = transfers_[i];
        if (transfer.inFlight && transfer.urb.get() == urb) {
            transfer.inFlight = false;
            --inFlight_;
            return &transfer;
        }
    }
    return nullptr;
}

void IsoStream::reapReady() {
    while (!stopping_.load(std::memory_order_acquire) && error() == 0) {
        applyControl();
        // REAPURBNDELAY escribe el puntero a la URB completada y devuelve EAGAIN
        // si la cola está vacía. Así queda libre el hilo para atender el eventfd.
        usbdevfs_urb* completed = nullptr;
        const int result = usbIoctl(fd_, USBDEVFS_REAPURBNDELAY, &completed);
        if (result == EAGAIN) return;
        if (result != 0) {
            fail(result);
            return;
        }
        auto* transfer = findTransfer(completed);
        if (transfer == nullptr) {
            fail(EBUSY);
            return;
        }
        complete(*transfer);
        if (!stopping_.load(std::memory_order_acquire) && error() == 0) {
            const int submitResult = submit(*transfer);
            if (submitResult != 0) fail(submitResult);
        }
    }
}

void IsoStream::complete(Transfer& transfer) {
    const auto& urb = *transfer.urb;
    const bool feedback = transfer.isFeedback();
    int status = -urb.status;
    unsigned int offset = 0;
    uint64_t played = 0;
    for (int i = 0; i < urb.number_of_packets; ++i) {
        const auto& desc = urb.iso_frame_desc[i];
        if (desc.status != 0) {
            const int packetError = -static_cast<int>(desc.status);
            if (status == 0 || disconnected(packetError)) status = packetError;
        } else if (feedback) {
            if (urb.status == 0 && desc.actual_length <= desc.length) {
                applyFeedback(transfer.data.get() + offset, desc.actual_length);
            }
        } else {
            if (transfer.generation == generation_) {
                played += std::min(transfer.realBytes[i], desc.actual_length) / config_.frameBytes;
            }
            if (desc.actual_length != desc.length && status == 0) status = EIO;
        }
        offset += desc.length;
    }
    playedFrames_.fetch_add(played, std::memory_order_relaxed);
    auto& streak = feedback ? feedbackErrorStreak_ : outputErrorStreak_;
    if (status == 0 && urb.error_count == 0) {
        streak = 0;
    } else {
        urbErrors_.fetch_add(1, std::memory_order_relaxed);
        if (++streak > kMaxConsecutiveErrors || disconnected(status)) {
            fail(status != 0 ? status : EIO);
        }
    }
}

void IsoStream::applyFeedback(const uint8_t* data, size_t size) {
    const int64_t rate16 = IsoPacketizer::decodeFeedback(data, size);
    // HS mide por microtrama, aunque el endpoint OUT se atienda cada varias
    // microtramas. bInterval de IN solo fija la cadencia de los informes.
    const int64_t perPacket = rate16 * (config_.highSpeed ? 1 << (config_.interval - 1) : 1);
    if (perPacket != 0 && packetizer_.applyFeedback(perPacket, config_.maxPacketBytes / config_.frameBytes)) {
        feedbackRate16_.store(perPacket, std::memory_order_relaxed);
    }
}

void IsoStream::cancelAndDrain() {
    for (size_t i = 0; i < transferCount_; ++i) {
        auto& transfer = transfers_[i];
        if (!transfer.inFlight) continue;
        // DISCARDURB cancela por dirección. EINVAL indica que ya salió de la cola
        // activa y aún queda por recoger. Tras desconectar, usbfs cancela la cola.
        const int result = usbIoctl(fd_, USBDEVFS_DISCARDURB, transfer.urb.get());
        if (result != 0 && result != EINVAL) fail(result);
    }
    while (inFlight_ != 0) {
        usbdevfs_urb* completed = nullptr;
        const int result = usbIoctl(fd_, USBDEVFS_REAPURBNDELAY, &completed);
        if (result == 0) {
            findTransfer(completed);
            continue;
        }
        if (result == EAGAIN) {
            // Normalmente DISCARD ya dejó una finalización. Si un kernel lo
            // pospone, permite que las últimas URB terminen sin hacer espera activa.
            pollfd fd{fd_, POLLOUT, 0};
            const int ready = poll(&fd, 1, kCompletionTimeoutMs);
            if ((ready > 0 && (fd.revents & POLLOUT)) || (ready < 0 && errno == EINTR)) continue;
            fail(ready == 0 ? ETIMEDOUT : (ready < 0 ? errno : ENODEV));
        } else {
            // ENODEV en REAP significa que ya no quedan finalizaciones accesibles.
            fail(result);
        }
        break;
    }
}

void IsoStream::fail(int error) {
    int noError = 0;
    error_.compare_exchange_strong(noError, error, std::memory_order_release, std::memory_order_relaxed);
}

void IsoStream::wake() {
    const uint64_t signal = 1;
    while (::write(wakeFd_, &signal, sizeof(signal)) < 0 && errno == EINTR) {}
}

void IsoStream::request(Control command) {
    std::unique_lock lock(controlMutex_);
    if (!finished_) {
        control_.store(command, std::memory_order_release);
        wake();
        controlDone_.wait(lock, [this] {
            return finished_ || control_.load(std::memory_order_acquire) == Control::None;
        });
    }
    if (finished_ && command == Control::Flush) {
        ring_.discard();
        playedFrames_.store(0, std::memory_order_relaxed);
    }
}

void IsoStream::applyControl() {
    if (control_.load(std::memory_order_acquire) == Control::None) return;
    std::lock_guard lock(controlMutex_);
    const auto command = control_.load(std::memory_order_relaxed);
    if (command == Control::Flush) {
        // JNI mantiene parado al productor hasta confirmar. Las URB antiguas
        // siguen en el bus, pero ya no cuentan para la posición nueva.
        ring_.discard();
        ++generation_;
        playedFrames_.store(0, std::memory_order_relaxed);
    } else {
        paused_ = command == Control::Pause;
    }
    control_.store(Control::None, std::memory_order_release);
    controlDone_.notify_all();
}

size_t IsoStream::write(const uint8_t* data, size_t size) {
    if (error() != 0) return 0;
    size -= size % config_.frameBytes;
    return ring_.write(data, size);
}

void IsoStream::setPaused(bool paused) { request(paused ? Control::Pause : Control::Resume); }
void IsoStream::flush() { request(Control::Flush); }

Stats IsoStream::stats() const {
    return {underruns_.load(std::memory_order_relaxed), feedbackRate16_.load(std::memory_order_relaxed),
            urbErrors_.load(std::memory_order_relaxed)};
}

}  // namespace ondara::usb
