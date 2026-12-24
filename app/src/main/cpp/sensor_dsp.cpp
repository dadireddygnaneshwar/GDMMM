#include "sensor_dsp.hpp"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace vibrascope {

SensorDsp::SensorDsp() noexcept {
    vibro_fft_.configure(512, WindowType::Hann);
    resetAll();
}

void SensorDsp::resetAll() noexcept {
    last_accel_ts_ = 0;
    last_gyro_ts_ = 0;
    last_mag_ts_ = 0;
    grav_init_ = false;
    grav_x_ = grav_y_ = grav_z_ = 0.0f;

    vibro_ring_.reset();
    std::memset(vibro_fft_input_, 0, sizeof(vibro_fft_input_));
    std::memset(vibro_mag_lin_, 0, sizeof(vibro_mag_lin_));
    std::fill_n(vibro_mag_db_, kMaxVibroBins, -120.0f);
    std::memset(vibro_wave_, 0, sizeof(vibro_wave_));
    std::memset(vibro_telemetry_, 0, sizeof(vibro_telemetry_));

    std::memset(mag_ring_, 0, sizeof(mag_ring_));
    std::memset(mag_trace_, 0, sizeof(mag_trace_));
    std::memset(mag_telemetry_, 0, sizeof(mag_telemetry_));
    mag_write_idx_ = 0;
    mag_count_ = 0;
    mag_ac_hp_ = 0.0f;
    mag_prev_delta_ = 0.0f;

    std::memset(impact_ring_, 0, sizeof(impact_ring_));
    std::fill_n(impact_wave_g_, kImpactOutSize, 1.0f);
    std::memset(impact_telemetry_, 0, sizeof(impact_telemetry_));
    impact_write_idx_ = 0;
    impact_total_written_ = 0;
    trigger_post_count_ = 0;
    trigger_state_.store(static_cast<int32_t>(TriggerState::Armed), std::memory_order_relaxed);
    impact_valid_samples_.store(0, std::memory_order_relaxed);
}

void SensorDsp::setVibroAxis(VibroAxis axis) noexcept {
    vibro_axis_.store(static_cast<int32_t>(axis), std::memory_order_relaxed);
}

void SensorDsp::setGravityRemoval(bool enabled) noexcept {
    remove_gravity_.store(enabled, std::memory_order_relaxed);
}

void SensorDsp::configureVibroFft(std::size_t fftSize, WindowType window) noexcept {
    const std::size_t clamped = std::clamp<std::size_t>(fftSize, 256, kMaxVibroFftSize);
    vibro_fft_size_.store(clamped, std::memory_order_relaxed);
    vibro_window_.store(static_cast<int32_t>(window), std::memory_order_relaxed);
    vibro_reconfig_pending_.store(true, std::memory_order_release);
}

void SensorDsp::setMagTare() noexcept {
    mag_tare_request_.store(true, std::memory_order_release);
}

void SensorDsp::clearMagTare() noexcept {
    mag_tare_active_.store(false, std::memory_order_relaxed);
    mag_tare_x_.store(0.0f, std::memory_order_relaxed);
    mag_tare_y_.store(0.0f, std::memory_order_relaxed);
    mag_tare_z_.store(0.0f, std::memory_order_relaxed);
}

void SensorDsp::setImpactThresholdG(float thresholdG) noexcept {
    impact_threshold_g_.store(std::clamp(thresholdG, 1.2f, 20.0f), std::memory_order_relaxed);
}

void SensorDsp::setImpactAutoRearm(bool autoRearm) noexcept {
    impact_auto_rearm_.store(autoRearm, std::memory_order_relaxed);
}

void SensorDsp::armImpactTrigger() noexcept {
    trigger_post_count_ = 0;
    trigger_state_.store(static_cast<int32_t>(TriggerState::Armed), std::memory_order_release);
}

void SensorDsp::disarmImpactTrigger() noexcept {
    trigger_post_count_ = 0;
    trigger_state_.store(static_cast<int32_t>(TriggerState::Disarmed), std::memory_order_release);
}

void SensorDsp::forceImpactRearm() noexcept {
    trigger_post_count_ = 0;
    impact_valid_samples_.store(0, std::memory_order_relaxed);
    trigger_state_.store(static_cast<int32_t>(TriggerState::Armed), std::memory_order_release);
}

void SensorDsp::updateRateEstimate(
    int64_t timestampNs,
    int64_t& lastTimestampNs,
    std::atomic<float>& fsOut
) noexcept {
    if (lastTimestampNs > 0 && timestampNs > lastTimestampNs) {
        const int64_t dtNs = timestampNs - lastTimestampNs;
        // Reject impossible spikes (<0.5 ms or >250 ms)
        if (dtNs >= 500000LL && dtNs <= 250000000LL) {
            const float instFs = 1.0e9f / static_cast<float>(dtNs);
            const float prev = fsOut.load(std::memory_order_relaxed);
            const float next = (prev <= 1.0f) ? instFs : (prev * 0.92f + instFs * 0.08f);
            fsOut.store(next, std::memory_order_relaxed);
        }
    }
    lastTimestampNs = timestampNs;
}

void SensorDsp::onAccelSample(float x, float y, float z, int64_t timestampNs) noexcept {
    updateRateEstimate(timestampNs, last_accel_ts_, accel_fs_);

    // Low-pass gravity estimator (alpha ~ 0.95)
    if (!grav_init_) {
        grav_x_ = x;
        grav_y_ = y;
        grav_z_ = z;
        grav_init_ = true;
    } else {
        constexpr float kAlpha = 0.95f;
        grav_x_ = kAlpha * grav_x_ + (1.0f - kAlpha) * x;
        grav_y_ = kAlpha * grav_y_ + (1.0f - kAlpha) * y;
        grav_z_ = kAlpha * grav_z_ + (1.0f - kAlpha) * z;
    }

    const bool rmGrav = remove_gravity_.load(std::memory_order_relaxed);
    const float sx = rmGrav ? (x - grav_x_) : x;
    const float sy = rmGrav ? (y - grav_y_) : y;
    const float sz = rmGrav ? (z - grav_z_) : z;

    float axisVal = sz;
    switch (static_cast<VibroAxis>(vibro_axis_.load(std::memory_order_relaxed))) {
        case VibroAxis::X:
            axisVal = sx;
            break;
        case VibroAxis::Y:
            axisVal = sy;
            break;
        case VibroAxis::Z:
            axisVal = sz;
            break;
        case VibroAxis::Magnitude3D: {
            const float rawMag = std::sqrt(x * x + y * y + z * z);
            axisVal = rmGrav ? (rawMag - kGravity) : rawMag;
            break;
        }
    }

    // Keep SPSC ring advancing cleanly without ever stalling.
    if (vibro_ring_.availableWrite() == 0) {
        float discard = 0.0f;
        vibro_ring_.pop(discard);
    }
    vibro_ring_.push(axisVal);

    // Impact trigger processing using raw total vector magnitude in G.
    const float gMag = std::sqrt(x * x + y * y + z * z) / kGravity;
    impact_live_g_.store(gMag, std::memory_order_relaxed);

    impact_ring_[impact_write_idx_] = ImpactSample{gMag, 0.0f, timestampNs};
    const std::size_t currentIdx = impact_write_idx_;
    impact_write_idx_ = (impact_write_idx_ + 1) % kImpactRingSize;
    ++impact_total_written_;

    const auto state = static_cast<TriggerState>(trigger_state_.load(std::memory_order_relaxed));
    const float fs = std::clamp(accel_fs_.load(std::memory_order_relaxed), 20.0f, 1000.0f);

    if (state == TriggerState::Armed) {
        const float thresh = impact_threshold_g_.load(std::memory_order_relaxed);
        if (gMag >= thresh && impact_total_written_ > 4) {
            trigger_ts_ns_ = timestampNs;
            trigger_ring_index_ = currentIdx;
            trigger_pre_count_ = std::clamp<std::size_t>(
                static_cast<std::size_t>(fs * 0.5f),
                8,
                std::min<std::size_t>(500, impact_total_written_ - 1)
            );
            trigger_post_target_ = std::clamp<std::size_t>(
                static_cast<std::size_t>(fs * 1.5f),
                24,
                kImpactRingSize - trigger_pre_count_ - 4
            );
            trigger_post_count_ = 0;
            trigger_state_.store(static_cast<int32_t>(TriggerState::CapturingPost),
                                 std::memory_order_release);
        }
    } else if (state == TriggerState::CapturingPost) {
        ++trigger_post_count_;
        if (trigger_post_count_ >= trigger_post_target_) {
            finalizeImpactCapture();
            if (impact_auto_rearm_.load(std::memory_order_relaxed)) {
                trigger_state_.store(static_cast<int32_t>(TriggerState::Armed),
                                     std::memory_order_release);
            } else {
                trigger_state_.store(static_cast<int32_t>(TriggerState::TriggeredFrozen),
                                     std::memory_order_release);
            }
        }
    }
}

void SensorDsp::finalizeImpactCapture() noexcept {
    const std::size_t totalCaptured = trigger_pre_count_ + trigger_post_count_ + 1;
    if (totalCaptured < 2 || totalCaptured > kImpactRingSize) {
        return;
    }

    const std::size_t startIdx =
        (trigger_ring_index_ + kImpactRingSize - trigger_pre_count_) % kImpactRingSize;

    float peakG = 0.0f;
    float peakJerk = 0.0f;
    std::size_t peakSampleIdx = trigger_pre_count_;

    const float thresh = impact_threshold_g_.load(std::memory_order_relaxed);
    const float durationCutoff = std::max(1.25f, thresh * 0.5f);

    float prevG = impact_ring_[startIdx].gMag;
    int64_t prevTs = impact_ring_[startIdx].tsNs;

    // Resample captured window evenly into kImpactOutSize points for display & export.
    for (std::size_t outIdx = 0; outIdx < kImpactOutSize; ++outIdx) {
        const float pos = (static_cast<float>(outIdx) * static_cast<float>(totalCaptured - 1)) /
                          static_cast<float>(kImpactOutSize - 1);
        const std::size_t i0 = static_cast<std::size_t>(pos);
        const std::size_t i1 = std::min(i0 + 1, totalCaptured - 1);
        const float frac = pos - static_cast<float>(i0);
        const float g0 = impact_ring_[(startIdx + i0) % kImpactRingSize].gMag;
        const float g1 = impact_ring_[(startIdx + i1) % kImpactRingSize].gMag;
        impact_wave_g_[outIdx] = g0 + frac * (g1 - g0);
    }

    // Compute exact peak G and peak jerk (dG/dt) on raw samples.
    for (std::size_t i = 0; i < totalCaptured; ++i) {
        const ImpactSample& s = impact_ring_[(startIdx + i) % kImpactRingSize];
        if (s.gMag > peakG) {
            peakG = s.gMag;
            peakSampleIdx = i;
        }
        if (i > 0 && s.tsNs > prevTs) {
            const float dtSec = static_cast<float>(s.tsNs - prevTs) * 1.0e-9f;
            if (dtSec >= 0.0005f) {
                const float jerk = std::fabs(s.gMag - prevG) / dtSec;
                if (jerk > peakJerk) {
                    peakJerk = jerk;
                }
            }
        }
        prevG = s.gMag;
        prevTs = s.tsNs;
    }

    // Measure impulse duration around peakSampleIdx where G >= durationCutoff.
    std::size_t left = peakSampleIdx;
    while (left > 0) {
        const float g = impact_ring_[(startIdx + left - 1) % kImpactRingSize].gMag;
        if (g < durationCutoff) break;
        --left;
    }
    std::size_t right = peakSampleIdx;
    while (right + 1 < totalCaptured) {
        const float g = impact_ring_[(startIdx + right + 1) % kImpactRingSize].gMag;
        if (g < durationCutoff) break;
        ++right;
    }
    const int64_t tStart = impact_ring_[(startIdx + left) % kImpactRingSize].tsNs;
    const int64_t tEnd = impact_ring_[(startIdx + right) % kImpactRingSize].tsNs;
    const float durationMs =
        (tEnd > tStart) ? static_cast<float>(tEnd - tStart) * 1.0e-6f : 0.0f;

    const int64_t winStart = impact_ring_[startIdx].tsNs;
    const int64_t winEnd = impact_ring_[(startIdx + totalCaptured - 1) % kImpactRingSize].tsNs;
    const float windowMs =
        (winEnd > winStart) ? static_cast<float>(winEnd - winStart) * 1.0e-6f : 2000.0f;

    impact_peak_g_.store(peakG, std::memory_order_relaxed);
    impact_duration_ms_.store(durationMs, std::memory_order_relaxed);
    impact_peak_jerk_.store(peakJerk, std::memory_order_relaxed);
    impact_window_ms_.store(windowMs, std::memory_order_relaxed);
    impact_valid_samples_.store(static_cast<int32_t>(totalCaptured), std::memory_order_relaxed);
    impact_capture_seq_.fetch_add(1, std::memory_order_release);
}

void SensorDsp::onGyroSample(float x, float y, float z, int64_t timestampNs) noexcept {
    updateRateEstimate(timestampNs, last_gyro_ts_, gyro_fs_);
    gyro_x_.store(x, std::memory_order_relaxed);
    gyro_y_.store(y, std::memory_order_relaxed);
    gyro_z_.store(z, std::memory_order_relaxed);
}

void SensorDsp::onMagSample(float x, float y, float z, int64_t timestampNs) noexcept {
    updateRateEstimate(timestampNs, last_mag_ts_, mag_fs_);

    if (mag_tare_request_.exchange(false, std::memory_order_acquire)) {
        mag_tare_x_.store(x, std::memory_order_relaxed);
        mag_tare_y_.store(y, std::memory_order_relaxed);
        mag_tare_z_.store(z, std::memory_order_relaxed);
        mag_tare_active_.store(true, std::memory_order_relaxed);
    }

    mag_x_.store(x, std::memory_order_relaxed);
    mag_y_.store(y, std::memory_order_relaxed);
    mag_z_.store(z, std::memory_order_relaxed);

    const bool tared = mag_tare_active_.load(std::memory_order_relaxed);
    const float dx = tared ? (x - mag_tare_x_.load(std::memory_order_relaxed)) : x;
    const float dy = tared ? (y - mag_tare_y_.load(std::memory_order_relaxed)) : y;
    const float dz = tared ? (z - mag_tare_z_.load(std::memory_order_relaxed)) : z;
    const float deltaMag = std::sqrt(dx * dx + dy * dy + dz * dz);

    // 1-pole high-pass filter to track AC ripple / flux fluctuations.
    mag_ac_hp_ = 0.85f * (mag_ac_hp_ + deltaMag - mag_prev_delta_);
    mag_prev_delta_ = deltaMag;

    mag_ring_[mag_write_idx_] = deltaMag;
    mag_write_idx_ = (mag_write_idx_ + 1) % kMagTraceSize;
    if (mag_count_ < kMagTraceSize) {
        ++mag_count_;
    }
}

void SensorDsp::computeVibroFrame() noexcept {
    if (vibro_reconfig_pending_.exchange(false, std::memory_order_acquire)) {
        vibro_fft_.configure(
            vibro_fft_size_.load(std::memory_order_relaxed),
            static_cast<WindowType>(vibro_window_.load(std::memory_order_relaxed))
        );
    }

    const std::size_t n = vibro_fft_.fftSize();
    const std::size_t avail = vibro_ring_.availableRead();
    const std::size_t copyCount = std::min(n, avail);

    std::memset(vibro_fft_input_, 0, n * sizeof(float));
    if (copyCount > 0) {
        vibro_ring_.copyLatest(vibro_fft_input_ + (n - copyCount), copyCount);
    }

    // Populate waveform display buffer (most recent kVibroWaveSamples samples).
    const std::size_t waveCopy = std::min(kVibroWaveSamples, n);
    std::memset(vibro_wave_, 0, sizeof(vibro_wave_));
    std::memcpy(
        vibro_wave_ + (kVibroWaveSamples - waveCopy),
        vibro_fft_input_ + (n - waveCopy),
        waveCopy * sizeof(float)
    );

    float peakAbs = 0.0f;
    for (std::size_t i = n - copyCount; i < n; ++i) {
        const float a = std::fabs(vibro_fft_input_[i]);
        if (a > peakAbs) peakAbs = a;
    }

    // Scale acceleration relative to 1 g (9.80665 m/s^2) for dBg readout
    const float rmsMps2 = vibro_fft_.computeMagnitudeSpectrum(
        vibro_fft_input_, vibro_mag_lin_, vibro_mag_db_, -100.0f
    );
    const std::size_t bins = vibro_fft_.numBins();
    const float fs = std::max(accel_fs_.load(std::memory_order_relaxed), 10.0f);

    // Search for rotational fundamental between 2 Hz and 45% Nyquist (e.g. 120 - 13,500 RPM)
    const HarmonicAnalysis h = vibro_fft_.analyzeHarmonics(
        vibro_mag_db_, fs, 2.0f, fs * 0.45f, -55.0f
    );

    vibro_telemetry_[0] = fs;
    vibro_telemetry_[1] = h.fundamentalHz;
    vibro_telemetry_[2] = h.fundamentalDb;
    vibro_telemetry_[3] = h.fundamentalHz * 60.0f;  // RPM
    vibro_telemetry_[4] = h.harmonic2Hz;
    vibro_telemetry_[5] = h.harmonic2RelDb;
    vibro_telemetry_[6] = h.harmonic3Hz;
    vibro_telemetry_[7] = h.harmonic3RelDb;
    vibro_telemetry_[8] = h.harmonic4Hz;
    vibro_telemetry_[9] = h.harmonic4RelDb;
    vibro_telemetry_[10] = static_cast<float>(h.diagnosticFlag);
    vibro_telemetry_[11] = rmsMps2;
    vibro_telemetry_[12] = rmsMps2 / kGravity;
    vibro_telemetry_[13] = peakAbs / kGravity;
    vibro_telemetry_[14] = static_cast<float>(bins);
    vibro_telemetry_[15] = static_cast<float>(n);
}

void SensorDsp::updateMagTelemetry() noexcept {
    const float x = mag_x_.load(std::memory_order_relaxed);
    const float y = mag_y_.load(std::memory_order_relaxed);
    const float z = mag_z_.load(std::memory_order_relaxed);
    const float rawMag = std::sqrt(x * x + y * y + z * z);

    const bool tared = mag_tare_active_.load(std::memory_order_relaxed);
    const float dx = tared ? (x - mag_tare_x_.load(std::memory_order_relaxed)) : x;
    const float dy = tared ? (y - mag_tare_y_.load(std::memory_order_relaxed)) : y;
    const float dz = tared ? (z - mag_tare_z_.load(std::memory_order_relaxed)) : z;
    const float deltaMag = std::sqrt(dx * dx + dy * dy + dz * dz);

    // Flatten rolling ring in chronological order & compute AC variance (std dev).
    double sum = 0.0;
    double sumSq = 0.0;
    const std::size_t count = mag_count_;
    std::memset(mag_trace_, 0, sizeof(mag_trace_));
    if (count > 0) {
        const std::size_t start = (mag_write_idx_ + kMagTraceSize - count) % kMagTraceSize;
        for (std::size_t i = 0; i < count; ++i) {
            const float v = mag_ring_[(start + i) % kMagTraceSize];
            mag_trace_[kMagTraceSize - count + i] = v;
            sum += static_cast<double>(v);
            sumSq += static_cast<double>(v) * static_cast<double>(v);
        }
    }
    const double mean = (count > 0) ? (sum / static_cast<double>(count)) : 0.0;
    const double var = (count > 1)
                           ? std::max(0.0, (sumSq / static_cast<double>(count)) - mean * mean)
                           : 0.0;
    const float acStd = static_cast<float>(std::sqrt(var));

    mag_telemetry_[0] = mag_fs_.load(std::memory_order_relaxed);
    mag_telemetry_[1] = x;
    mag_telemetry_[2] = y;
    mag_telemetry_[3] = z;
    mag_telemetry_[4] = rawMag;
    mag_telemetry_[5] = deltaMag;
    mag_telemetry_[6] = acStd;
    mag_telemetry_[7] = tared ? 1.0f : 0.0f;
    mag_telemetry_[8] = gyro_fs_.load(std::memory_order_relaxed);
    mag_telemetry_[9] = gyro_x_.load(std::memory_order_relaxed);
    mag_telemetry_[10] = gyro_y_.load(std::memory_order_relaxed);
    mag_telemetry_[11] = gyro_z_.load(std::memory_order_relaxed);
}

void SensorDsp::updateImpactTelemetry() noexcept {
    impact_telemetry_[0] = accel_fs_.load(std::memory_order_relaxed);
    impact_telemetry_[1] = static_cast<float>(trigger_state_.load(std::memory_order_relaxed));
    impact_telemetry_[2] = impact_live_g_.load(std::memory_order_relaxed);
    impact_telemetry_[3] = impact_threshold_g_.load(std::memory_order_relaxed);
    impact_telemetry_[4] = impact_peak_g_.load(std::memory_order_relaxed);
    impact_telemetry_[5] = impact_duration_ms_.load(std::memory_order_relaxed);
    impact_telemetry_[6] = impact_peak_jerk_.load(std::memory_order_relaxed);
    impact_telemetry_[7] = impact_window_ms_.load(std::memory_order_relaxed);
    impact_telemetry_[8] = static_cast<float>(impact_capture_seq_.load(std::memory_order_acquire));
    impact_telemetry_[9] = static_cast<float>(impact_valid_samples_.load(std::memory_order_relaxed));
    impact_telemetry_[10] = impact_auto_rearm_.load(std::memory_order_relaxed) ? 1.0f : 0.0f;
    impact_telemetry_[11] = 0.0f;
}

}  // namespace vibrascope
