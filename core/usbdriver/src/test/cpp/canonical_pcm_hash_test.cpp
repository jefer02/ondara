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

// Punto de control: el hash publicado en el fotograma N es idéntico al de hashear exactamente N fotogramas,
// sin importar cómo se troceen los bloques (paquetes USB de 44/45 fotogramas, por ejemplo).
#include "hash_checkpoint.h"
#include <vector>

static void checkpointSplitsInsideBlocks() {
    std::vector<uint8_t> pcm(3 * 2 * 1000);
    for (size_t i = 0; i < pcm.size(); ++i) pcm[i] = static_cast<uint8_t>(i * 131 + 7);
    for (uint64_t n : {0u, 1u, 44u, 45u, 89u, 500u, 999u, 1000u}) {
        ondara::usb::CanonicalPcmHash reference(3, 24, 2);
        reference.update(pcm.data(), n * 6);
        ondara::usb::CanonicalPcmHash hash(3, 24, 2);
        std::atomic<uint64_t> target{n};
        uint64_t publishedFrames = UINT64_MAX, publishedHash = 0;
        size_t offset = 0;
        for (int packet = 0; offset < pcm.size(); ++packet) {
            const size_t bytes = std::min(pcm.size() - offset, size_t((packet % 10 == 9 ? 45 : 44) * 6));
            ondara::usb::hashWithCheckpoint(hash, target, 6, pcm.data() + offset, bytes,
                                            [&](uint64_t f, uint64_t h) { publishedFrames = f; publishedHash = h; });
            offset += bytes;
        }
        assert(publishedFrames == n);
        assert(publishedHash == reference.hashValue());
        assert(target.load() == ondara::usb::kNoCheckpoint);
        assert(hash.hashedFrames() == 1000);
    }
}

// Pedido tarde (anillo ya vacío al final de la pista): se cumple en la siguiente URB aunque no llegue más PCM.
static void checkpointAtCurrentPositionIsPublished() {
    std::vector<uint8_t> pcm(2 * 2 * 64, 0x5a);
    ondara::usb::CanonicalPcmHash hash(2, 16, 2);
    hash.update(pcm.data(), pcm.size());
    std::atomic<uint64_t> target{ondara::usb::kNoCheckpoint};
    uint64_t publishedFrames = UINT64_MAX, publishedHash = 0;
    auto publish = [&](uint64_t f, uint64_t h) { publishedFrames = f; publishedHash = h; };
    ondara::usb::publishIfReached(hash, target, publish);
    assert(publishedFrames == UINT64_MAX);
    target.store(65);
    ondara::usb::publishIfReached(hash, target, publish);
    assert(publishedFrames == UINT64_MAX);
    target.store(64);
    ondara::usb::publishIfReached(hash, target, publish);
    assert(publishedFrames == 64 && publishedHash == hash.hashValue());
    assert(target.load() == ondara::usb::kNoCheckpoint);
}

static const int registered = (checkpointSplitsInsideBlocks(), checkpointAtCurrentPositionIsPublished(), 0);
