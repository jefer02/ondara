#pragma once

#include <array>
#include <cstddef>
#include <cstdint>

namespace ondara::usb {

// xxHash64, semilla cero. Cada palabra de entrada es una muestra PCM canónica
// int32 little endian. Una franja contiene ocho muestras; la cola es siempre múltiplo de cuatro bytes.
class CanonicalPcmHash {
public:
    CanonicalPcmHash(int container, int bits, int channels)
        : container_(container), bits_(bits), channels_(channels) {}

    // O(n) en bytes. Conserva también la muestra parcial entre paquetes.
    void update(const uint8_t* data, size_t size) {
        for (size_t i = 0; i < size; ++i) {
            partial_ |= uint32_t(data[i]) << (8 * partialBytes_++);
            if (partialBytes_ != container_) continue;
            const auto aligned = static_cast<int32_t>(partial_ << (32 - 8 * container_));
            words_[samples_++ % 8] = static_cast<uint32_t>(aligned >> (32 - bits_));
            partial_ = 0;
            partialBytes_ = 0;
            if (samples_ % 8 == 0) {
                for (int j = 0; j < 4; ++j) lanes_[j] = mix(lanes_[j], pair(2 * j));
            }
        }
    }

    uint64_t hashedFrames() const { return samples_ / channels_; }

    uint64_t hashValue() const {
        uint64_t h = p5;
        if (samples_ >= 8) {
            h = rot(lanes_[0], 1) + rot(lanes_[1], 7) + rot(lanes_[2], 12) + rot(lanes_[3], 18);
            for (auto lane : lanes_) h = (h ^ mix(0, lane)) * p1 + p4;
        }
        h += samples_ * 4;
        const int tail = samples_ % 8;
        int i = 0;
        for (; i + 1 < tail; i += 2) h = rot(h ^ mix(0, pair(i)), 27) * p1 + p4;
        if (i < tail) h = rot(h ^ (words_[i] * p1), 23) * p2 + p3;
        h = (h ^ (h >> 33)) * p2;
        h = (h ^ (h >> 29)) * p3;
        return h ^ (h >> 32);
    }

private:
    static constexpr uint64_t p1 = 11400714785074694791ULL, p2 = 14029467366897019727ULL,
                              p3 = 1609587929392839161ULL, p4 = 9650029242287828579ULL,
                              p5 = 2870177450012600261ULL;
    static uint64_t rot(uint64_t v, int n) { return (v << n) | (v >> (64 - n)); }
    static uint64_t mix(uint64_t h, uint64_t value) { return rot(h + value * p2, 31) * p1; }
    uint64_t pair(int i) const { return words_[i] | (uint64_t(words_[i + 1]) << 32); }

    int container_, bits_, channels_;
    uint32_t partial_ = 0;
    int partialBytes_ = 0;
    uint64_t samples_ = 0;
    std::array<uint64_t, 4> lanes_{p1 + p2, p2, 0, 0 - p1};
    std::array<uint32_t, 8> words_{};
};

}  // namespace ondara::usb
