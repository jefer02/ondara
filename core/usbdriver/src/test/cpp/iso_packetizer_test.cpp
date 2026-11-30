#include "iso_packetizer.h"
#include "pcm_ring.h"

#include <array>
#include <cassert>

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
    assert(adjusted >= 48050 && adjusted <= 48150);
    assert(!fullSpeed.applyFeedback(100L << 16, 100));
    const int afterNoise = framesInOneSecond(fullSpeed);
    assert(afterNoise >= 48050 && afterNoise <= 48150);

    const uint8_t wideFs[] = {0x98, 0x19, 0x30, 0x00};
    assert(IsoPacketizer::decodeFeedback(fs, sizeof(fs)) == IsoPacketizer::decodeFeedback(wideFs, sizeof(wideFs)));
    assert(IsoPacketizer::decodeFeedback(fs, 2) == 0);
    IsoPacketizer limited(48000, false, 1);
    assert(!limited.applyFeedback(IsoPacketizer::decodeFeedback(fs, sizeof(fs)), 48));
    assert(framesInOneSecond(limited) == 48000);

    IsoPacketizer highSpeed(48000, true, 4);
    const uint8_t hs[] = {0x00, 0x04, 0x06, 0x00};  // 6 + 1/64 fotogramas por microtrama.
    assert(highSpeed.applyFeedback(IsoPacketizer::decodeFeedback(hs, sizeof(hs)) * 8, 49));
    assert(framesInOneSecond(highSpeed) == 48125);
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

int main() {
    nominalRates();
    feedbackRates();
    ringWrapAndFlush();
}
