#pragma once

#include "fft_engine.hpp"
#include "ring_buffer.hpp"

#include <atomic>
#include <cstddef>
#include <cstdint>

namespace vibrascope {

enum class VibroAxis : int32_t {
    X = 0,
    Y = 1,
    Z = 2,
    Magnitude3D = 3
};

enum class TriggerState : int32_t {
    Disarmed = 0,
    Armed = 1,
    CapturingPost = 2,
    TriggeredFrozen = 3
};

/**
 * Outlier-resistant empirical sample-rate estimator using a 16-sample ring
 * of timestamp deltas and trimmed mean (drops min 2 and max 2 outliers).
 * Zero heap allocations.
 */
class RateEstimator {
public:
    void reset(float initialHz = 0.0f) noexcept;
    void pushTimestamp(int64_t timestampNs) noexcept;
    float sampleRateHz() const noexcept { return estimated_hz_.load(std::memory_order_relaxed); }

private:
    static constexpr std::size_t kWindow = 16;
    int64_t last_ts_ = 0;
    int64_t dt_ring_[kWindow]{};
    std::size_t write_idx_ = 0;
    std::size_t count_ = 0;
    std::atomic<float> estimated_hz_{0.0f};
};

class SensorDsp {
public:
    static constexpr std::size_t kVibroRingCapacity = 4096;
    static constexpr std::size_t kMaxVibroFftSize = 2048;
    static constexpr std::size_t kMaxVibroBins = kMaxVibroFftSize / 2 + 1;
    static constexpr std::size_t kVibroWaveSamples = 512;
    static constexpr std::size_t kVibroTelemetrySize = 24;

    static constexpr std::size_t kMagTraceSize = 256;
    static constexpr std::size_t kMagFftBins = kMagTraceSize / 2 + 1;
    static constexpr std::size_t kMagTelemetrySize = 20;

    static constexpr std::size_t kImpactRingSize = 2048;
    static constexpr std::size_t kImpactOutSize = 1024;
    static constexpr std::size_t kImpactTelemetrySize = 18;

    static constexpr float kGravity = 9.80665f;

    SensorDsp() noexcept;

    void resetAll() noexcept;

    // Configuration
    void setVibroAxis(VibroAxis axis) noexcept;
    void setGravityRemoval(bool enabled) noexcept;
    void configureVibroFft(std::size_t fftSize, WindowType window) noexcept;
    void setVibroSmoothing(int32_t mode) noexcept;  // 0=off, 1=med, 2=slow
    void setVibroMinFreqHz(float minHz) noexcept;
    void setAccelMaxRangeMps2(float maxRangeMps2) noexcept;

    void setMagTare() noexcept;
    void clearMagTare() noexcept;
    void resetMagPeakHold() noexcept;

    void setImpactThresholdG(float thresholdG) noexcept;
    void setImpactAutoRearm(bool autoRearm) noexcept;
    void armImpactTrigger() noexcept;
    void disarmImpactTrigger() noexcept;
    void forceImpactRearm() noexcept;

    // High-frequency sensor ingestion (zero heap allocations)
    void onAccelSample(float x, float y, float z, int64_t timestampNs) noexcept;
    void onGyroSample(float x, float y, float z, int64_t timestampNs) noexcept;
    void onMagSample(float x, float y, float z, int64_t timestampNs) noexcept;

    // Frame snapshots into preallocated direct-buffer arrays
    void computeVibroFrame() noexcept;
    void updateMagTelemetry() noexcept;
    void updateImpactTelemetry() noexcept;

    // Direct buffer pointers for zero-copy JNI ByteBuffer mapping
    float* vibroMagDbData() noexcept { return vibro_display_db_; }
    float* vibroWaveData() noexcept { return vibro_wave_; }
    float* vibroTelemetryData() noexcept { return vibro_telemetry_; }

    float* magTraceData() noexcept { return mag_trace_; }
    float* magMagDbData() noexcept { return mag_fft_db_; }
    float* magTelemetryData() noexcept { return mag_telemetry_; }

    float* impactWaveData() noexcept { return impact_wave_g_; }
    float* impactTelemetryData() noexcept { return impact_telemetry_; }

    float accelSampleRateHz() const noexcept { return accel_rate_.sampleRateHz(); }
    float gyroSampleRateHz() const noexcept { return gyro_rate_.sampleRateHz(); }
    float magSampleRateHz() const noexcept { return mag_rate_.sampleRateHz(); }

private:
    void finalizeImpactCapture() noexcept;

    // Vibro state
    std::atomic<int32_t> vibro_axis_{static_cast<int32_t>(VibroAxis::Z)};
    std::atomic<bool> remove_gravity_{true};
    std::atomic<std::size_t> vibro_fft_size_{512};
    std::atomic<int32_t> vibro_window_{static_cast<int32_t>(WindowType::Hann)};
    std::atomic<int32_t> vibro_smoothing_{1};
    std::atomic<float> vibro_min_hz_{5.0f};
    std::atomic<bool> vibro_reconfig_pending_{true};
    std::atomic<float> accel_max_range_g_{0.0f};

    RateEstimator accel_rate_;
    std::atomic<uint32_t> accel_event_count_{0};
    float grav_x_ = 0.0f, grav_y_ = 0.0f, grav_z_ = 0.0f, grav_mag_ = 0.0f;
    bool grav_init_ = false;

    SpscRingBuffer<float, kVibroRingCapacity> vibro_ring_;
    float vibro_fft_input_[kMaxVibroFftSize]{};
    float vibro_mag_lin_[kMaxVibroBins]{};
    float vibro_mag_db_[kMaxVibroBins]{};
    float vibro_display_db_[kMaxVibroBins]{};
    bool vibro_smooth_init_ = false;
    float vibro_wave_[kVibroWaveSamples]{};
    float vibro_telemetry_[kVibroTelemetrySize]{};
    FftEngine vibro_fft_;

    // Gyro state (for diagnostics live Hz readout)
    RateEstimator gyro_rate_;
    std::atomic<float> gyro_x_{0.0f}, gyro_y_{0.0f}, gyro_z_{0.0f};

    // Magnetometer state:
    // - Signed scalar delta (|B| - |B_tare|) is 100% rotation-invariant for real anomaly detection.
    // - 3-axis signed delta vector (dx, dy, dz) powers stationary AC PSD without rectification doubling.
    struct MagVec {
        float dx;
        float dy;
        float dz;
        float rawMag;
        float scalarDelta;
    };
    RateEstimator mag_rate_;
    std::atomic<uint32_t> mag_event_count_{0};
    std::atomic<float> mag_x_{0.0f}, mag_y_{0.0f}, mag_z_{0.0f};
    std::atomic<float> mag_tare_x_{0.0f}, mag_tare_y_{0.0f}, mag_tare_z_{0.0f};
    std::atomic<float> mag_tare_scalar_{0.0f};
    std::atomic<bool> mag_tare_active_{false};
    std::atomic<bool> mag_tare_request_{false};
    std::atomic<bool> mag_peak_reset_req_{false};
    std::atomic<float> mag_peak_delta_ut_{0.0f};
    MagVec mag_ring_[kMagTraceSize]{};
    std::atomic<std::size_t> mag_write_idx_{0};
    std::atomic<std::size_t> mag_count_{0};
    float mag_trace_[kMagTraceSize]{};
    float mag_axis_buf_[kMagTraceSize]{};
    float mag_fft_lin_tmp_[kMagFftBins]{};
    float mag_fft_power_[kMagFftBins]{};
    float mag_fft_db_[kMagFftBins]{};
    float mag_telemetry_[kMagTelemetrySize]{};
    FftEngine mag_fft_;

    // Impact Pre/Post-Trigger buffer (500 ms pre, 1500 ms post)
    struct ImpactSample {
        float gMag;
        int64_t tsNs;
    };
    ImpactSample impact_ring_[kImpactRingSize]{};
    std::size_t impact_write_idx_ = 0;
    std::size_t impact_total_written_ = 0;

    std::atomic<float> impact_threshold_g_{3.0f};
    std::atomic<bool> impact_auto_rearm_{false};
    std::atomic<int32_t> trigger_state_{static_cast<int32_t>(TriggerState::Armed)};
    std::atomic<uint32_t> impact_capture_seq_{0};

    int64_t trigger_ts_ns_ = 0;
    std::size_t trigger_post_count_ = 0;
    std::size_t trigger_post_target_ = 150;
    std::size_t trigger_pre_count_ = 50;
    std::size_t trigger_ring_index_ = 0;

    std::atomic<float> impact_live_g_{0.0f};
    std::atomic<float> impact_peak_g_{0.0f};
    std::atomic<float> impact_duration_ms_{0.0f};
    std::atomic<float> impact_peak_jerk_{0.0f};
    std::atomic<float> impact_window_ms_{0.0f};
    std::atomic<float> impact_trigger_norm_x_{0.25f};
    std::atomic<float> impact_impulse_gms_{0.0f};
    std::atomic<float> impact_delta_v_mps_{0.0f};
    std::atomic<float> impact_capture_hz_{0.0f};
    std::atomic<bool> impact_saturated_{false};
    std::atomic<int32_t> impact_valid_samples_{0};

    float impact_wave_g_[kImpactOutSize]{};
    float impact_telemetry_[kImpactTelemetrySize]{};
};

}  // namespace vibrascope
