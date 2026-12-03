#pragma once

#include <algorithm>
#include <cstddef>
#include <cstdint>

namespace ondara::usb {

// Mismo acumulador racional que IsoPacketizer.kt, en O(1) por paquete.
class IsoPacketizer {
public:
    IsoPacketizer(int sampleRate, bool highSpeed, int interval)
        : packetsPerSecond_(highSpeed ? 8000 >> (std::clamp(interval, 1, 4) - 1) : 1000),
          nominal_(static_cast<int64_t>(sampleRate) * kFixedOne), rateNum_(nominal_),
          unit_(packetsPerSecond_ * kFixedOne) {}

    int packetsPerSecond() const { return packetsPerSecond_; }
    int maxFrames() const { return static_cast<int>((rateNum_ + unit_ - 1) / unit_); }

    int nextFrames() {
        accumulator_ += rateNum_;
        const auto frames = accumulator_ / unit_;
        accumulator_ -= frames * unit_;
        return static_cast<int>(frames);
    }

    bool applyFeedback(int64_t framesPerPacket16, int limitFrames) {
        const auto divisor = 100LL * packetsPerSecond_;
        if (framesPerPacket16 < (nominal_ * 99 + divisor - 1) / divisor ||
            framesPerPacket16 > nominal_ * 101 / divisor ||
            framesPerPacket16 > limitFrames * kFixedOne) return false;
        // Media exponencial con peso 1/8. La fase del acumulador no cambia.
        rateNum_ += (framesPerPacket16 * packetsPerSecond_ - rateNum_) / 8;
        return true;
    }

    double clockDriftPpm() const { return (rateNum_ - nominal_) * 1e6 / nominal_; }

    static int64_t decodeFeedback(const uint8_t* bytes, size_t length) {
        if (length != 3 && length != 4) return 0;
        const int64_t low = bytes[0] | (bytes[1] << 8) | (bytes[2] << 16);
        if (length == 3) return low << 2;  // 10.14 a 16.16.
        return low | (static_cast<int64_t>(bytes[3]) << 24);
    }

private:
    static constexpr int64_t kFixedOne = 1 << 16;
    const int packetsPerSecond_;
    const int64_t nominal_;
    int64_t rateNum_;
    const int64_t unit_;
    int64_t accumulator_ = 0;
};

}  // namespace ondara::usb
