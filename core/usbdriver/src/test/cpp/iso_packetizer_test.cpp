#include "iso_packetizer.h"
#include "pcm_ring.h"

#include <array>
#include <cassert>
#include <random>
#include <thread>

using ondara::usb::IsoPacketizer;
using ondara::usb::PcmRing;

static int framesInOneSecond(IsoPacketizer& packetizer) {
    int total = 0;
    for (int i = 0; i < packetizer.packetsPerSecond(); ++i) {
        total += packetizer.nextFrames();
    }
    return total;
}

static void nominalRates() {
    IsoPacketizer fullSpeed(44100, false, 1);
    for (int i = 0; i < 10; ++i) {
        assert(fullSpeed.nextFrames() == (i == 9 ? 45 : 44));
    }
    assert(framesInOneSecond(fullSpeed) == 44100);
    assert(fullSpeed.maxFrames() * 4 == 180);

    IsoPacketizer highSpeed(192000, true, 1);
    assert(highSpeed.packetsPerSecond() == 8000);
    assert(framesInOneSecond(highSpeed) == 192000);
    assert(highSpeed.maxFrames() * 8 == 24 * 8);

    for (int interval = 1; interval <= 4; ++interval) {
        IsoPacketizer fractional(44100, true, interval);
        assert(fractional.packetsPerSecond() == (8000 >> (interval - 1)));
        assert(framesInOneSecond(fractional) == 44100);
    }
}

static void feedbackRates() {
    IsoPacketizer fullSpeed(48000, false, 1);
    const uint8_t fs[] = {0x66, 0x06, 0x0c};  // Aproximadamente 48,1 fotogramas en 10.14.
    assert(fullSpeed.applyFeedback(IsoPacketizer::decodeFeedback(fs, sizeof(fs)), 49));
    const int adjusted = framesInOneSecond(fullSpeed);
    assert(adjusted >= 48012 && adjusted <= 48013);
    assert(!fullSpeed.applyFeedback(100L << 16, 100));
    const int afterNoise = framesInOneSecond(fullSpeed);
    assert(afterNoise >= 48012 && afterNoise <= 48013);

    const uint8_t wideFs[] = {0x98, 0x19, 0x30, 0x00};
    assert(IsoPacketizer::decodeFeedback(fs, sizeof(fs)) == IsoPacketizer::decodeFeedback(wideFs, sizeof(wideFs)));
    assert(IsoPacketizer::decodeFeedback(fs, 2) == 0);
    IsoPacketizer limited(48000, false, 1);
    assert(!limited.applyFeedback(IsoPacketizer::decodeFeedback(fs, sizeof(fs)), 48));
    assert(framesInOneSecond(limited) == 48000);

    IsoPacketizer highSpeed(48000, true, 4);
    const uint8_t hs[] = {0x00, 0x04, 0x06, 0x00};  // 6 + 1/64 fotogramas por microtrama.
    assert(highSpeed.applyFeedback(IsoPacketizer::decodeFeedback(hs, sizeof(hs)) * 8, 49));
    assert(framesInOneSecond(highSpeed) == 48015);
}

static void ringWrapAndFlush() {
    PcmRing ring;
    assert(ring.allocate(6));
    const uint8_t source[] = {1, 2, 3, 4, 5, 6, 7, 8};
    std::array<uint8_t, 6> output{};
    assert(ring.write(source, 8) == 6);
    assert(ring.write(source, 2) == 0);
    assert(ring.read(output.data(), 4) == 4);
    assert(ring.write(source + 4, 4) == 4);
    assert(ring.bufferedBytes() == 6);
    assert(ring.read(output.data(), 6) == 6);
    assert((output == std::array<uint8_t, 6>{5, 6, 5, 6, 7, 8}));
    assert(ring.write(source, 4) == 4);
    ring.discard();
    assert(ring.bufferedBytes() == 0);
    assert(ring.read(output.data(), 6) == 0);
}

static void longRun() {
    for (bool hs : {false, true}) {
        IsoPacketizer cadence(44100, hs, 1);
        int64_t frames = 0;
        for (int i = 0; i < 1000000; ++i) frames += cadence.nextFrames();
        assert(frames == 44100LL * 1000000 / cadence.packetsPerSecond());
    }
    IsoPacketizer cadence(48000, false, 1);
    const int nominal = 48 << 16;
    for (int i = 0; i < 100000; ++i) {
        assert(cadence.applyFeedback(nominal + nominal / 100, 50));
        assert(!cadence.applyFeedback(nominal + nominal / 90, 50));
        assert(cadence.clockDriftPpm() <= 10000);
    }
}

static void ringStress() {
    constexpr size_t total = 10000000;
    PcmRing ring;
    assert(ring.allocate(4051));
    std::thread producer([&] {
        std::mt19937 random(47);
        std::array<uint8_t, 383> bytes{};
        for (size_t pos = 0; pos < total;) {
            size_t n = std::min(total - pos, 1 + random() % bytes.size());
            for (size_t i = 0; i < n; ++i) bytes[i] = (pos + i) % 251;
            pos += ring.write(bytes.data(), n);
        }
    });
    std::mt19937 random(19);
    std::array<uint8_t, 277> bytes{};
    for (size_t pos = 0; pos < total;) {
        size_t n = ring.read(bytes.data(), 1 + random() % bytes.size());
        for (size_t i = 0; i < n; ++i) assert(bytes[i] == (pos + i) % 251);
        pos += n;
    }
    producer.join();
}

int main() {
    ringStress();
    longRun();
    nominalRates();
    feedbackRates();
    ringWrapAndFlush();
}
