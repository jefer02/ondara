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
          rateNum_(static_cast<int64_t>(sampleRate) * kFixedOne),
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
        // Igual que en Kotlin, el ±1 % compara con el último ritmo aceptado.
        const auto currentRate16 = rateNum_ / packetsPerSecond_;
        if (framesPerPacket16 < currentRate16 * 99 / 100 ||
            framesPerPacket16 > currentRate16 * 101 / 100 ||
            framesPerPacket16 > limitFrames * kFixedOne) {
            return false;
        }
        rateNum_ = framesPerPacket16 * packetsPerSecond_;
        return true;
    }

    static int64_t decodeFeedback(const uint8_t* bytes, size_t length) {
        if (length != 3 && length != 4) return 0;
        const int64_t low = bytes[0] | (bytes[1] << 8) | (bytes[2] << 16);
        if (length == 3) return low << 2;  // 10.14 a 16.16.
        return low | (static_cast<int64_t>(bytes[3]) << 24);
    }

private:
    static constexpr int64_t kFixedOne = 1 << 16;
    const int packetsPerSecond_;
    int64_t rateNum_;
    const int64_t unit_;
    int64_t accumulator_ = 0;
};

}  // namespace ondara::usb
