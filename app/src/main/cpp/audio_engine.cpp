#include "audio_engine.hpp"

#include <android/log.h>

#include <algorithm>
#include <cmath>
#include <cstring>

namespace vibrascope {

namespace {
constexpr const char* kLogTag = "VibraScopeAudio";
constexpr double kTwoPi = 6.28318530717958647692;
constexpr double kMinMeanSq = 2.5118864315e-10;  // -96 dBFS

// 30 ISO standard 1/3-octave center frequencies (25 Hz to 20 kHz)
constexpr float kOneThirdOctaveCenters[AudioEngine::kOneThirdOctaveBands] = {
    25.0f,   31.5f,   40.0f,   50.0f,   63.0f,   80.0f,
    100.0f,  125.0f,  160.0f,  200.0f,  250.0f,  315.0f,
    400.0f,  500.0f,  630.0f,  800.0f,  1000.0f, 1250.0f,
    1600.0f, 2000.0f, 2500.0f, 3150.0f, 4000.0f, 5000.0f,
    6300.0f, 8000.0f, 10000.0f, 12500.0f, 16000.0f, 20000.0f
};

float meanSqToDbfs(double ms) noexcept {
    return static_cast<float>(10.0 * std::log10(std::max(ms, kMinMeanSq)));
}
}  // namespace

AudioEngine::AudioEngine() noexcept {
    fft_.configure(2048, WindowType::Hann);
    dc_blocker_ = Biquad::makeDcBlock(48000.0f, 12.0f);
    a_weight_filter_.configure(48000.0f);
    c_weight_filter_.configure(48000.0f);
    fast_coeff_ = static_cast<float>(1.0 - std::exp(-1.0 / (0.125 * 48000.0)));
    slow_coeff_ = static_cast<float>(1.0 - std::exp(-1.0 / (1.000 * 48000.0)));
    std::fill_n(mag_db_, kMaxBins, -100.0f);
    std::fill_n(display_db_, kMaxBins, -100.0f);
    std::fill_n(peak_hold_db_, kMaxBins, -100.0f);
    std::fill_n(octave_db_, kOneThirdOctaveBands, -100.0f);
}

AudioEngine::~AudioEngine() noexcept {
    stopAll();
}

bool AudioEngine::startInput() noexcept {
    if (input_running_.load(std::memory_order_acquire)) {
        return true;
    }

    input_ring_.reset();
    std::memset(history_buf_, 0, sizeof(history_buf_));
    history_write_ = 0;
    history_filled_ = 0;
    fast_ms_z_ = fast_ms_a_ = fast_ms_c_ = kMinMeanSq;
    slow_ms_z_ = slow_ms_a_ = slow_ms_c_ = kMinMeanSq;
    leq_sum_z_ = leq_sum_a_ = leq_sum_c_ = 0.0;
    leq_count_ = 0;
    peak_dbfs_ = -96.0f;
    smooth_init_ = false;
    std::fill_n(raw_mag_db_, kMaxBins, -100.0f);

    AAudioStreamBuilder* builder = nullptr;
    aaudio_result_t res = AAudio_createStreamBuilder(&builder);
    if (res != AAUDIO_OK || builder == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Failed to create input builder: %d", res);
        return false;
    }

    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_INPUT);
    AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setSampleRate(builder, 48000);
    AAudioStreamBuilder_setChannelCount(builder, 1);
    AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_FLOAT);
    AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    const bool useRaw = (input_preset_.load(std::memory_order_relaxed) == 1);
    const aaudio_input_preset_t preferredPreset =
        useRaw ? AAUDIO_INPUT_PRESET_UNPROCESSED : AAUDIO_INPUT_PRESET_VOICE_RECOGNITION;
    AAudioStreamBuilder_setInputPreset(builder, preferredPreset);
    AAudioStreamBuilder_setDataCallback(builder, onInputData, this);
    AAudioStreamBuilder_setErrorCallback(builder, onInputError, this);

    res = AAudioStreamBuilder_openStream(builder, &input_stream_);
    if (res != AAUDIO_OK || input_stream_ == nullptr) {
        AAudioStreamBuilder_setInputPreset(builder, AAUDIO_INPUT_PRESET_GENERIC);
        res = AAudioStreamBuilder_openStream(builder, &input_stream_);
    }
    AAudioStreamBuilder_delete(builder);

    if (res != AAUDIO_OK || input_stream_ == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Failed to open input stream: %d", res);
        input_stream_ = nullptr;
        return false;
    }

    const int32_t actualSr = AAudioStream_getSampleRate(input_stream_);
    if (actualSr > 0) {
        const float fs = static_cast<float>(actualSr);
        input_sample_rate_.store(fs, std::memory_order_relaxed);
        dc_blocker_ = Biquad::makeDcBlock(fs, 12.0f);
        a_weight_filter_.configure(fs);
        c_weight_filter_.configure(fs);
        fast_coeff_ = static_cast<float>(1.0 - std::exp(-1.0 / (0.125 * actualSr)));
        slow_coeff_ = static_cast<float>(1.0 - std::exp(-1.0 / (1.000 * actualSr)));
    }

    res = AAudioStream_requestStart(input_stream_);
    if (res != AAUDIO_OK) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Failed to start input stream: %d", res);
        AAudioStream_close(input_stream_);
        input_stream_ = nullptr;
        return false;
    }

    input_running_.store(true, std::memory_order_release);
    return true;
}

void AudioEngine::stopInput() noexcept {
    input_running_.store(false, std::memory_order_release);
    if (input_stream_ != nullptr) {
        AAudioStream_requestStop(input_stream_);
        AAudioStream_close(input_stream_);
        input_stream_ = nullptr;
    }
}

bool AudioEngine::startOutput() noexcept {
    if (output_running_.load(std::memory_order_acquire)) {
        return true;
    }

    gen_phase_ = 0.0;
    gen_sweep_elapsed_ = 0.0;
    gen_smoothed_gain_ = 0.0f;

    AAudioStreamBuilder* builder = nullptr;
    aaudio_result_t res = AAudio_createStreamBuilder(&builder);
    if (res != AAUDIO_OK || builder == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Failed to create output builder: %d", res);
        return false;
    }

    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setSampleRate(builder, 48000);
    AAudioStreamBuilder_setChannelCount(builder, 1);
    AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_FLOAT);
    AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setUsage(builder, AAUDIO_USAGE_MEDIA);
    AAudioStreamBuilder_setContentType(builder, AAUDIO_CONTENT_TYPE_MUSIC);
    AAudioStreamBuilder_setDataCallback(builder, onOutputData, this);
    AAudioStreamBuilder_setErrorCallback(builder, onOutputError, this);

    res = AAudioStreamBuilder_openStream(builder, &output_stream_);
    AAudioStreamBuilder_delete(builder);

    if (res != AAUDIO_OK || output_stream_ == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Failed to open output stream: %d", res);
        output_stream_ = nullptr;
        return false;
    }

    const int32_t actualSr = AAudioStream_getSampleRate(output_stream_);
    if (actualSr > 0) {
        output_sample_rate_.store(static_cast<float>(actualSr), std::memory_order_relaxed);
    }

    res = AAudioStream_requestStart(output_stream_);
    if (res != AAUDIO_OK) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Failed to start output stream: %d", res);
        AAudioStream_close(output_stream_);
        output_stream_ = nullptr;
        return false;
    }

    output_running_.store(true, std::memory_order_release);
    return true;
}

void AudioEngine::stopOutput() noexcept {
    output_running_.store(false, std::memory_order_release);
    if (output_stream_ != nullptr) {
        AAudioStream_requestStop(output_stream_);
        AAudioStream_close(output_stream_);
        output_stream_ = nullptr;
    }
}

void AudioEngine::stopAll() noexcept {
    stopOutput();
    stopInput();
}

void AudioEngine::setInputPreset(int32_t preset) noexcept {
    input_preset_.store((preset == 1) ? 1 : 0, std::memory_order_relaxed);
}

void AudioEngine::configureFft(std::size_t fftSize, WindowType window) noexcept {
    fft_size_.store(std::clamp<std::size_t>(fftSize, 256, kMaxFftSize), std::memory_order_relaxed);
    window_type_.store(static_cast<int32_t>(window), std::memory_order_relaxed);
    reconfig_pending_.store(true, std::memory_order_release);
}

void AudioEngine::setWeightingMode(WeightingMode mode) noexcept {
    weighting_mode_.store(static_cast<int32_t>(mode), std::memory_order_relaxed);
    smooth_init_ = false;
    reset_peak_hold_.store(true, std::memory_order_release);
}

void AudioEngine::setSmoothing(int32_t mode) noexcept {
    smoothing_mode_.store(std::clamp<int32_t>(mode, 0, 2), std::memory_order_relaxed);
}

void AudioEngine::setPeakHoldMode(int32_t mode) noexcept {
    peak_hold_mode_.store(std::clamp<int32_t>(mode, 0, 2), std::memory_order_relaxed);
}

void AudioEngine::resetPeakHold() noexcept {
    reset_peak_hold_.store(true, std::memory_order_release);
}

void AudioEngine::resetLeq() noexcept {
    reset_leq_.store(true, std::memory_order_release);
}

void AudioEngine::setSplOffsetDb(float offsetDb) noexcept {
    spl_offset_db_.store(std::clamp(offsetDb, 40.0f, 150.0f), std::memory_order_relaxed);
}

void AudioEngine::setGeneratorMode(GenMode mode) noexcept {
    gen_mode_.store(static_cast<int32_t>(mode), std::memory_order_relaxed);
}

void AudioEngine::setGeneratorFrequency(float freqHz) noexcept {
    gen_freq_hz_.store(std::clamp(freqHz, 20.0f, 20000.0f), std::memory_order_relaxed);
}

void AudioEngine::setGeneratorSweepRange(float startHz, float endHz, float durationSec) noexcept {
    const float s = std::clamp(startHz, 20.0f, 19000.0f);
    const float e = std::clamp(endHz, s + 10.0f, 20000.0f);
    gen_sweep_start_hz_.store(s, std::memory_order_relaxed);
    gen_sweep_end_hz_.store(e, std::memory_order_relaxed);
    gen_sweep_duration_sec_.store(std::clamp(durationSec, 0.5f, 30.0f), std::memory_order_relaxed);
}

void AudioEngine::setGeneratorGain(float gainLinear) noexcept {
    gen_target_gain_.store(std::clamp(gainLinear, 0.0f, 0.85f), std::memory_order_relaxed);
}

aaudio_data_callback_result_t AudioEngine::onInputData(
    AAudioStream* /*stream*/,
    void* userData,
    void* audioData,
    int32_t numFrames
) noexcept {
    auto* self = static_cast<AudioEngine*>(userData);
    if (!self || !audioData || numFrames <= 0) {
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }

    const auto* samples = static_cast<const float*>(audioData);
    const std::size_t count = static_cast<std::size_t>(numFrames);
    const std::size_t space = self->input_ring_.availableWrite();
    if (count <= space) {
        self->input_ring_.pushBulk(samples, count);
    } else if (space > 0) {
        self->input_ring_.pushBulk(samples + (count - space), space);
    }
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

float AudioEngine::nextPinkNoiseSample() noexcept {
    auto nextUniform = [this]() noexcept -> float {
        uint32_t x = prng_state_;
        x ^= x << 13;
        x ^= x >> 17;
        x ^= x << 5;
        prng_state_ = x;
        return (static_cast<float>(x) * (2.0f / 4294967296.0f)) - 1.0f;
    };

    const uint32_t prevIdx = pink_index_;
    pink_index_ = (pink_index_ + 1u) & ((1u << kPinkRows) - 1u);
    uint32_t diff = prevIdx ^ pink_index_;
    for (int i = 0; i < kPinkRows && diff != 0u; ++i) {
        if ((diff & 1u) != 0u) {
            pink_running_sum_ -= pink_rows_[i];
            const float newVal = nextUniform();
            pink_rows_[i] = newVal;
            pink_running_sum_ += newVal;
        }
        diff >>= 1;
    }
    const float white = nextUniform();
    return (pink_running_sum_ + white) * (1.0f / 6.0f);
}

float AudioEngine::nextGeneratorSample(float sampleRate) noexcept {
    const auto mode = static_cast<GenMode>(gen_mode_.load(std::memory_order_relaxed));
    const float targetGain = (mode == GenMode::Off)
                                 ? 0.0f
                                 : gen_target_gain_.load(std::memory_order_relaxed);
    constexpr float kSmooth = 0.004f;
    gen_smoothed_gain_ += (targetGain - gen_smoothed_gain_) * kSmooth;

    float sample = 0.0f;
    switch (mode) {
        case GenMode::Off:
            sample = 0.0f;
            break;
        case GenMode::Sine: {
            const double freq = static_cast<double>(gen_freq_hz_.load(std::memory_order_relaxed));
            sample = static_cast<float>(std::sin(gen_phase_));
            gen_phase_ += kTwoPi * freq / static_cast<double>(sampleRate);
            if (gen_phase_ >= kTwoPi) {
                gen_phase_ -= kTwoPi;
            }
            break;
        }
        case GenMode::LogSweep: {
            const double fStart = static_cast<double>(gen_sweep_start_hz_.load(std::memory_order_relaxed));
            const double fEnd = static_cast<double>(gen_sweep_end_hz_.load(std::memory_order_relaxed));
            const double dur = static_cast<double>(gen_sweep_duration_sec_.load(std::memory_order_relaxed));
            const double tNorm = std::clamp(gen_sweep_elapsed_ / dur, 0.0, 1.0);
            const double instFreq = fStart * std::pow(fEnd / fStart, tNorm);
            sample = static_cast<float>(std::sin(gen_phase_));
            gen_phase_ += kTwoPi * instFreq / static_cast<double>(sampleRate);
            if (gen_phase_ >= kTwoPi) {
                gen_phase_ -= kTwoPi;
            }
            gen_sweep_elapsed_ += 1.0 / static_cast<double>(sampleRate);
            if (gen_sweep_elapsed_ >= dur) {
                gen_sweep_elapsed_ = 0.0;
            }
            break;
        }
        case GenMode::PinkNoise:
            sample = nextPinkNoiseSample();
            break;
    }

    const float out = sample * gen_smoothed_gain_;
    return std::clamp(std::tanh(out * 1.1f), -0.90f, 0.90f);
}

aaudio_data_callback_result_t AudioEngine::onOutputData(
    AAudioStream* /*stream*/,
    void* userData,
    void* audioData,
    int32_t numFrames
) noexcept {
    auto* self = static_cast<AudioEngine*>(userData);
    if (!self || !audioData || numFrames <= 0) {
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }

    auto* out = static_cast<float*>(audioData);
    const float sr = self->output_sample_rate_.load(std::memory_order_relaxed);
    for (int32_t i = 0; i < numFrames; ++i) {
        out[i] = self->nextGeneratorSample(sr);
    }
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

void AudioEngine::onInputError(
    AAudioStream* /*stream*/,
    void* userData,
    aaudio_result_t error
) noexcept {
    __android_log_print(ANDROID_LOG_WARN, kLogTag, "AAudio input error: %d", error);
    if (auto* self = static_cast<AudioEngine*>(userData)) {
        self->input_running_.store(false, std::memory_order_release);
    }
}

void AudioEngine::onOutputError(
    AAudioStream* /*stream*/,
    void* userData,
    aaudio_result_t error
) noexcept {
    __android_log_print(ANDROID_LOG_WARN, kLogTag, "AAudio output error: %d", error);
    if (auto* self = static_cast<AudioEngine*>(userData)) {
        self->output_running_.store(false, std::memory_order_release);
    }
}

void AudioEngine::drainInputRingContinuous() noexcept {
    const double fc = static_cast<double>(fast_coeff_);
    const double sc = static_cast<double>(slow_coeff_);

    while (true) {
        const std::size_t popped = input_ring_.popBulk(drain_chunk_, 512);
        if (popped == 0) break;
        for (std::size_t i = 0; i < popped; ++i) {
            const float z = dc_blocker_.process(drain_chunk_[i]);
            const float a = a_weight_filter_.process(z);
            const float c = c_weight_filter_.process(z);

            const double z2 = static_cast<double>(z) * static_cast<double>(z);
            const double a2 = static_cast<double>(a) * static_cast<double>(a);
            const double c2 = static_cast<double>(c) * static_cast<double>(c);

            fast_ms_z_ += fc * (z2 - fast_ms_z_);
            fast_ms_a_ += fc * (a2 - fast_ms_a_);
            fast_ms_c_ += fc * (c2 - fast_ms_c_);

            slow_ms_z_ += sc * (z2 - slow_ms_z_);
            slow_ms_a_ += sc * (a2 - slow_ms_a_);
            slow_ms_c_ += sc * (c2 - slow_ms_c_);

            leq_sum_z_ += z2;
            leq_sum_a_ += a2;
            leq_sum_c_ += c2;
            ++leq_count_;

            history_buf_[history_write_] = z;
            history_write_ = (history_write_ + 1) % kMaxFftSize;
            if (history_filled_ < kMaxFftSize) {
                ++history_filled_;
            }
        }
    }
}

void AudioEngine::computeOneThirdOctaveBands(float sampleRate, std::size_t fftSize, WeightingMode wMode) noexcept {
    const float binWidth = sampleRate / static_cast<float>(fftSize);
    const std::size_t bins = fftSize / 2 + 1;
    const float factor = 1.122462048f;  // 2^(1/6)
    const double enbw = static_cast<double>(fft_.enbw());

    for (std::size_t b = 0; b < kOneThirdOctaveBands; ++b) {
        const float fc = kOneThirdOctaveCenters[b];
        const float fLow = fc / factor;
        const float fHigh = fc * factor;
        const std::size_t kStart = std::max<std::size_t>(
            1, static_cast<std::size_t>(std::floor(fLow / binWidth))
        );
        const std::size_t kEnd = std::min<std::size_t>(
            bins - 1, static_cast<std::size_t>(std::ceil(fHigh / binWidth))
        );
        if (kStart > kEnd) {
            octave_db_[b] = -100.0f;
            continue;
        }

        double powerSum = 0.0;
        for (std::size_t k = kStart; k <= kEnd; ++k) {
            const float m = mag_lin_[k];
            powerSum += static_cast<double>(m) * static_cast<double>(m);
        }
        const double bandRmsSq = (0.5 * powerSum) / enbw;
        float bandDb = static_cast<float>(10.0 * std::log10(std::max(bandRmsSq, 1e-10)));
        if (wMode == WeightingMode::A) {
            bandDb += a_weight_filter_.magnitudeResponseDb(fc);
        } else if (wMode == WeightingMode::C) {
            bandDb += c_weight_filter_.magnitudeResponseDb(fc);
        }
        octave_db_[b] = std::max(-100.0f, bandDb);
    }
}

void AudioEngine::computeAudioFrame() noexcept {
    if (reconfig_pending_.exchange(false, std::memory_order_acquire)) {
        fft_.configure(
            fft_size_.load(std::memory_order_relaxed),
            static_cast<WindowType>(window_type_.load(std::memory_order_relaxed))
        );
        std::fill_n(peak_hold_db_, kMaxBins, -100.0f);
        smooth_init_ = false;
    }
    if (reset_peak_hold_.exchange(false, std::memory_order_acquire)) {
        std::fill_n(peak_hold_db_, kMaxBins, -100.0f);
        peak_dbfs_ = -96.0f;
    }
    if (reset_leq_.exchange(false, std::memory_order_acquire)) {
        leq_sum_z_ = leq_sum_a_ = leq_sum_c_ = 0.0;
        leq_count_ = 0;
    }

    drainInputRingContinuous();

    if (input_stream_ != nullptr && input_running_.load(std::memory_order_relaxed)) {
        const aaudio_stream_state_t st = AAudioStream_getState(input_stream_);
        if (st == AAUDIO_STREAM_STATE_DISCONNECTED || st == AAUDIO_STREAM_STATE_CLOSED ||
            st == AAUDIO_STREAM_STATE_STOPPED) {
            input_running_.store(false, std::memory_order_release);
        }
    }

    const bool running = input_running_.load(std::memory_order_relaxed);
    const std::size_t n = fft_.fftSize();
    const std::size_t bins = fft_.numBins();
    const float sr = running ? input_sample_rate_.load(std::memory_order_relaxed) : 0.0f;
    const auto wMode = static_cast<WeightingMode>(weighting_mode_.load(std::memory_order_relaxed));

    // Honestly output empty/waiting telemetry when stream is stopped or warming up.
    if (!running || history_filled_ < 64 || sr < 1000.0f) {
        std::fill_n(display_db_, bins, -100.0f);
        std::fill_n(peak_hold_db_, bins, -100.0f);
        std::fill_n(octave_db_, kOneThirdOctaveBands, -100.0f);
        std::memset(wave_out_, 0, sizeof(wave_out_));
        std::memset(telemetry_, 0, sizeof(telemetry_));
        telemetry_[0] = sr;
        telemetry_[1] = -100.0f;
        telemetry_[7] = static_cast<float>(bins);
        telemetry_[8] = static_cast<float>(n);
        telemetry_[9] = static_cast<float>(wMode);
        telemetry_[10] = running ? 1.0f : 0.0f;
        telemetry_[11] = output_running_.load(std::memory_order_relaxed) ? 1.0f : 0.0f;
        return;
    }

    const std::size_t validCount = std::min(n, history_filled_);
    std::memset(linear_block_, 0, n * sizeof(float));
    const std::size_t startIdx = (history_write_ + kMaxFftSize - validCount) % kMaxFftSize;
    const std::size_t firstPart = kMaxFftSize - startIdx;
    float* dst = linear_block_ + (n - validCount);
    if (validCount <= firstPart) {
        std::memcpy(dst, history_buf_ + startIdx, validCount * sizeof(float));
    } else {
        std::memcpy(dst, history_buf_ + startIdx, firstPart * sizeof(float));
        std::memcpy(dst + firstPart, history_buf_, (validCount - firstPart) * sizeof(float));
    }

    // Waveform display output (latest kWaveSamples).
    const std::size_t waveCopy = std::min(kWaveSamples, validCount);
    std::memset(wave_out_, 0, sizeof(wave_out_));
    std::memcpy(
        wave_out_ + (kWaveSamples - waveCopy),
        linear_block_ + (n - waveCopy),
        waveCopy * sizeof(float)
    );

    // Exact matched-window Peak and RMS over ALL real validCount samples -> true Crest Factor (dB).
    const std::size_t validStart = n - validCount;
    float blockPeak = 0.0f;
    double sumSq = 0.0;
    for (std::size_t i = validStart; i < n; ++i) {
        const float s = linear_block_[i];
        sumSq += static_cast<double>(s) * static_cast<double>(s);
        const float a = std::fabs(s);
        if (a > blockPeak) blockPeak = a;
    }
    const float blockRmsZ = static_cast<float>(std::sqrt(sumSq / static_cast<double>(validCount)));
    const float crestFactorDb =
        (blockRmsZ > 1e-5f) ? (20.0f * std::log10(std::max(blockPeak / blockRmsZ, 1.0f))) : 0.0f;

    fft_.computeMagnitudeSpectrum(linear_block_, mag_lin_, raw_mag_db_, -100.0f);

    // Save unweighted spectrum for physically exact THD%, SNR, and Noise Floor regardless of A/C/Z display!
    const HarmonicAnalysis ha = fft_.analyzeHarmonics(raw_mag_db_, sr, 20.0f, sr * 0.48f, -92.0f, 8.0f);

    // Exact ENBW-corrected 1/3-octave bands (computed from unweighted mag_lin_ + weighting at center freq).
    computeOneThirdOctaveBands(sr, n, wMode);

    // Apply visual weighting curve to FFT bins when A or C weighting is selected.
    std::memcpy(mag_db_, raw_mag_db_, bins * sizeof(float));
    const float binWidth = sr / static_cast<float>(n);
    if (wMode == WeightingMode::A) {
        for (std::size_t k = 1; k < bins; ++k) {
            mag_db_[k] = std::max(-100.0f, raw_mag_db_[k] + a_weight_filter_.magnitudeResponseDb(k * binWidth));
        }
    } else if (wMode == WeightingMode::C) {
        for (std::size_t k = 1; k < bins; ++k) {
            mag_db_[k] = std::max(-100.0f, raw_mag_db_[k] + c_weight_filter_.magnitudeResponseDb(k * binWidth));
        }
    }

    const int32_t smMode = smoothing_mode_.load(std::memory_order_relaxed);
    if (!smooth_init_ || smMode == 0) {
        std::memcpy(display_db_, mag_db_, bins * sizeof(float));
        smooth_init_ = true;
    } else {
        const float alpha = (smMode == 1) ? 0.35f : 0.12f;
        for (std::size_t k = 0; k < bins; ++k) {
            display_db_[k] = display_db_[k] * (1.0f - alpha) + mag_db_[k] * alpha;
        }
    }

    const int32_t phMode = peak_hold_mode_.load(std::memory_order_relaxed);
    if (phMode == 0) {
        std::memcpy(peak_hold_db_, display_db_, bins * sizeof(float));
    } else if (phMode == 1) {
        for (std::size_t k = 0; k < bins; ++k) {
            peak_hold_db_[k] = std::max(display_db_[k], peak_hold_db_[k] - 0.35f);
        }
    } else {
        for (std::size_t k = 0; k < bins; ++k) {
            if (display_db_[k] > peak_hold_db_[k]) {
                peak_hold_db_[k] = display_db_[k];
            }
        }
    }

    const float splOffset = spl_offset_db_.load(std::memory_order_relaxed);
    const float dbaFast = meanSqToDbfs(fast_ms_a_) + splOffset;
    const float dbcFast = meanSqToDbfs(fast_ms_c_) + splOffset;
    const float dbzFast = meanSqToDbfs(fast_ms_z_) + splOffset;

    double activeFastMs = fast_ms_a_;
    double activeSlowMs = slow_ms_a_;
    double activeLeqSum = leq_sum_a_;
    if (wMode == WeightingMode::Z) {
        activeFastMs = fast_ms_z_;
        activeSlowMs = slow_ms_z_;
        activeLeqSum = leq_sum_z_;
    } else if (wMode == WeightingMode::C) {
        activeFastMs = fast_ms_c_;
        activeSlowMs = slow_ms_c_;
        activeLeqSum = leq_sum_c_;
    }

    const float fastDbfs = meanSqToDbfs(activeFastMs);
    const float slowSpl = meanSqToDbfs(activeSlowMs) + splOffset;
    const float leqSpl =
        (leq_count_ > 0)
            ? (meanSqToDbfs(activeLeqSum / static_cast<double>(leq_count_)) + splOffset)
            : (fastDbfs + splOffset);
    if (fastDbfs > peak_dbfs_) {
        peak_dbfs_ = fastDbfs;
    }

    telemetry_[0] = sr;
    telemetry_[1] = fastDbfs;
    telemetry_[2] = fastDbfs + splOffset;
    telemetry_[3] = peak_dbfs_;
    telemetry_[4] = peak_dbfs_ + splOffset;
    telemetry_[5] = ha.fundamentalHz;
    telemetry_[6] = ha.fundamentalDb;
    telemetry_[7] = static_cast<float>(bins);
    telemetry_[8] = static_cast<float>(n);
    telemetry_[9] = static_cast<float>(wMode);
    telemetry_[10] = 1.0f;
    telemetry_[11] = output_running_.load(std::memory_order_relaxed) ? 1.0f : 0.0f;
    telemetry_[12] = dbaFast;
    telemetry_[13] = dbcFast;
    telemetry_[14] = dbzFast;
    telemetry_[15] = slowSpl;
    telemetry_[16] = leqSpl;
    telemetry_[17] = crestFactorDb;
    telemetry_[18] = ha.thdPercent;
    telemetry_[19] = ha.snrDb;
    telemetry_[20] = ha.noiseFloorDb;
    telemetry_[21] = 0.0f;
    telemetry_[22] = 0.0f;
    telemetry_[23] = 0.0f;
}

}  // namespace vibrascope
