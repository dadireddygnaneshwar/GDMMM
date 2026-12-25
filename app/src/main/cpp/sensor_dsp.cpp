#include "sensor_dsp.hpp"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace vibrascope {

namespace {
constexpr float kRadToDeg = 57.29577951308232f;

int32_t classifyIso20816Zone(float rmsVelMmS) noexcept {
    // ISO 20816-3 Group 2 / Class I-II reference boundaries (mm/s RMS):
    // A (Good): < 1.8 | B (Acceptable): < 4.5 | C (Alert): < 11.2 | D (Danger): >= 11.2
    if (rmsVelMmS < 1.8f) return 0;
    if (rmsVelMmS < 4.5f) return 1;
    if (rmsVelMmS < 11.2f) return 2;
    return 3;
}

int32_t detectMainsFlag(float freqHz) noexcept {
    if (freqHz <= 0.0f) return 0;
    if (std::fabs(freqHz - 50.0f) <= 1.0f || std::fabs(freqHz - 100.0f) <= 1.2f) return 50;
    if (std::fabs(freqHz - 60.0f) <= 1.0f || std::fabs(freqHz - 120.0f) <= 1.2f) return 60;
    return 0;
}
}  // namespace

// ---------- RateEstimator ----------

void RateEstimator::reset(float initialHz) noexcept {
    last_ts_ = 0;
    write_idx_ = 0;
    count_ = 0;
    std::memset(dt_ring_, 0, sizeof(dt_ring_));
    estimated_hz_.store(initialHz, std::memory_order_relaxed);
}

void RateEstimator::pushTimestamp(int64_t timestampNs) noexcept {
    if (last_ts_ > 0 && timestampNs > last_ts_) {
        const int64_t dtNs = timestampNs - last_ts_;
        // Accept plausible MEMS hardware periods: 0.25 ms (4 kHz) .. 250 ms (4 Hz)
        if (dtNs >= 250000LL && dtNs <= 250000000LL) {
            dt_ring_[write_idx_] = dtNs;
            write_idx_ = (write_idx_ + 1) % kWindow;
            if (count_ < kWindow) ++count_;

            if (count_ >= 4) {
                int64_t sorted[kWindow];
                for (std::size_t i = 0; i < count_; ++i) {
                    sorted[i] = dt_ring_[i];
                }
                std::sort(sorted, sorted + count_);
                const std::size_t trim = (count_ >= 8) ? 2 : 1;
                int64_t sum = 0;
                std::size_t used = 0;
                for (std::size_t i = trim; i < count_ - trim; ++i) {
                    sum += sorted[i];
                    ++used;
                }
                if (used > 0 && sum > 0) {
                    const double meanDt = static_cast<double>(sum) / static_cast<double>(used);
                    estimated_hz_.store(static_cast<float>(1.0e9 / meanDt), std::memory_order_relaxed);
                }
            } else {
                estimated_hz_.store(1.0e9f / static_cast<float>(dtNs), std::memory_order_relaxed);
            }
        }
    }
    last_ts_ = timestampNs;
}

// ---------- SensorDsp ----------

SensorDsp::SensorDsp() noexcept {
    vibro_fft_.configure(512, WindowType::Hann);
    mag_fft_.configure(kMagTraceSize, WindowType::Hann);
    resetAll();
}

void SensorDsp::resetAll() noexcept {
    accel_rate_.reset(0.0f);
    gyro_rate_.reset(0.0f);
    mag_rate_.reset(0.0f);

    grav_init_ = false;
    grav_x_ = grav_y_ = grav_z_ = 0.0f;
    grav_mag_ = 0.0f;

    vibro_ring_.reset();
    std::memset(vibro_fft_input_, 0, sizeof(vibro_fft_input_));
    std::memset(vibro_mag_lin_, 0, sizeof(vibro_mag_lin_));
    std::fill_n(vibro_mag_db_, kMaxVibroBins, -100.0f);
    std::fill_n(vibro_display_db_, kMaxVibroBins, -100.0f);
    vibro_smooth_init_ = false;
    std::memset(vibro_wave_, 0, sizeof(vibro_wave_));
    std::memset(vibro_telemetry_, 0, sizeof(vibro_telemetry_));

    std::memset(mag_ring_, 0, sizeof(mag_ring_));
    std::memset(mag_trace_, 0, sizeof(mag_trace_));
    std::memset(mag_axis_buf_, 0, sizeof(mag_axis_buf_));
    std::memset(mag_fft_lin_tmp_, 0, sizeof(mag_fft_lin_tmp_));
    std::memset(mag_fft_power_, 0, sizeof(mag_fft_power_));
    std::fill_n(mag_fft_db_, kMagFftBins, -80.0f);
    std::memset(mag_telemetry_, 0, sizeof(mag_telemetry_));
    mag_write_idx_.store(0, std::memory_order_relaxed);
    mag_count_.store(0, std::memory_order_relaxed);
    mag_peak_delta_ut_.store(0.0f, std::memory_order_relaxed);
    mag_tare_scalar_.store(0.0f, std::memory_order_relaxed);
    mag_event_count_.store(0, std::memory_order_relaxed);
    accel_event_count_.store(0, std::memory_order_relaxed);

    std::memset(impact_ring_, 0, sizeof(impact_ring_));
    std::memset(impact_wave_g_, 0, sizeof(impact_wave_g_));
    std::memset(impact_telemetry_, 0, sizeof(impact_telemetry_));
    impact_write_idx_ = 0;
    impact_total_written_ = 0;
    trigger_post_count_ = 0;
    trigger_state_.store(static_cast<int32_t>(TriggerState::Armed), std::memory_order_relaxed);
    impact_valid_samples_.store(0, std::memory_order_relaxed);
    impact_live_g_.store(0.0f, std::memory_order_relaxed);
    impact_window_ms_.store(0.0f, std::memory_order_relaxed);
    impact_trigger_norm_x_.store(0.25f, std::memory_order_relaxed);
    impact_impulse_gms_.store(0.0f, std::memory_order_relaxed);
    impact_delta_v_mps_.store(0.0f, std::memory_order_relaxed);
    impact_capture_hz_.store(0.0f, std::memory_order_relaxed);
    impact_saturated_.store(false, std::memory_order_relaxed);
}

void SensorDsp::setVibroAxis(VibroAxis axis) noexcept {
    vibro_axis_.store(static_cast<int32_t>(axis), std::memory_order_relaxed);
    vibro_smooth_init_ = false;
}

void SensorDsp::setGravityRemoval(bool enabled) noexcept {
    remove_gravity_.store(enabled, std::memory_order_relaxed);
    vibro_smooth_init_ = false;
}

void SensorDsp::configureVibroFft(std::size_t fftSize, WindowType window) noexcept {
    const std::size_t clamped = std::clamp<std::size_t>(fftSize, 256, kMaxVibroFftSize);
    vibro_fft_size_.store(clamped, std::memory_order_relaxed);
    vibro_window_.store(static_cast<int32_t>(window), std::memory_order_relaxed);
    vibro_reconfig_pending_.store(true, std::memory_order_release);
}

void SensorDsp::setVibroSmoothing(int32_t mode) noexcept {
    vibro_smoothing_.store(std::clamp<int32_t>(mode, 0, 2), std::memory_order_relaxed);
}

void SensorDsp::setVibroMinFreqHz(float minHz) noexcept {
    vibro_min_hz_.store(std::clamp(minHz, 1.0f, 30.0f), std::memory_order_relaxed);
}

void SensorDsp::setAccelMaxRangeMps2(float maxRangeMps2) noexcept {
    if (maxRangeMps2 > 1.0f) {
        accel_max_range_g_.store(maxRangeMps2 / kGravity, std::memory_order_relaxed);
    }
}

void SensorDsp::setMagTare() noexcept {
    mag_tare_request_.store(true, std::memory_order_release);
    mag_peak_reset_req_.store(true, std::memory_order_release);
}

void SensorDsp::clearMagTare() noexcept {
    mag_tare_active_.store(false, std::memory_order_relaxed);
    mag_tare_x_.store(0.0f, std::memory_order_relaxed);
    mag_tare_y_.store(0.0f, std::memory_order_relaxed);
    mag_tare_z_.store(0.0f, std::memory_order_relaxed);
    mag_tare_scalar_.store(0.0f, std::memory_order_relaxed);
    mag_peak_reset_req_.store(true, std::memory_order_release);
}

void SensorDsp::resetMagPeakHold() noexcept {
    mag_peak_reset_req_.store(true, std::memory_order_release);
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
    impact_saturated_.store(false, std::memory_order_relaxed);
    trigger_state_.store(static_cast<int32_t>(TriggerState::Armed), std::memory_order_release);
}

void SensorDsp::onAccelSample(float x, float y, float z, int64_t timestampNs) noexcept {
    accel_rate_.pushTimestamp(timestampNs);
    accel_event_count_.fetch_add(1, std::memory_order_relaxed);

    const float rawMag = std::sqrt(x * x + y * y + z * z);

    // 1-pole gravity/DC estimator on X, Y, Z and raw 3D magnitude (removes per-device bias/scale error).
    if (!grav_init_) {
        grav_x_ = x;
        grav_y_ = y;
        grav_z_ = z;
        grav_mag_ = rawMag;
        grav_init_ = true;
    } else {
        constexpr float kAlpha = 0.96f;
        grav_x_ = kAlpha * grav_x_ + (1.0f - kAlpha) * x;
        grav_y_ = kAlpha * grav_y_ + (1.0f - kAlpha) * y;
        grav_z_ = kAlpha * grav_z_ + (1.0f - kAlpha) * z;
        grav_mag_ = kAlpha * grav_mag_ + (1.0f - kAlpha) * rawMag;
    }

    const bool rmGrav = remove_gravity_.load(std::memory_order_relaxed);
    float axisVal = rmGrav ? (z - grav_z_) : z;
    switch (static_cast<VibroAxis>(vibro_axis_.load(std::memory_order_relaxed))) {
        case VibroAxis::X:
            axisVal = rmGrav ? (x - grav_x_) : x;
            break;
        case VibroAxis::Y:
            axisVal = rmGrav ? (y - grav_y_) : y;
            break;
        case VibroAxis::Z:
            axisVal = rmGrav ? (z - grav_z_) : z;
            break;
        case VibroAxis::Magnitude3D:
            axisVal = rmGrav ? (rawMag - grav_mag_) : rawMag;
            break;
    }

    if (vibro_ring_.availableWrite() == 0) {
        float discard = 0.0f;
        vibro_ring_.pop(discard);
    }
    vibro_ring_.push(axisVal);

    // Impact trigger processing using raw total vector magnitude in G.
    const float gMag = rawMag / kGravity;
    impact_live_g_.store(gMag, std::memory_order_relaxed);

    impact_ring_[impact_write_idx_] = ImpactSample{gMag, timestampNs};
    const std::size_t currentIdx = impact_write_idx_;
    impact_write_idx_ = (impact_write_idx_ + 1) % kImpactRingSize;
    ++impact_total_written_;

    const auto state = static_cast<TriggerState>(trigger_state_.load(std::memory_order_relaxed));
    const float fs = std::clamp(accel_rate_.sampleRateHz(), 20.0f, 1000.0f);

    if (state == TriggerState::Armed) {
        const float thresh = impact_threshold_g_.load(std::memory_order_relaxed);
        if (gMag >= thresh && impact_total_written_ > 4) {
            trigger_ts_ns_ = timestampNs;
            trigger_ring_index_ = currentIdx;
            trigger_pre_count_ = std::clamp<std::size_t>(
                static_cast<std::size_t>(fs * 0.5f),
                4,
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

    const int64_t winStart = impact_ring_[startIdx].tsNs;
    const int64_t winEnd = impact_ring_[(startIdx + totalCaptured - 1) % kImpactRingSize].tsNs;
    const float windowMs =
        (winEnd > winStart) ? static_cast<float>(winEnd - winStart) * 1.0e-6f : 2000.0f;
    const float trigNormX =
        (winEnd > winStart)
            ? std::clamp(
                  static_cast<float>(trigger_ts_ns_ - winStart) /
                      static_cast<float>(winEnd - winStart),
                  0.0f,
                  1.0f
              )
            : 0.25f;
    const float captureHz =
        (winEnd > winStart)
            ? static_cast<float>(totalCaptured - 1) / (static_cast<float>(winEnd - winStart) * 1.0e-9f)
            : accel_rate_.sampleRateHz();

    // Resample evenly into kImpactOutSize points for display & export.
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

    float peakG = 0.0f;
    float peakJerk = 0.0f;
    std::size_t peakSampleIdx = trigger_pre_count_;

    const float thresh = impact_threshold_g_.load(std::memory_order_relaxed);
    const float durationCutoff = std::max(1.25f, thresh * 0.5f);

    float prevG = impact_ring_[startIdx].gMag;
    int64_t prevTs = impact_ring_[startIdx].tsNs;

    for (std::size_t i = 0; i < totalCaptured; ++i) {
        const ImpactSample& s = impact_ring_[(startIdx + i) % kImpactRingSize];
        if (s.gMag > peakG) {
            peakG = s.gMag;
            peakSampleIdx = i;
        }
        if (i > 0 && s.tsNs > prevTs) {
            const float dtSec = static_cast<float>(s.tsNs - prevTs) * 1.0e-9f;
            if (dtSec >= 0.00025f) {
                const float jerk = std::fabs(s.gMag - prevG) / dtSec;
                if (jerk > peakJerk) {
                    peakJerk = jerk;
                }
            }
        }
        prevG = s.gMag;
        prevTs = s.tsNs;
    }

    std::size_t left = peakSampleIdx;
    while (left > 0) {
        if (impact_ring_[(startIdx + left - 1) % kImpactRingSize].gMag < durationCutoff) break;
        --left;
    }
    std::size_t right = peakSampleIdx;
    while (right + 1 < totalCaptured) {
        if (impact_ring_[(startIdx + right + 1) % kImpactRingSize].gMag < durationCutoff) break;
        ++right;
    }

    const int64_t tStart = impact_ring_[(startIdx + left) % kImpactRingSize].tsNs;
    const int64_t tEnd = impact_ring_[(startIdx + right) % kImpactRingSize].tsNs;
    const float durationMs =
        (tEnd > tStart) ? static_cast<float>(tEnd - tStart) * 1.0e-6f : 0.0f;

    // Trapezoidal integration of excess acceleration (g - 1) across primary pulse -> Impulse (G*ms) & Delta-V (m/s).
    double impulseGSec = 0.0;
    for (std::size_t i = left; i < right; ++i) {
        const ImpactSample& s0 = impact_ring_[(startIdx + i) % kImpactRingSize];
        const ImpactSample& s1 = impact_ring_[(startIdx + i + 1) % kImpactRingSize];
        if (s1.tsNs > s0.tsNs) {
            const double dtSec = static_cast<double>(s1.tsNs - s0.tsNs) * 1.0e-9;
            const double a0 = std::max(0.0, static_cast<double>(s0.gMag) - 1.0);
            const double a1 = std::max(0.0, static_cast<double>(s1.gMag) - 1.0);
            impulseGSec += 0.5 * (a0 + a1) * dtSec;
        }
    }
    const float impulseGms = static_cast<float>(impulseGSec * 1000.0);
    const float deltaVMps = static_cast<float>(impulseGSec * static_cast<double>(kGravity));

    const float maxRangeG = accel_max_range_g_.load(std::memory_order_relaxed);
    const bool saturated = (maxRangeG > 2.0f) && (peakG >= maxRangeG * 0.96f);

    impact_peak_g_.store(peakG, std::memory_order_relaxed);
    impact_duration_ms_.store(durationMs, std::memory_order_relaxed);
    impact_peak_jerk_.store(peakJerk, std::memory_order_relaxed);
    impact_window_ms_.store(windowMs, std::memory_order_relaxed);
    impact_trigger_norm_x_.store(trigNormX, std::memory_order_relaxed);
    impact_impulse_gms_.store(impulseGms, std::memory_order_relaxed);
    impact_delta_v_mps_.store(deltaVMps, std::memory_order_relaxed);
    impact_capture_hz_.store(captureHz, std::memory_order_relaxed);
    impact_saturated_.store(saturated, std::memory_order_relaxed);
    impact_valid_samples_.store(static_cast<int32_t>(totalCaptured), std::memory_order_relaxed);
    impact_capture_seq_.fetch_add(1, std::memory_order_release);
}

void SensorDsp::onGyroSample(float x, float y, float z, int64_t timestampNs) noexcept {
    gyro_rate_.pushTimestamp(timestampNs);
    gyro_x_.store(x, std::memory_order_relaxed);
    gyro_y_.store(y, std::memory_order_relaxed);
    gyro_z_.store(z, std::memory_order_relaxed);
}

void SensorDsp::onMagSample(float x, float y, float z, int64_t timestampNs) noexcept {
    mag_rate_.pushTimestamp(timestampNs);
    mag_event_count_.fetch_add(1, std::memory_order_relaxed);

    const float rawMag = std::sqrt(x * x + y * y + z * z);

    if (mag_tare_request_.exchange(false, std::memory_order_acquire)) {
        mag_tare_x_.store(x, std::memory_order_relaxed);
        mag_tare_y_.store(y, std::memory_order_relaxed);
        mag_tare_z_.store(z, std::memory_order_relaxed);
        mag_tare_scalar_.store(rawMag, std::memory_order_relaxed);
        mag_tare_active_.store(true, std::memory_order_relaxed);
        mag_write_idx_.store(0, std::memory_order_release);
        mag_count_.store(0, std::memory_order_release);
        mag_peak_delta_ut_.store(0.0f, std::memory_order_release);
    }

    mag_x_.store(x, std::memory_order_relaxed);
    mag_y_.store(y, std::memory_order_relaxed);
    mag_z_.store(z, std::memory_order_relaxed);

    const bool tared = mag_tare_active_.load(std::memory_order_relaxed);
    const float dx = tared ? (x - mag_tare_x_.load(std::memory_order_relaxed)) : x;
    const float dy = tared ? (y - mag_tare_y_.load(std::memory_order_relaxed)) : y;
    const float dz = tared ? (z - mag_tare_z_.load(std::memory_order_relaxed)) : z;
    // Rotation-invariant scalar anomaly: rotating the phone in Earth's field stays ~0.0 uT!
    const float scalarDelta = tared ? (rawMag - mag_tare_scalar_.load(std::memory_order_relaxed)) : rawMag;

    const float peakCandidate = tared ? std::fabs(scalarDelta) : rawMag;
    const float prevPeak = mag_peak_delta_ut_.load(std::memory_order_relaxed);
    if (peakCandidate > prevPeak) {
        mag_peak_delta_ut_.store(peakCandidate, std::memory_order_relaxed);
    }

    const std::size_t wi = mag_write_idx_.load(std::memory_order_relaxed);
    mag_ring_[wi] = MagVec{dx, dy, dz, rawMag, scalarDelta};
    mag_write_idx_.store((wi + 1) % kMagTraceSize, std::memory_order_release);
    const std::size_t c = mag_count_.load(std::memory_order_relaxed);
    if (c < kMagTraceSize) {
        mag_count_.store(c + 1, std::memory_order_release);
    }
}

void SensorDsp::computeVibroFrame() noexcept {
    if (vibro_reconfig_pending_.exchange(false, std::memory_order_acquire)) {
        vibro_fft_.configure(
            vibro_fft_size_.load(std::memory_order_relaxed),
            static_cast<WindowType>(vibro_window_.load(std::memory_order_relaxed))
        );
        vibro_smooth_init_ = false;
    }

    const std::size_t n = vibro_fft_.fftSize();
    const std::size_t bins = vibro_fft_.numBins();
    const std::size_t avail = vibro_ring_.availableRead();
    const std::size_t copyCount = std::min(n, avail);
    const float rawFs = accel_rate_.sampleRateHz();

    if (copyCount < 16 || rawFs < 5.0f) {
        std::fill_n(vibro_display_db_, bins, -100.0f);
        std::memset(vibro_telemetry_, 0, sizeof(vibro_telemetry_));
        vibro_telemetry_[0] = rawFs;
        vibro_telemetry_[14] = static_cast<float>(bins);
        vibro_telemetry_[15] = static_cast<float>(n);
        return;
    }

    std::memset(vibro_fft_input_, 0, n * sizeof(float));
    vibro_ring_.copyLatest(vibro_fft_input_ + (n - copyCount), copyCount);

    const std::size_t waveCopy = std::min(kVibroWaveSamples, copyCount);
    std::memset(vibro_wave_, 0, sizeof(vibro_wave_));
    std::memcpy(
        vibro_wave_ + (kVibroWaveSamples - waveCopy),
        vibro_fft_input_ + (n - waveCopy),
        waveCopy * sizeof(float)
    );

    const std::size_t statStart = n - copyCount;
    double meanSum = 0.0;
    double sumSqTotal = 0.0;
    float minVal = vibro_fft_input_[statStart];
    float maxVal = minVal;
    float peakAbs = 0.0f;
    for (std::size_t i = statStart; i < n; ++i) {
        const float v = vibro_fft_input_[i];
        meanSum += static_cast<double>(v);
        sumSqTotal += static_cast<double>(v) * static_cast<double>(v);
        if (v < minVal) minVal = v;
        if (v > maxVal) maxVal = v;
        const float a = std::fabs(v);
        if (a > peakAbs) peakAbs = a;
    }
    const double mean = meanSum / static_cast<double>(copyCount);
    double m2 = 0.0;
    double m4 = 0.0;
    for (std::size_t i = statStart; i < n; ++i) {
        const double d = static_cast<double>(vibro_fft_input_[i]) - mean;
        const double d2 = d * d;
        m2 += d2;
        m4 += d2 * d2;
    }
    const double var = m2 / static_cast<double>(copyCount);
    const float rmsAcMps2 = static_cast<float>(std::sqrt(std::max(var, 0.0)));
    const float rmsTotalMps2 = static_cast<float>(std::sqrt(sumSqTotal / static_cast<double>(copyCount)));
    const float crestFactor = (rmsAcMps2 > 1e-4f) ? (peakAbs / rmsAcMps2) : 0.0f;
    const float excessKurtosis =
        (copyCount > 3 && var > 1e-8)
            ? static_cast<float>((m4 / static_cast<double>(copyCount)) / (var * var) - 3.0)
            : 0.0f;

    for (std::size_t i = statStart; i < n; ++i) {
        vibro_fft_input_[i] -= static_cast<float>(mean);
    }
    vibro_fft_.computeMagnitudeSpectrum(vibro_fft_input_, vibro_mag_lin_, vibro_mag_db_, -100.0f);

    const float fillScale = static_cast<float>(n) / static_cast<float>(copyCount);
    if (copyCount < n && fillScale > 1.01f) {
        const float dbBoost = 20.0f * std::log10(fillScale);
        for (std::size_t k = 0; k < bins; ++k) {
            vibro_mag_lin_[k] *= fillScale;
            vibro_mag_db_[k] = std::min(20.0f, vibro_mag_db_[k] + dbBoost);
        }
    }

    const int32_t smMode = vibro_smoothing_.load(std::memory_order_relaxed);
    if (!vibro_smooth_init_ || smMode == 0) {
        std::memcpy(vibro_display_db_, vibro_mag_db_, bins * sizeof(float));
        vibro_smooth_init_ = true;
    } else {
        const float alpha = (smMode == 1) ? 0.30f : 0.10f;
        for (std::size_t k = 0; k < bins; ++k) {
            vibro_display_db_[k] = vibro_display_db_[k] * (1.0f - alpha) + vibro_mag_db_[k] * alpha;
        }
    }

    const float minSearchHz = std::min(vibro_min_hz_.load(std::memory_order_relaxed), rawFs * 0.40f);
    const HarmonicAnalysis h = vibro_fft_.analyzeHarmonics(
        vibro_display_db_, rawFs, minSearchHz, rawFs * 0.45f, -55.0f, 10.0f
    );

    const float velHighHz = std::min(1000.0f, rawFs * 0.45f);
    const float rmsVelMmS =
        (velHighHz > 11.0f)
            ? vibro_fft_.computeBandRmsVelocityMmPerSec(vibro_mag_lin_, rawFs, 10.0f, velHighHz)
            : 0.0f;

    const float rmsMps2Out = remove_gravity_.load(std::memory_order_relaxed) ? rmsAcMps2 : rmsTotalMps2;

    vibro_telemetry_[0] = rawFs;
    vibro_telemetry_[1] = h.fundamentalHz;
    vibro_telemetry_[2] = h.fundamentalDb;
    vibro_telemetry_[3] = h.fundamentalHz * 60.0f;
    vibro_telemetry_[4] = h.harmonic2Hz;
    vibro_telemetry_[5] = h.harmonic2RelDb;
    vibro_telemetry_[6] = h.harmonic3Hz;
    vibro_telemetry_[7] = h.harmonic3RelDb;
    vibro_telemetry_[8] = h.harmonic4Hz;
    vibro_telemetry_[9] = h.harmonic4RelDb;
    vibro_telemetry_[10] = static_cast<float>(h.diagnosticFlag);
    vibro_telemetry_[11] = rmsMps2Out;
    vibro_telemetry_[12] = rmsMps2Out / kGravity;
    vibro_telemetry_[13] = peakAbs / kGravity;
    vibro_telemetry_[14] = static_cast<float>(bins);
    vibro_telemetry_[15] = static_cast<float>(n);
    vibro_telemetry_[16] = rmsVelMmS;
    vibro_telemetry_[17] = static_cast<float>(classifyIso20816Zone(rmsVelMmS));
    vibro_telemetry_[18] = crestFactor;
    vibro_telemetry_[19] = excessKurtosis;
    vibro_telemetry_[20] = (maxVal - minVal) / kGravity;
    vibro_telemetry_[21] = h.snrDb;
    vibro_telemetry_[22] = h.thdPercent;
    vibro_telemetry_[23] = static_cast<float>(detectMainsFlag(h.fundamentalHz));
}

void SensorDsp::updateMagTelemetry() noexcept {
    if (mag_peak_reset_req_.exchange(false, std::memory_order_acquire)) {
        mag_peak_delta_ut_.store(0.0f, std::memory_order_relaxed);
    }

    const float magFs = mag_rate_.sampleRateHz();
    const std::size_t count = mag_count_.load(std::memory_order_acquire);
    const std::size_t wi = mag_write_idx_.load(std::memory_order_acquire);

    if (count == 0) {
        std::memset(mag_trace_, 0, sizeof(mag_trace_));
        std::fill_n(mag_fft_db_, kMagFftBins, -80.0f);
        std::memset(mag_telemetry_, 0, sizeof(mag_telemetry_));
        mag_telemetry_[8] = gyro_rate_.sampleRateHz();
        mag_telemetry_[9] = gyro_x_.load(std::memory_order_relaxed);
        mag_telemetry_[10] = gyro_y_.load(std::memory_order_relaxed);
        mag_telemetry_[11] = gyro_z_.load(std::memory_order_relaxed);
        mag_telemetry_[18] = static_cast<float>(mag_event_count_.load(std::memory_order_relaxed));
        return;
    }

    const float x = mag_x_.load(std::memory_order_relaxed);
    const float y = mag_y_.load(std::memory_order_relaxed);
    const float z = mag_z_.load(std::memory_order_relaxed);
    const float rawMag = std::sqrt(x * x + y * y + z * z);
    const float horiz = std::sqrt(x * x + y * y);
    const float inclinationDeg = std::atan2(z, std::max(horiz, 1e-6f)) * kRadToDeg;

    const bool tared = mag_tare_active_.load(std::memory_order_relaxed);
    const float dx = tared ? (x - mag_tare_x_.load(std::memory_order_relaxed)) : x;
    const float dy = tared ? (y - mag_tare_y_.load(std::memory_order_relaxed)) : y;
    const float dz = tared ? (z - mag_tare_z_.load(std::memory_order_relaxed)) : z;
    const float vecDelta = std::sqrt(dx * dx + dy * dy + dz * dz);
    const float tareScalar = mag_tare_scalar_.load(std::memory_order_relaxed);
    const float scalarDelta = tared ? (rawMag - tareScalar) : rawMag;

    // Flatten ring chronologically:
    // - mag_trace_ holds rotation-invariant signed scalar delta when tared, or total |B| when untared.
    // - scalarVar computes rotation-invariant fluctuation RMS (tilting the phone in Earth's field ~0 uT!).
    const std::size_t start = (wi + kMagTraceSize - count) % kMagTraceSize;
    double meanScalar = 0.0;
    double meanX = 0.0, meanY = 0.0, meanZ = 0.0;
    std::memset(mag_trace_, 0, sizeof(mag_trace_));
    for (std::size_t i = 0; i < count; ++i) {
        const MagVec& v = mag_ring_[(start + i) % kMagTraceSize];
        mag_trace_[kMagTraceSize - count + i] = tared ? v.scalarDelta : v.rawMag;
        meanScalar += static_cast<double>(v.rawMag);
        meanX += static_cast<double>(v.dx);
        meanY += static_cast<double>(v.dy);
        meanZ += static_cast<double>(v.dz);
    }
    const double invN = 1.0 / static_cast<double>(count);
    meanScalar *= invN;
    meanX *= invN;
    meanY *= invN;
    meanZ *= invN;

    double scalarVar = 0.0;
    if (count > 1) {
        for (std::size_t i = 0; i < count; ++i) {
            const MagVec& v = mag_ring_[(start + i) % kMagTraceSize];
            const double ds = static_cast<double>(v.rawMag) - meanScalar;
            scalarVar += ds * ds;
        }
        scalarVar *= invN;
    }
    const float acScalarRms = static_cast<float>(std::sqrt(std::max(scalarVar, 0.0)));

    // True 3-axis vector PSD for stationary AC frequency detection (immune to rectification doubling).
    std::memset(mag_fft_power_, 0, sizeof(mag_fft_power_));
    if (count >= 16) {
        const std::size_t offset = kMagTraceSize - count;
        for (int axis = 0; axis < 3; ++axis) {
            std::memset(mag_axis_buf_, 0, sizeof(mag_axis_buf_));
            const double mu = (axis == 0) ? meanX : (axis == 1 ? meanY : meanZ);
            for (std::size_t i = 0; i < count; ++i) {
                const MagVec& v = mag_ring_[(start + i) % kMagTraceSize];
                const float val = (axis == 0) ? v.dx : (axis == 1 ? v.dy : v.dz);
                mag_axis_buf_[offset + i] = val - static_cast<float>(mu);
            }
            mag_fft_.computeMagnitudeSpectrum(mag_axis_buf_, mag_fft_lin_tmp_, nullptr, -80.0f);
            for (std::size_t k = 0; k < kMagFftBins; ++k) {
                const float m = mag_fft_lin_tmp_[k];
                mag_fft_power_[k] += m * m;
            }
        }
        for (std::size_t k = 0; k < kMagFftBins; ++k) {
            const float magVec = std::sqrt(std::max(mag_fft_power_[k], 1e-8f));
            mag_fft_db_[k] = std::max(-80.0f, 20.0f * std::log10(magVec));
        }
    } else {
        std::fill_n(mag_fft_db_, kMagFftBins, -80.0f);
    }

    float peakAcHz = 0.0f;
    float peakAcDb = -80.0f;
    float acSnrDb = 0.0f;
    if (count >= 32 && magFs > 5.0f) {
        const float floorDb = mag_fft_.estimateNoiseFloorDb(mag_fft_db_, magFs, 1.0f, magFs * 0.48f);
        if (mag_fft_.findPeakParabolic(mag_fft_db_, magFs, 1.0f, magFs * 0.48f, peakAcHz, peakAcDb)) {
            acSnrDb = std::max(0.0f, peakAcDb - floorDb);
            if (acSnrDb < 6.0f) peakAcHz = 0.0f;
        }
    }

    const float resolveStatus = (magFs >= 125.0f) ? 2.0f : (magFs >= 102.0f ? 1.0f : 0.0f);

    mag_telemetry_[0] = magFs;
    mag_telemetry_[1] = x;
    mag_telemetry_[2] = y;
    mag_telemetry_[3] = z;
    mag_telemetry_[4] = rawMag;
    mag_telemetry_[5] = scalarDelta;
    mag_telemetry_[6] = acScalarRms;
    mag_telemetry_[7] = tared ? 1.0f : 0.0f;
    mag_telemetry_[8] = gyro_rate_.sampleRateHz();
    mag_telemetry_[9] = gyro_x_.load(std::memory_order_relaxed);
    mag_telemetry_[10] = gyro_y_.load(std::memory_order_relaxed);
    mag_telemetry_[11] = gyro_z_.load(std::memory_order_relaxed);
    mag_telemetry_[12] = mag_peak_delta_ut_.load(std::memory_order_relaxed);
    mag_telemetry_[13] = inclinationDeg;
    mag_telemetry_[14] = peakAcHz;
    mag_telemetry_[15] = (acSnrDb >= 6.0f) ? (resolveStatus + 10.0f) : resolveStatus;
    mag_telemetry_[16] = vecDelta;
    mag_telemetry_[17] = tareScalar;
    mag_telemetry_[18] = static_cast<float>(mag_event_count_.load(std::memory_order_relaxed));
    mag_telemetry_[19] = static_cast<float>(count);
}

void SensorDsp::updateImpactTelemetry() noexcept {
    const auto state = static_cast<TriggerState>(trigger_state_.load(std::memory_order_relaxed));
    const int32_t validCap = impact_valid_samples_.load(std::memory_order_relaxed);
    const bool showLivePreview = (state != TriggerState::TriggeredFrozen) && (validCap == 0);

    // While waiting for a trigger (and no frozen capture exists), show real live rolling G-force trace!
    if (showLivePreview && impact_total_written_ > 1) {
        const float fs = std::clamp(accel_rate_.sampleRateHz(), 20.0f, 1000.0f);
        const std::size_t previewCount = std::min<std::size_t>(
            impact_total_written_,
            std::clamp<std::size_t>(static_cast<std::size_t>(fs * 2.0f), 32, kImpactRingSize)
        );
        const std::size_t startIdx = (impact_write_idx_ + kImpactRingSize - previewCount) % kImpactRingSize;
        for (std::size_t outIdx = 0; outIdx < kImpactOutSize; ++outIdx) {
            const float pos = (static_cast<float>(outIdx) * static_cast<float>(previewCount - 1)) /
                              static_cast<float>(kImpactOutSize - 1);
            const std::size_t i0 = static_cast<std::size_t>(pos);
            const std::size_t i1 = std::min(i0 + 1, previewCount - 1);
            const float frac = pos - static_cast<float>(i0);
            const float g0 = impact_ring_[(startIdx + i0) % kImpactRingSize].gMag;
            const float g1 = impact_ring_[(startIdx + i1) % kImpactRingSize].gMag;
            impact_wave_g_[outIdx] = g0 + frac * (g1 - g0);
        }
    }

    impact_telemetry_[0] = accel_rate_.sampleRateHz();
    impact_telemetry_[1] = static_cast<float>(state);
    impact_telemetry_[2] = impact_live_g_.load(std::memory_order_relaxed);
    impact_telemetry_[3] = impact_threshold_g_.load(std::memory_order_relaxed);
    impact_telemetry_[4] = impact_peak_g_.load(std::memory_order_relaxed);
    impact_telemetry_[5] = impact_duration_ms_.load(std::memory_order_relaxed);
    impact_telemetry_[6] = impact_peak_jerk_.load(std::memory_order_relaxed);
    impact_telemetry_[7] = impact_window_ms_.load(std::memory_order_relaxed);
    impact_telemetry_[8] = static_cast<float>(impact_capture_seq_.load(std::memory_order_acquire));
    impact_telemetry_[9] = static_cast<float>(validCap);
    impact_telemetry_[10] = impact_auto_rearm_.load(std::memory_order_relaxed) ? 1.0f : 0.0f;
    impact_telemetry_[11] = impact_trigger_norm_x_.load(std::memory_order_relaxed);
    impact_telemetry_[12] = impact_impulse_gms_.load(std::memory_order_relaxed);
    impact_telemetry_[13] = impact_delta_v_mps_.load(std::memory_order_relaxed);
    impact_telemetry_[14] = impact_capture_hz_.load(std::memory_order_relaxed);
    impact_telemetry_[15] = impact_saturated_.load(std::memory_order_relaxed) ? 1.0f : 0.0f;
    impact_telemetry_[16] = showLivePreview ? 1.0f : 0.0f;
    impact_telemetry_[17] = static_cast<float>(accel_event_count_.load(std::memory_order_relaxed));
}

}  // namespace vibrascope
