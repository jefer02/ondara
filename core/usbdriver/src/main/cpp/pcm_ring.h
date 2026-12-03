#pragma once

#include <algorithm>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <memory>

namespace ondara::usb {

// Un productor (JNI) y un consumidor (USB). Copia en O(n) bytes, con hasta dos memcpy.
class PcmRing {
public:
    // La capacidad, los tamaños y todos los avances son múltiplos de frameBytes.
    // El llamador limita capacity a INT_MAX / 2 para que la aritmética quepa en 32 bits.
    bool allocate(size_t capacity) {
        capacity_ = capacity;
        data_.reset(static_cast<uint8_t*>(std::malloc(capacity)));
        return data_ != nullptr;
    }

    size_t write(const uint8_t* source, size_t size) {
        const size_t write = write_.load(std::memory_order_relaxed);
        const size_t read = read_.load(std::memory_order_acquire);
        const size_t count = std::min(size, capacity_ - distance(write, read));
        const size_t offset = write % capacity_;
        const size_t head = std::min(count, capacity_ - offset);
        std::memcpy(data_.get() + offset, source, head);
        std::memcpy(data_.get(), source + head, count - head);
        write_.store(advance(write, count), std::memory_order_release);
        return count;
    }

    size_t read(uint8_t* destination, size_t size) {
        const size_t read = read_.load(std::memory_order_relaxed);
        const size_t write = write_.load(std::memory_order_acquire);
        const size_t count = std::min(size, distance(write, read));
        const size_t offset = read % capacity_;
        const size_t head = std::min(count, capacity_ - offset);
        std::memcpy(destination, data_.get() + offset, head);
        std::memcpy(destination + head, data_.get(), count - head);
        // El productor puede reutilizar los bytes de este tramo tras la publicación.
        read_.store(advance(read, count), std::memory_order_release);
        return count;
    }

    // Desde el consumidor, con el productor detenido durante flush.
    void discard() { read_.store(write_.load(std::memory_order_acquire), std::memory_order_release); }

    size_t capacity() const { return capacity_; }

    // Desde el productor, cuyo cursor de escritura permanece estable en esta consulta.
    size_t bufferedBytes() const {
        return distance(write_.load(std::memory_order_relaxed), read_.load(std::memory_order_acquire));
    }

private:
    size_t distance(size_t write, size_t read) const {
        return write >= read ? write - read : write + 2 * capacity_ - read;
    }

    // Dos vueltas distinguen lleno de vacío, incluso con una capacidad que no sea potencia de dos.
    size_t advance(size_t cursor, size_t count) const {
        const size_t next = cursor + count;
        return next < 2 * capacity_ ? next : next - 2 * capacity_;
    }

    static_assert(std::atomic<size_t>::is_always_lock_free);
    std::unique_ptr<uint8_t, decltype(&std::free)> data_{nullptr, std::free};
    size_t capacity_ = 0;
    std::atomic<size_t> read_{0};
    std::atomic<size_t> write_{0};
};

}  // namespace ondara::usb
