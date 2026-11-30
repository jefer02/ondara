#include "canonical_pcm_hash.h"

#include <cassert>

int main() {
    // Vector de referencia calculado con XXH64 de libxxhash sobre once int32 LE.
    const int samples[] = {-32768, -1, 0, 1, 32767, -12345, 12345, 89, -90, 61, -61};
    for (int bits : {16, 24}) {
        for (int container : {3, 4}) {
            ondara::usb::CanonicalPcmHash hash(container, bits, 2);
            for (int sample : samples) {
                uint32_t packed = uint32_t(sample) << (8 * container - bits);
                for (int i = 0; i < container; ++i) {
                    uint8_t byte = packed >> (8 * i);
                    hash.update(&byte, 1);
                }
            }
            assert(hash.hashedFrames() == 5);
            assert(hash.hashValue() == 0xc40a0c0bd43cba01ULL);
        }
    }
}
