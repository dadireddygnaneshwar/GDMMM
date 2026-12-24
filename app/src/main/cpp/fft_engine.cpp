#include "fft_engine.hpp"

#include <algorithm>
#include <cmath>

namespace vibrascope {

namespace {
constexpr double kPi = 3.14159265358979323846;
constexpr double kTwoPi = 2.0 * kPi;

bool isValidFftSize(std::size_t n) noexcept {
    switch (n) {
        case 256:
        case 512:
        case 1024:
        case 2048:
        case 4096:
        case 8192:
            return true;
        default:
            return false;
    }
}

int computeLog2(std::size_t n) noexcept {
    int k = 0;
    while ((std::size_t{1} << k) < n) {
        ++k;
    }
    return k;
}

float biquadMagSq(const Biquad& b, double omega) noexcept {
    const double cos1 = std::cos(omega);
    const double sin1 = std::sin(omega);
    const double cos2 = std::cos(2.0 * omega);
    const double sin2 = std::sin(2.0 * omega);

    const double numR = b.b0 + b.b1 * cos1 + b.b2 * cos2;
    const double numI = -(b.b1 * sin1 + b.b2 * sin2);
    const double denR = 1.0 + b.a1 * cos1 + b.a2 * cos2;
    const double denI = -(b.a1 * sin1 + b.a2 * sin2);

    const double num = numR * numR + numI * numI;
    const double den = std::max(denR * denR + denI * denI, 1e-24);
    return static_cast<float>(num / den);
}

}  // namespace

// ---------- Biquad ----------

Biquad Biquad::makeDcBlock(float sampleRate, float cutoffHz) noexcept {
    const float sr = std::max(sampleRate, 1.0f);
    const float fc = std::clamp(cutoffHz, 0.1f, sr * 0.45f);
    const float r = std::exp(-static_cast<float>(kTwoPi) * fc / sr);
    Biquad b;
    const float gain = 0.5f * (1.0f + r);
    b.b0 = gain;
    b.b1 = -gain;
    b.b2 = 0.0f;
    b.a1 = -r;
    b.a2 = 0.0f;
    return b;
}

Biquad Biquad::makeHighPass(float sampleRate, float cutoffHz, float q) noexcept {
    const double sr = std::max<double>(sampleRate, 1.0);
    const double fc = std::clamp<double>(cutoffHz, 0.1, sr * 0.48);
    const double w0 = kTwoPi * fc / sr;
    const double cosW = std::cos(w0);
    const double alpha = std::sin(w0) / (2.0 * std::max<double>(q, 0.1));
    const double invA0 = 1.0 / (1.0 + alpha);

    Biquad b;
    b.b0 = static_cast<float>(((1.0 + cosW) * 0.5) * invA0);
    b.b1 = static_cast<float>(-(1.0 + cosW) * invA0);
    b.b2 = b.b0;
    b.a1 = static_cast<float>((-2.0 * cosW) * invA0);
    b.a2 = static_cast<float>((1.0 - alpha) * invA0);
    return b;
}

Biquad Biquad::makeLowPass(float sampleRate, float cutoffHz, float q) noexcept {
    const double sr = std::max<double>(sampleRate, 1.0);
    const double fc = std::clamp<double>(cutoffHz, 0.1, sr * 0.48);
    const double w0 = kTwoPi * fc / sr;
    const double cosW = std::cos(w0);
    const double alpha = std::sin(w0) / (2.0 * std::max<double>(q, 0.1));
    const double invA0 = 1.0 / (1.0 + alpha);

    Biquad b;
    b.b0 = static_cast<float>(((1.0 - cosW) * 0.5) * invA0);
    b.b1 = static_cast<float>((1.0 - cosW) * invA0);
    b.b2 = b.b0;
    b.a1 = static_cast<float>((-2.0 * cosW) * invA0);
    b.a2 = static_cast<float>((1.0 - alpha) * invA0);
    return b;
}

Biquad Biquad::makeBandPass(float sampleRate, float centerHz, float q) noexcept {
    const double sr = std::max<double>(sampleRate, 1.0);
    const double fc = std::clamp<double>(centerHz, 0.1, sr * 0.48);
    const double w0 = kTwoPi * fc / sr;
    const double cosW = std::cos(w0);
    const double alpha = std::sin(w0) / (2.0 * std::max<double>(q, 0.1));
    const double invA0 = 1.0 / (1.0 + alpha);

    Biquad b;
    b.b0 = static_cast<float>(alpha * invA0);
    b.b1 = 0.0f;
    b.b2 = static_cast<float>(-alpha * invA0);
    b.a1 = static_cast<float>((-2.0 * cosW) * invA0);
    b.a2 = static_cast<float>((1.0 - alpha) * invA0);
    return b;
}

// ---------- AWeightingFilter ----------

void AWeightingFilter::configure(float sampleRate) noexcept {
    sample_rate_ = std::max(sampleRate, 8000.0f);
    // Analog IEC 61672 poles/zeros:
    // H(s) = K * s^4 / ((s+w1)^2 (s+w2) (s+w3) (s+w4)^2)
    // Implemented as 3 cascaded 2nd-order sections via bilinear transform:
    // Stage 0: high-pass at f1 = 20.598997 Hz (double pole)
    // Stage 1: high-pass at f2 = 107.65265 Hz & f3 = 737.86223 Hz (single poles)
    // Stage 2: low-pass at f4 = 12194.217 Hz (double pole)
    const double fs = static_cast<double>(sample_rate_);
    const double k = 2.0 * fs;

    auto makeDoublePoleHp = [k](double f) noexcept -> Biquad {
        const double w = kTwoPi * f;
        const double a0 = k * k + 2.0 * k * w + w * w;
        Biquad b;
        b.b0 = static_cast<float>((k * k) / a0);
        b.b1 = static_cast<float>((-2.0 * k * k) / a0);
        b.b2 = b.b0;
        b.a1 = static_cast<float>((2.0 * w * w - 2.0 * k * k) / a0);
        b.a2 = static_cast<float>((k * k - 2.0 * k * w + w * w) / a0);
        return b;
    };

    auto makeDoublePoleLp = [k](double f) noexcept -> Biquad {
        const double w = kTwoPi * f;
        const double a0 = k * k + 2.0 * k * w + w * w;
        Biquad b;
        b.b0 = static_cast<float>((k * k) / a0);
        b.b1 = static_cast<float>((2.0 * k * k) / a0);
        b.b2 = b.b0;
        b.a1 = static_cast<float>((2.0 * w * w - 2.0 * k * k) / a0);
        b.a2 = static_cast<float>((k * k - 2.0 * k * w + w * w) / a0);
        return b;
    };

    const double w2 = kTwoPi * 107.65265;
    const double w3 = kTwoPi * 737.86223;
    const double a0Mid = (k + w2) * (k + w3);
    Biquad mid;
    mid.b0 = static_cast<float>((k * k) / a0Mid);
    mid.b1 = static_cast<float>((-2.0 * k * k) / a0Mid);
    mid.b2 = mid.b0;
    mid.a1 = static_cast<float>((2.0 * (w2 * w3 - k * k)) / a0Mid);
    mid.a2 = static_cast<float>(((k - w2) * (k - w3)) / a0Mid);

    stages_[0] = makeDoublePoleHp(20.598997);
    stages_[1] = mid;
    stages_[2] = makeDoublePoleLp(12194.217);

    // Normalize exact 0 dB gain at 1 kHz.
    const double w1k = kTwoPi * 1000.0 / fs;
    const float g2 = biquadMagSq(stages_[0], w1k) *
                     biquadMagSq(stages_[1], w1k) *
                     biquadMagSq(stages_[2], w1k);
    const float norm = 1.0f / std::sqrt(std::max(g2, 1e-20f));
    stages_[2].b0 *= norm;
    stages_[2].b1 *= norm;
    stages_[2].b2 *= norm;
    reset();
}

void AWeightingFilter::reset() noexcept {
    stages_[0].reset();
    stages_[1].reset();
    stages_[2].reset();
}

float AWeightingFilter::process(float x) noexcept {
    float y = stages_[0].process(x);
    y = stages_[1].process(y);
    y = stages_[2].process(y);
    return y;
}

float AWeightingFilter::magnitudeResponseDb(float freqHz) const noexcept {
    const double f = std::clamp<double>(freqHz, 1.0, sample_rate_ * 0.499);
    const double omega = kTwoPi * f / static_cast<double>(sample_rate_);
    const float g2 = biquadMagSq(stages_[0], omega) *
                     biquadMagSq(stages_[1], omega) *
                     biquadMagSq(stages_[2], omega);
    return 10.0f * std::log10(std::max(g2, 1e-18f));
}

// ---------- FftEngine ----------

FftEngine::FftEngine() noexcept {
    configure(1024, WindowType::Hann);
}

bool FftEngine::configure(std::size_t fftSize, WindowType window) noexcept {
    if (!isValidFftSize(fftSize)) {
        return false;
    }
    size_ = fftSize;
    log2_size_ = computeLog2(fftSize);
    window_type_ = window;
    buildBitReverseLut();
    buildTwiddleLut();
    buildWindowLut();
    return true;
}

void FftEngine::buildBitReverseLut() noexcept {
    for (std::size_t i = 0; i < size_; ++i) {
        std::size_t x = i;
        std::size_t rev = 0;
        for (int b = 0; b < log2_size_; ++b) {
            rev = (rev << 1) | (x & 1u);
            x >>= 1;
        }
        bit_rev_[i] = static_cast<uint16_t>(rev);
    }
}

void FftEngine::buildTwiddleLut() noexcept {
    const std::size_t half = size_ / 2;
    for (std::size_t k = 0; k < half; ++k) {
        const double angle = -kTwoPi * static_cast<double>(k) / static_cast<double>(size_);
        cos_lut_[k] = static_cast<float>(std::cos(angle));
        sin_lut_[k] = static_cast<float>(std::sin(angle));
    }
}

void FftEngine::buildWindowLut() noexcept {
    const double denom = static_cast<double>(size_ - 1);
    double sum = 0.0;
    for (std::size_t n = 0; n < size_; ++n) {
        const double p = static_cast<double>(n) / denom;
        double w = 1.0;
        switch (window_type_) {
            case WindowType::Hann:
                w = 0.5 - 0.5 * std::cos(kTwoPi * p);
                break;
            case WindowType::BlackmanHarris:
                // 4-term Blackman-Harris (-92 dB sidelobes)
                w = 0.35875
                    - 0.48829 * std::cos(kTwoPi * p)
                    + 0.14128 * std::cos(2.0 * kTwoPi * p)
                    - 0.01168 * std::cos(3.0 * kTwoPi * p);
                break;
            case WindowType::FlatTop:
                // ISO 18431-1 / Heinzel 5-term Flat-Top (amplitude accuracy < 0.02 dB)
                w = 0.21557895
                    - 0.41663158 * std::cos(kTwoPi * p)
                    + 0.277263158 * std::cos(2.0 * kTwoPi * p)
                    - 0.083578947 * std::cos(3.0 * kTwoPi * p)
                    + 0.006947368 * std::cos(4.0 * kTwoPi * p);
                break;
        }
        window_lut_[n] = static_cast<float>(w);
        sum += w;
    }
    coherent_gain_ = static_cast<float>(std::max(sum / static_cast<double>(size_), 1e-6));
}

void FftEngine::executeInPlace(float* real, float* imag) const noexcept {
    // Bit-reversal permutation
    for (std::size_t i = 0; i < size_; ++i) {
        const std::size_t j = bit_rev_[i];
        if (i < j) {
            std::swap(real[i], real[j]);
            std::swap(imag[i], imag[j]);
        }
    }

    // Iterative Cooley-Tukey butterflies
    for (std::size_t stageLen = 2; stageLen <= size_; stageLen <<= 1) {
        const std::size_t halfLen = stageLen >> 1;
        const std::size_t twiddleStep = size_ / stageLen;
        for (std::size_t block = 0; block < size_; block += stageLen) {
            for (std::size_t k = 0; k < halfLen; ++k) {
                const std::size_t twIdx = k * twiddleStep;
                const float wr = cos_lut_[twIdx];
                const float wi = sin_lut_[twIdx];

                const std::size_t i0 = block + k;
                const std::size_t i1 = i0 + halfLen;

                const float r1 = real[i1];
                const float im1 = imag[i1];
                const float tr = wr * r1 - wi * im1;
                const float ti = wr * im1 + wi * r1;

                real[i1] = real[i0] - tr;
                imag[i1] = imag[i0] - ti;
                real[i0] += tr;
                imag[i0] += ti;
            }
        }
    }
}

float FftEngine::computeMagnitudeSpectrum(
    const float* inputSamples,
    float* outMagLinear,
    float* outMagDb,
    float floorDb
) noexcept {
    double sumSq = 0.0;
    for (std::size_t i = 0; i < size_; ++i) {
        const float s = inputSamples[i];
        sumSq += static_cast<double>(s) * static_cast<double>(s);
        real_buf_[i] = s * window_lut_[i];
        imag_buf_[i] = 0.0f;
    }

    executeInPlace(real_buf_, imag_buf_);

    const std::size_t bins = numBins();
    const float singleSidedScale = 2.0f / (static_cast<float>(size_) * coherent_gain_);
    const float dcNyqScale = 1.0f / (static_cast<float>(size_) * coherent_gain_);
    const float minLin = std::pow(10.0f, floorDb / 20.0f);

    for (std::size_t k = 0; k < bins; ++k) {
        const float re = real_buf_[k];
        const float im = imag_buf_[k];
        const float rawMag = std::sqrt(re * re + im * im);
        const float scale = (k == 0 || k == bins - 1) ? dcNyqScale : singleSidedScale;
        const float mag = rawMag * scale;
        if (outMagLinear != nullptr) {
            outMagLinear[k] = mag;
        }
        if (outMagDb != nullptr) {
            const float clamped = std::max(mag, minLin);
            outMagDb[k] = 20.0f * std::log10(clamped);
        }
    }

    return static_cast<float>(std::sqrt(sumSq / static_cast<double>(size_)));
}

bool FftEngine::findPeakParabolic(
    const float* magDb,
    float sampleRate,
    float minHz,
    float maxHz,
    float& outFreqHz,
    float& outPeakDb
) const noexcept {
    if (sampleRate <= 0.0f || magDb == nullptr) {
        return false;
    }
    const std::size_t bins = numBins();
    const float binWidth = sampleRate / static_cast<float>(size_);

    const std::size_t minBin = std::max<std::size_t>(
        1, static_cast<std::size_t>(std::ceil(minHz / binWidth))
    );
    const std::size_t maxBin = std::min<std::size_t>(
        bins - 2, static_cast<std::size_t>(std::floor(maxHz / binWidth))
    );

    if (minBin > maxBin || maxBin >= bins - 1) {
        outFreqHz = 0.0f;
        outPeakDb = -120.0f;
        return false;
    }

    std::size_t peakIdx = minBin;
    float bestVal = magDb[minBin];
    for (std::size_t k = minBin + 1; k <= maxBin; ++k) {
        if (magDb[k] > bestVal) {
            bestVal = magDb[k];
            peakIdx = k;
        }
    }

    // Parabolic (quadratic) interpolation on log-magnitude spectrum (dB).
    float delta = 0.0f;
    float interpPeakDb = bestVal;
    if (window_type_ == WindowType::FlatTop && peakIdx >= 2 && peakIdx + 2 < bins) {
        // Flat-Top has an intentionally wide, flat 3-bin crest for amplitude accuracy.
        // Fit a symmetric 5-point parabola (x in {-2,-1,0,1,2}) for robust sub-bin frequency.
        const float y0 = magDb[peakIdx - 2];
        const float y1 = magDb[peakIdx - 1];
        const float y2 = magDb[peakIdx];
        const float y3 = magDb[peakIdx + 1];
        const float y4 = magDb[peakIdx + 2];
        const float b = (-2.0f * y0 - y1 + y3 + 2.0f * y4) / 10.0f;
        const float a = (2.0f * y0 - y1 - 2.0f * y2 - y3 + 2.0f * y4) / 14.0f;
        if (std::fabs(a) > 1e-6f && a < 0.0f) {
            delta = std::clamp(-b / (2.0f * a), -0.75f, 0.75f);
        }
        interpPeakDb = bestVal;
    } else {
        const float alpha = magDb[peakIdx - 1];
        const float beta = magDb[peakIdx];
        const float gamma = magDb[peakIdx + 1];
        const float denom = (alpha - 2.0f * beta + gamma);
        if (std::fabs(denom) > 1e-9f) {
            delta = std::clamp(0.5f * (alpha - gamma) / denom, -0.5f, 0.5f);
            interpPeakDb = beta - 0.25f * (alpha - gamma) * delta;
        }
    }

    outFreqHz = (static_cast<float>(peakIdx) + delta) * binWidth;
    outPeakDb = interpPeakDb;
    return true;
}

float FftEngine::interpolatePeakDbNear(const float* magDb, float targetBin, int radius) const noexcept {
    const int bins = static_cast<int>(numBins());
    const int center = static_cast<int>(std::lround(targetBin));
    const int start = std::max(1, center - radius);
    const int end = std::min(bins - 2, center + radius);
    if (start > end) {
        return -120.0f;
    }
    int bestIdx = start;
    float best = magDb[start];
    for (int k = start + 1; k <= end; ++k) {
        if (magDb[k] > best) {
            best = magDb[k];
            bestIdx = k;
        }
    }
    const float alpha = magDb[bestIdx - 1];
    const float beta = magDb[bestIdx];
    const float gamma = magDb[bestIdx + 1];
    const float denom = (alpha - 2.0f * beta + gamma);
    if (std::fabs(denom) > 1e-9f) {
        const float delta = std::clamp(0.5f * (alpha - gamma) / denom, -0.5f, 0.5f);
        return beta - 0.25f * (alpha - gamma) * delta;
    }
    return beta;
}

HarmonicAnalysis FftEngine::analyzeHarmonics(
    const float* magDb,
    float sampleRate,
    float minHz,
    float maxHz,
    float minPeakDb
) const noexcept {
    HarmonicAnalysis result;
    float f0 = 0.0f;
    float f0Db = -120.0f;
    if (!findPeakParabolic(magDb, sampleRate, minHz, maxHz, f0, f0Db)) {
        return result;
    }
    if (f0Db < minPeakDb || f0 <= 0.0f) {
        return result;
    }

    result.fundamentalHz = f0;
    result.fundamentalDb = f0Db;

    const float binWidth = sampleRate / static_cast<float>(size_);
    const float nyquist = sampleRate * 0.495f;

    const auto measure = [&](int multiple, float& outHz, float& outRelDb) {
        const float targetHz = f0 * static_cast<float>(multiple);
        outHz = targetHz;
        if (targetHz >= nyquist) {
            outRelDb = -120.0f;
            return;
        }
        const float peakDb = interpolatePeakDbNear(magDb, targetHz / binWidth, 3);
        outRelDb = peakDb - f0Db;
    };

    measure(2, result.harmonic2Hz, result.harmonic2RelDb);
    measure(3, result.harmonic3Hz, result.harmonic3RelDb);
    measure(4, result.harmonic4Hz, result.harmonic4RelDb);

    // Simple mechanical fault signature heuristic:
    // - Strong 3x or 4x harmonic (> -18 dBc): looseness / bearing / gear harmonics
    // - Strong 2x harmonic (> -12 dBc): shaft misalignment
    // - Dominant 1x peak (> -40 dB): rotational unbalance
    if (result.harmonic3RelDb > -18.0f || result.harmonic4RelDb > -18.0f) {
        result.diagnosticFlag = 3;
    } else if (result.harmonic2RelDb > -12.0f) {
        result.diagnosticFlag = 2;
    } else if (f0Db > -45.0f) {
        result.diagnosticFlag = 1;
    } else {
        result.diagnosticFlag = 0;
    }
    return result;
}

}  // namespace vibrascope
