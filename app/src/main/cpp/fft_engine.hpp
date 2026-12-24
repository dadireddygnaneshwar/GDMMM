#pragma once

#include <cstddef>
#include <cstdint>

namespace vibrascope {

enum class WindowType : int32_t {
    Hann = 0,
    BlackmanHarris = 1,
    FlatTop = 2
};

struct HarmonicAnalysis {
    float fundamentalHz = 0.0f;
    float fundamentalDb = -120.0f;
    float noiseFloorDb = -120.0f;
    float snrDb = 0.0f;
    float thdPercent = 0.0f;
    float harmonic2Hz = 0.0f;
    float harmonic2RelDb = -120.0f;  // relative to f0
    float harmonic3Hz = 0.0f;
    float harmonic3RelDb = -120.0f;  // relative to f0
    float harmonic4Hz = 0.0f;
    float harmonic4RelDb = -120.0f;  // relative to f0
    int32_t diagnosticFlag = 0;      // 0=OK/Quiet, 1=Unbalance(1x), 2=Misalignment(2x), 3=Harmonics/Bearing
};

/**
 * Lightweight 2nd-order Direct Form II Transposed Biquad Filter.
 */
struct Biquad {
    float b0 = 1.0f, b1 = 0.0f, b2 = 0.0f;
    float a1 = 0.0f, a2 = 0.0f;
    float z1 = 0.0f, z2 = 0.0f;

    void reset() noexcept {
        z1 = 0.0f;
        z2 = 0.0f;
    }

    float process(float x) noexcept {
        const float y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return y;
    }

    static Biquad makeDcBlock(float sampleRate, float cutoffHz = 5.0f) noexcept;
    static Biquad makeHighPass(float sampleRate, float cutoffHz, float q = 0.70710678f) noexcept;
    static Biquad makeLowPass(float sampleRate, float cutoffHz, float q = 0.70710678f) noexcept;
    static Biquad makeBandPass(float sampleRate, float centerHz, float q = 1.0f) noexcept;
};

/**
 * IEC 61672 A-weighting filter implemented as 3 cascaded Biquads.
 * Dynamically computed for any sample rate via bilinear transform.
 */
class AWeightingFilter {
public:
    void configure(float sampleRate) noexcept;
    void reset() noexcept;
    float process(float x) noexcept;
    float magnitudeResponseDb(float freqHz) const noexcept;

private:
    Biquad stages_[3]{};
    float sample_rate_ = 48000.0f;
};

/**
 * IEC 61672 C-weighting filter implemented as 2 cascaded Biquads.
 * Dynamically computed for any sample rate via bilinear transform (0 dB @ 1 kHz).
 */
class CWeightingFilter {
public:
    void configure(float sampleRate) noexcept;
    void reset() noexcept;
    float process(float x) noexcept;
    float magnitudeResponseDb(float freqHz) const noexcept;

private:
    Biquad stages_[2]{};
    float sample_rate_ = 48000.0f;
};

/**
 * Self-contained, zero-allocation (after configure) in-place Radix-2 Cooley-Tukey FFT.
 * Supports sizes: 256, 512, 1024, 2048, 4096, 8192.
 */
class FftEngine {
public:
    static constexpr std::size_t kMaxFftSize = 8192;
    static constexpr std::size_t kMaxBins = kMaxFftSize / 2 + 1;

    FftEngine() noexcept;

    bool configure(std::size_t fftSize, WindowType window) noexcept;
    std::size_t fftSize() const noexcept { return size_; }
    std::size_t numBins() const noexcept { return size_ / 2 + 1; }
    WindowType windowType() const noexcept { return window_type_; }
    float coherentGain() const noexcept { return coherent_gain_; }
    /** Equivalent Noise Bandwidth in bins (exact Parseval correction for broadband summation). */
    float enbw() const noexcept { return enbw_; }

    /**
     * Compute single-sided magnitude spectrum (peak linear amplitude and dB) from `size_` real samples.
     * Writes `numBins()` elements into `outMagLinear` (if non-null) and `outMagDb` (if non-null).
     * Returns RMS of the unwindowed input block. Zero heap allocations.
     */
    float computeMagnitudeSpectrum(
        const float* inputSamples,
        float* outMagLinear,
        float* outMagDb,
        float floorDb = -120.0f
    ) noexcept;

    /**
     * Find dominant peak in [minHz, maxHz] using parabolic (quadratic) interpolation
     * (5-point quadratic fit for Flat-Top window) on the dB magnitude spectrum.
     */
    bool findPeakParabolic(
        const float* magDb,
        float sampleRate,
        float minHz,
        float maxHz,
        float& outFreqHz,
        float& outPeakDb
    ) const noexcept;

    /**
     * Robust noise floor estimate in dB (median of stride-sampled bins in [minHz, maxHz]).
     * Zero heap allocations.
     */
    float estimateNoiseFloorDb(
        const float* magDb,
        float sampleRate,
        float minHz,
        float maxHz
    ) const noexcept;

    /**
     * Detect fundamental f0 in [minHz, maxHz], measure 2x/3x/4x harmonics relative to f0,
     * compute noise floor, SNR, and THD% (harmonics 2x..5x).
     * Only sets diagnostic fault flags when SNR >= minSnrDb.
     */
    HarmonicAnalysis analyzeHarmonics(
        const float* magDb,
        float sampleRate,
        float minHz,
        float maxHz,
        float minPeakDb = -90.0f,
        float minSnrDb = 10.0f
    ) const noexcept;

    /**
     * Frequency-domain Parseval integration of single-sided acceleration peak spectrum (m/s^2)
     * into ISO 20816-3 band-limited RMS vibration velocity (mm/s).
     */
    float computeBandRmsVelocityMmPerSec(
        const float* magLinearMps2,
        float sampleRate,
        float minHz,
        float maxHz
    ) const noexcept;

    /**
     * In-place complex Radix-2 Cooley-Tukey FFT.
     */
    void executeInPlace(float* real, float* imag) const noexcept;

private:
    void buildBitReverseLut() noexcept;
    void buildTwiddleLut() noexcept;
    void buildWindowLut() noexcept;
    float interpolatePeakDbNear(const float* magDb, float targetBin, int radius) const noexcept;

    std::size_t size_ = 1024;
    int log2_size_ = 10;
    WindowType window_type_ = WindowType::Hann;
    float coherent_gain_ = 0.5f;
    float enbw_ = 1.5f;

    // Static preallocated scratch & LUT arrays (zero dynamic memory allocation).
    uint16_t bit_rev_[kMaxFftSize]{};
    float cos_lut_[kMaxFftSize / 2]{};
    float sin_lut_[kMaxFftSize / 2]{};
    float window_lut_[kMaxFftSize]{};
    float real_buf_[kMaxFftSize]{};
    float imag_buf_[kMaxFftSize]{};
};

}  // namespace vibrascope
