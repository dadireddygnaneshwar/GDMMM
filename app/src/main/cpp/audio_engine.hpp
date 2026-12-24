#pragma once

#include "fft_engine.hpp"
#include "ring_buffer.hpp"

#include <aaudio/AAudio.h>

#include <atomic>
#include <cstddef>
#include <cstdint>

namespace vibrascope {

enum class GenMode : int32_t {
    Off = 0,
    Sine = 1,
    LogSweep = 2,
    PinkNoise = 3
};

class AudioEngine {
public:
    static constexpr std::size_t kRingCapacity = 32768;
    static constexpr std::size_t kMaxFftSize = FftEngine::kMaxFftSize;
    static constexpr std::size_t kMaxBins = FftEngine::kMaxBins;
    static constexpr std::size_t kWaveSamples = 1024;
    static constexpr std::size_t kOneThirdOctaveBands = 30;  // 25 Hz .. 20 kHz
    static constexpr std::size_t kTelemetrySize = 16;

    AudioEngine() noexcept;
    ~AudioEngine() noexcept;

    AudioEngine(const AudioEngine&) = delete;
    AudioEngine& operator=(const AudioEngine&) = delete;

    // Lifecycle
    bool startInput() noexcept;
    void stopInput() noexcept;
    bool isInputRunning() const noexcept { return input_running_.load(std::memory_order_acquire); }

    bool startOutput() noexcept;
    void stopOutput() noexcept;
    bool isOutputRunning() const noexcept { return output_running_.load(std::memory_order_acquire); }

    void stopAll() noexcept;

    // Analyzer settings
    void configureFft(std::size_t fftSize, WindowType window) noexcept;
    void setAWeighting(bool enabled) noexcept;
    void setPeakHoldMode(int32_t mode) noexcept;  // 0=off, 1=decay, 2=infinite
    void resetPeakHold() noexcept;
    void setSplOffsetDb(float offsetDb) noexcept;

    // Signal generator settings
    void setGeneratorMode(GenMode mode) noexcept;
    void setGeneratorFrequency(float freqHz) noexcept;
    void setGeneratorSweepRange(float startHz, float endHz, float durationSec) noexcept;
    void setGeneratorGain(float gainLinear) noexcept;

    // Called from UI/frame ticker to compute FFT + SPL + 1/3-octave + Peak Hold into direct buffers.
    void computeAudioFrame() noexcept;

    // Direct buffer pointers for zero-copy JNI ByteBuffer mapping
    float* magDbData() noexcept { return mag_db_; }
    float* peakHoldDbData() noexcept { return peak_hold_db_; }
    float* waveData() noexcept { return wave_out_; }
    float* octaveDbData() noexcept { return octave_db_; }
    float* telemetryData() noexcept { return telemetry_; }

    float inputSampleRateHz() const noexcept { return input_sample_rate_.load(std::memory_order_relaxed); }

private:
    static aaudio_data_callback_result_t onInputData(
        AAudioStream* stream,
        void* userData,
        void* audioData,
        int32_t numFrames
    ) noexcept;

    static aaudio_data_callback_result_t onOutputData(
        AAudioStream* stream,
        void* userData,
        void* audioData,
        int32_t numFrames
    ) noexcept;

    static void onInputError(AAudioStream* stream, void* userData, aaudio_result_t error) noexcept;
    static void onOutputError(AAudioStream* stream, void* userData, aaudio_result_t error) noexcept;

    float nextPinkNoiseSample() noexcept;
    float nextGeneratorSample(float sampleRate) noexcept;
    void computeOneThirdOctaveBands(float sampleRate, std::size_t fftSize) noexcept;

    // Streams
    AAudioStream* input_stream_ = nullptr;
    AAudioStream* output_stream_ = nullptr;
    std::atomic<bool> input_running_{false};
    std::atomic<bool> output_running_{false};
    std::atomic<float> input_sample_rate_{48000.0f};
    std::atomic<float> output_sample_rate_{48000.0f};

    // Lock-free SPSC capture ring buffer
    SpscRingBuffer<float, kRingCapacity> input_ring_;

    // Analyzer configuration
    std::atomic<std::size_t> fft_size_{2048};
    std::atomic<int32_t> window_type_{static_cast<int32_t>(WindowType::Hann)};
    std::atomic<bool> reconfig_pending_{true};
    std::atomic<bool> a_weighting_{true};
    std::atomic<int32_t> peak_hold_mode_{1};  // default: slow decay
    std::atomic<bool> reset_peak_hold_{false};
    std::atomic<float> spl_offset_db_{94.0f};

    // Signal generator parameters & state (output callback thread owns phase/prng)
    std::atomic<int32_t> gen_mode_{static_cast<int32_t>(GenMode::Off)};
    std::atomic<float> gen_freq_hz_{1000.0f};
    std::atomic<float> gen_sweep_start_hz_{20.0f};
    std::atomic<float> gen_sweep_end_hz_{20000.0f};
    std::atomic<float> gen_sweep_duration_sec_{4.0f};
    std::atomic<float> gen_target_gain_{0.25f};

    double gen_phase_ = 0.0;
    double gen_sweep_elapsed_ = 0.0;
    float gen_smoothed_gain_ = 0.0f;

    // Voss-McCartney pink noise state (16 octaves, zero alloc)
    static constexpr int kPinkRows = 16;
    float pink_rows_[kPinkRows]{};
    float pink_running_sum_ = 0.0f;
    uint32_t pink_index_ = 0;
    uint32_t prng_state_ = 0x12345678u;

    // DSP scratch & output buffers (preallocated, zero per-frame allocations)
    FftEngine fft_;
    Biquad dc_blocker_;
    AWeightingFilter a_weight_filter_;

    float raw_block_[kMaxFftSize]{};
    float filtered_block_[kMaxFftSize]{};
    float mag_lin_[kMaxBins]{};
    float mag_db_[kMaxBins]{};
    float peak_hold_db_[kMaxBins]{};
    float wave_out_[kWaveSamples]{};
    float octave_db_[kOneThirdOctaveBands]{};
    float telemetry_[kTelemetrySize]{};

    float smoothed_dbfs_ = -96.0f;
    float peak_dbfs_ = -96.0f;
};

}  // namespace vibrascope
