#pragma once

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <type_traits>

namespace vibrascope {

/**
 * Lock-free Single-Producer Single-Consumer (SPSC) ring buffer.
 * Capacity must be a power of two. Zero heap allocations after construction.
 */
template <typename T, std::size_t Capacity>
class SpscRingBuffer {
    static_assert(std::is_trivially_copyable_v<T>, "T must be trivially copyable");
    static_assert(Capacity >= 2 && (Capacity & (Capacity - 1)) == 0,
                  "Capacity must be a power of two >= 2");

public:
    SpscRingBuffer() noexcept = default;

    void reset() noexcept {
        write_idx_.store(0, std::memory_order_relaxed);
        read_idx_.store(0, std::memory_order_relaxed);
    }

    static constexpr std::size_t capacity() noexcept { return Capacity; }

    std::size_t availableRead() const noexcept {
        const std::size_t w = write_idx_.load(std::memory_order_acquire);
        const std::size_t r = read_idx_.load(std::memory_order_relaxed);
        return w - r;
    }

    std::size_t availableWrite() const noexcept {
        const std::size_t r = read_idx_.load(std::memory_order_acquire);
        const std::size_t w = write_idx_.load(std::memory_order_relaxed);
        return Capacity - (w - r);
    }

    bool push(T sample) noexcept {
        const std::size_t w = write_idx_.load(std::memory_order_relaxed);
        const std::size_t r = read_idx_.load(std::memory_order_acquire);
        if ((w - r) >= Capacity) {
            return false;
        }
        buffer_[w & kMask] = sample;
        write_idx_.store(w + 1, std::memory_order_release);
        return true;
    }

    /**
     * Push up to `count` samples; if full, older samples are NOT overwritten
     * in strict SPSC mode. Returns number of samples written.
     */
    std::size_t pushBulk(const T* data, std::size_t count) noexcept {
        const std::size_t w = write_idx_.load(std::memory_order_relaxed);
        const std::size_t r = read_idx_.load(std::memory_order_acquire);
        const std::size_t space = Capacity - (w - r);
        const std::size_t to_write = (count < space) ? count : space;
        if (to_write == 0) {
            return 0;
        }

        const std::size_t start = w & kMask;
        const std::size_t first = Capacity - start;
        if (to_write <= first) {
            std::memcpy(&buffer_[start], data, to_write * sizeof(T));
        } else {
            std::memcpy(&buffer_[start], data, first * sizeof(T));
            std::memcpy(&buffer_[0], data + first, (to_write - first) * sizeof(T));
        }
        write_idx_.store(w + to_write, std::memory_order_release);
        return to_write;
    }

    bool pop(T& out) noexcept {
        const std::size_t r = read_idx_.load(std::memory_order_relaxed);
        const std::size_t w = write_idx_.load(std::memory_order_acquire);
        if (r == w) {
            return false;
        }
        out = buffer_[r & kMask];
        read_idx_.store(r + 1, std::memory_order_release);
        return true;
    }

    /**
     * Read up to `count` samples without advancing read pointer past what's available.
     */
    std::size_t popBulk(T* out, std::size_t count) noexcept {
        const std::size_t r = read_idx_.load(std::memory_order_relaxed);
        const std::size_t w = write_idx_.load(std::memory_order_acquire);
        const std::size_t avail = w - r;
        const std::size_t to_read = (count < avail) ? count : avail;
        if (to_read == 0) {
            return 0;
        }

        const std::size_t start = r & kMask;
        const std::size_t first = Capacity - start;
        if (to_read <= first) {
            std::memcpy(out, &buffer_[start], to_read * sizeof(T));
        } else {
            std::memcpy(out, &buffer_[start], first * sizeof(T));
            std::memcpy(out + first, &buffer_[0], (to_read - first) * sizeof(T));
        }
        read_idx_.store(r + to_read, std::memory_order_release);
        return to_read;
    }

    /**
     * Copy the most recent `count` samples from the ring buffer into `out`
     * without consuming them (safe for a single reader snapshot).
     */
    std::size_t copyLatest(T* out, std::size_t count) const noexcept {
        const std::size_t w = write_idx_.load(std::memory_order_acquire);
        const std::size_t r = read_idx_.load(std::memory_order_relaxed);
        const std::size_t avail = w - r;
        const std::size_t n = (count < avail) ? count : avail;
        if (n == 0) {
            return 0;
        }
        const std::size_t begin = (w - n) & kMask;
        const std::size_t first = Capacity - begin;
        if (n <= first) {
            std::memcpy(out, &buffer_[begin], n * sizeof(T));
        } else {
            std::memcpy(out, &buffer_[begin], first * sizeof(T));
            std::memcpy(out + first, &buffer_[0], (n - first) * sizeof(T));
        }
        return n;
    }

private:
    static constexpr std::size_t kMask = Capacity - 1;

    alignas(64) std::atomic<std::size_t> write_idx_{0};
    alignas(64) std::atomic<std::size_t> read_idx_{0};
    alignas(64) T buffer_[Capacity]{};
};

}  // namespace vibrascope
