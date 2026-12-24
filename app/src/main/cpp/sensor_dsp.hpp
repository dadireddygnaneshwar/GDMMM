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

class SensorDsp {
public:
    static constexpr std::size_t kVibroRingCapacity = 4096;
    static constexpr std::size_t kMaxVibroFftSize = 2048;
    static constexpr std::size_t kMaxVibroBins = kMaxVibroFftSize / 2 + 1;
    static constexpr std::size_t kVibroWaveSamples = 512;
    static constexpr std::size_t kVibroTelemetrySize = 16;

    static constexpr std::size_t kMagTraceSize = 256;
    static constexpr std::size_t kMagTelemetrySize = 12;

    static constexpr std::size_t kImpactRingSize = 2048;
    static constexpr std::size_t kImpactOutSize = 1024;  // resampled/copied output curve
    static constexpr std::size_t kImpactTelemetrySize = 12;

    static constexpr float kGravity = 9.80665f;

    SensorDsp() noexcept;

    void resetAll() noexcept;

    // Configuration
    void setVibroAxis(VibroAxis axis) noexcept;
    void setGravityRemoval(bool enabled) noexcept;
    void configureVibroFft(std::size_t fftSize, WindowType window) noexcept;

    void setMagTare() noexcept;
    void clearMagTare() noexcept;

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
    float* vibroMagDbData() noexcept { return vibro_mag_db_; }
    float* vibroWaveData() noexcept { return vibro_wave_; }
    float* vibroTelemetryData() noexcept { return vibro_telemetry_; }

    float* magTraceData() noexcept { return mag_trace_; }
    float* magTelemetryData() noexcept { return mag_telemetry_; }

    float* impactWaveData() noexcept { return impact_wave_g_; }
    float* impactTelemetryData() noexcept { return impact_telemetry_; }

    float accelSampleRateHz() const noexcept { return accel_fs_.load(std::memory_order_relaxed); }
    float gyroSampleRateHz() const noexcept { return gyro_fs_.load(std::memory_order_relaxed); }
    float magSampleRateHz() const noexcept { return mag_fs_.load(std::memory_order_relaxed); }

private:
    static void updateRateEstimate(
        int64_t timestampNs,
        int64_t& lastTimestampNs,
        std::atomic<float>& fsOut
    ) noexcept;

    void finalizeImpactCapture() noexcept;

    // Vibro state
    std::atomic<int32_t> vibro_axis_{static_cast<int32_t>(VibroAxis::Z)};
    std::atomic<bool> remove_gravity_{true};
    std::atomic<std::size_t> vibro_fft_size_{512};
    std::atomic<int32_t> vibro_window_{static_cast<int32_t>(WindowType::Hann)};
    std::atomic<bool> vibro_reconfig_pending_{true};

    int64_t last_accel_ts_ = 0;
    std::atomic<float> accel_fs_{100.0f};
    float grav_x_ = 0.0f, grav_y_ = 0.0f, grav_z_ = 0.0f;
    bool grav_init_ = false;

    SpscRingBuffer<float, kVibroRingCapacity> vibro_ring_;
    float vibro_fft_input_[kMaxVibroFftSize]{};
    float vibro_mag_lin_[kMaxVibroBins]{};
    float vibro_mag_db_[kMaxVibroBins]{};
    float vibro_wave_[kVibroWaveSamples]{};
    float vibro_telemetry_[kVibroTelemetrySize]{};
    FftEngine vibro_fft_;

    // Gyro state (for diagnostics live Hz readout)
    int64_t last_gyro_ts_ = 0;
    std::atomic<float> gyro_fs_{0.0f};
    std::atomic<float> gyro_x_{0.0f}, gyro_y_{0.0f}, gyro_z_{0.0f};

    // Magnetometer state
    int64_t last_mag_ts_ = 0;
    std::atomic<float> mag_fs_{0.0f};
    std::atomic<float> mag_x_{0.0f}, mag_y_{0.0f}, mag_z_{0.0f};
    std::atomic<float> mag_tare_x_{0.0f}, mag_tare_y_{0.0f}, mag_tare_z_{0.0f};
    std::atomic<bool> mag_tare_active_{false};
    std::atomic<bool> mag_tare_request_{false};
    float mag_ring_[kMagTraceSize]{};
    std::size_t mag_write_idx_ = 0;
    std::size_t mag_count_ = 0;
    float mag_ac_hp_ = 0.0f;
    float mag_prev_delta_ = 0.0f;
    float mag_trace_[kMagTraceSize]{};
    float mag_telemetry_[kMagTelemetrySize]{};

    // Impact Pre/Post-Trigger buffer (500 ms pre, 1500 ms post)
    struct ImpactSample {
        float gMag;
        float tOffsetMs;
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

    std::atomic<float> impact_live_g_{1.0f};
    std::atomic<float> impact_peak_g_{0.0f};
    std::atomic<float> impact_duration_ms_{0.0f};
    std::atomic<float> impact_peak_jerk_{0.0f};
    std::atomic<float> impact_window_ms_{2000.0f};
    std::atomic<int32_t> impact_valid_samples_{0};

    float impact_wave_g_[kImpactOutSize]{};
    float impact_telemetry_[kImpactTelemetrySize]{};
};

}  // namespace vibrascope
