#pragma once

#include "canonical_pcm_hash.h"

#include <atomic>
#include <cstddef>
#include <cstdint>

namespace ondara::usb {

inline constexpr uint64_t kNoCheckpoint = UINT64_MAX;

// Añade `size` bytes (fotogramas enteros) al hash. Si el punto de control pedido en `target` cae dentro del bloque,
// lo parte justo en ese fotograma y llama a `publish(frames, hash)`. Solo borra el objetivo que cumplió (un productor
// pudo pedir otro mientras tanto). Sin locks ni asignaciones. O(n) bytes.
template <class Publish>
void hashWithCheckpoint(CanonicalPcmHash& hash, std::atomic<uint64_t>& target, size_t frameBytes,
                        const uint8_t* data, size_t size, Publish&& publish) {
    const uint64_t wanted = target.load(std::memory_order_acquire);
    const uint64_t done = hash.hashedFrames();
    const uint64_t frames = size / frameBytes;
    if (wanted == kNoCheckpoint || wanted < done || wanted > done + frames) {
        hash.update(data, size);
        return;
    }
    const size_t head = static_cast<size_t>(wanted - done) * frameBytes;
    hash.update(data, head);
    publish(wanted, hash.hashValue());
    uint64_t expected = wanted;
    target.compare_exchange_strong(expected, kNoCheckpoint, std::memory_order_acq_rel);
    hash.update(data + head, size - head);
}

// Cumple un punto de control pedido justo donde ya está el hash (p. ej. al final de la pista, con el anillo vacío:
// no llegarán más bloques de PCM que lo crucen). Se llama en cada URB de salida completada. O(1).
template <class Publish>
void publishIfReached(const CanonicalPcmHash& hash, std::atomic<uint64_t>& target, Publish&& publish) {
    const uint64_t wanted = target.load(std::memory_order_acquire);
    if (wanted == kNoCheckpoint || wanted != hash.hashedFrames()) return;
    publish(wanted, hash.hashValue());
    uint64_t expected = wanted;
    target.compare_exchange_strong(expected, kNoCheckpoint, std::memory_order_acq_rel);
}

}  // namespace ondara::usb
