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

Biquad makeDoublePoleHp(double k, double f) noexcept {
    const double w = kTwoPi * f;
    const double a0 = k * k + 2.0 * k * w + w * w;
    Biquad b;
    b.b0 = static_cast<float>((k * k) / a0);
    b.b1 = static_cast<float>((-2.0 * k * k) / a0);
    b.b2 = b.b0;
    b.a1 = static_cast<float>((2.0 * w * w - 2.0 * k * k) / a0);
    b.a2 = static_cast<float>((k * k - 2.0 * k * w + w * w) / a0);
    return b;
}

Biquad makeDoublePoleLp(double k, double f) noexcept {
    const double w = kTwoPi * f;
    const double a0 = k * k + 2.0 * k * w + w * w;
    Biquad b;
    b.b0 = static_cast<float>((k * k) / a0);
    b.b1 = static_cast<float>((2.0 * k * k) / a0);
    b.b2 = b.b0;
    b.a1 = static_cast<float>((2.0 * w * w - 2.0 * k * k) / a0);
    b.a2 = static_cast<float>((k * k - 2.0 * k * w + w * w) / a0);
    return b;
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
    const double fs = static_cast<double>(sample_rate_);
    const double k = 2.0 * fs;

    const double w2 = kTwoPi * 107.65265;
    const double w3 = kTwoPi * 737.86223;
    const double a0Mid = (k + w2) * (k + w3);
    Biquad mid;
    mid.b0 = static_cast<float>((k * k) / a0Mid);
    mid.b1 = static_cast<float>((-2.0 * k * k) / a0Mid);
    mid.b2 = mid.b0;
    mid.a1 = static_cast<float>((2.0 * (w2 * w3 - k * k)) / a0Mid);
    mid.a2 = static_cast<float>(((k - w2) * (k - w3)) / a0Mid);

    stages_[0] = makeDoublePoleHp(k, 20.598997);
    stages_[1] = mid;
    stages_[2] = makeDoublePoleLp(k, 12194.217);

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

// ---------- CWeightingFilter ----------

void CWeightingFilter::configure(float sampleRate) noexcept {
    sample_rate_ = std::max(sampleRate, 8000.0f);
    const double fs = static_cast<double>(sample_rate_);
    const double k = 2.0 * fs;

    // IEC 61672 C-weighting: Hc(s) = K * s^2 / ((s + w1)^2 * (s + w4)^2)
    stages_[0] = makeDoublePoleHp(k, 20.598997);
    stages_[1] = makeDoublePoleLp(k, 12194.217);

    const double w1k = kTwoPi * 1000.0 / fs;
    const float g2 = biquadMagSq(stages_[0], w1k) * biquadMagSq(stages_[1], w1k);
    const float norm = 1.0f / std::sqrt(std::max(g2, 1e-20f));
    stages_[1].b0 *= norm;
    stages_[1].b1 *= norm;
    stages_[1].b2 *= norm;
    reset();
}

void CWeightingFilter::reset() noexcept {
    stages_[0].reset();
    stages_[1].reset();
}

float CWeightingFilter::process(float x) noexcept {
    return stages_[1].process(stages_[0].process(x));
}

float CWeightingFilter::magnitudeResponseDb(float freqHz) const noexcept {
    const double f = std::clamp<double>(freqHz, 1.0, sample_rate_ * 0.499);
    const double omega = kTwoPi * f / static_cast<double>(sample_rate_);
    const float g2 = biquadMagSq(stages_[0], omega) * biquadMagSq(stages_[1], omega);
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
    double sumSq = 0.0;
    for (std::size_t n = 0; n < size_; ++n) {
        const double p = static_cast<double>(n) / denom;
        double w = 1.0;
        switch (window_type_) {
            case WindowType::Hann:
                w = 0.5 - 0.5 * std::cos(kTwoPi * p);
                break;
            case WindowType::BlackmanHarris:
                w = 0.35875
                    - 0.48829 * std::cos(kTwoPi * p)
                    + 0.14128 * std::cos(2.0 * kTwoPi * p)
                    - 0.01168 * std::cos(3.0 * kTwoPi * p);
                break;
            case WindowType::FlatTop:
                w = 0.21557895
                    - 0.41663158 * std::cos(kTwoPi * p)
                    + 0.277263158 * std::cos(2.0 * kTwoPi * p)
                    - 0.083578947 * std::cos(3.0 * kTwoPi * p)
                    + 0.006947368 * std::cos(4.0 * kTwoPi * p);
                break;
        }
        window_lut_[n] = static_cast<float>(w);
        sum += w;
        sumSq += w * w;
    }
    const double nD = static_cast<double>(size_);
    coherent_gain_ = static_cast<float>(std::max(sum / nD, 1e-6));
    // Exact Equivalent Noise Bandwidth (ENBW) in bins: N * sum(w^2) / sum(w)^2
    enbw_ = static_cast<float>(std::max((nD * sumSq) / std::max(sum * sum, 1e-12), 1.0));
}

void FftEngine::executeInPlace(float* real, float* imag) const noexcept {
    for (std::size_t i = 0; i < size_; ++i) {
        const std::size_t j = bit_rev_[i];
        if (i < j) {
            std::swap(real[i], real[j]);
            std::swap(imag[i], imag[j]);
        }
    }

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

    bool foundLocalMax = false;
    std::size_t peakIdx = minBin;
    float bestVal = -1e9f;
    for (std::size_t k = minBin; k <= maxBin; ++k) {
        const float v = magDb[k];
        if (v >= magDb[k - 1] && v >= magDb[k + 1] && v > bestVal) {
            bestVal = v;
            peakIdx = k;
            foundLocalMax = true;
        }
    }

    if (!foundLocalMax) {
        outFreqHz = 0.0f;
        outPeakDb = -120.0f;
        return false;
    }

    float delta = 0.0f;
    float interpPeakDb = bestVal;
    if (window_type_ == WindowType::FlatTop && peakIdx >= 2 && peakIdx + 2 < bins) {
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

float FftEngine::estimateNoiseFloorDb(
    const float* magDb,
    float sampleRate,
    float minHz,
    float maxHz
) const noexcept {
    if (magDb == nullptr || sampleRate <= 0.0f) {
        return -120.0f;
    }
    const std::size_t bins = numBins();
    const float binWidth = sampleRate / static_cast<float>(size_);
    const std::size_t minBin = std::max<std::size_t>(
        1, static_cast<std::size_t>(std::ceil(minHz / binWidth))
    );
    const std::size_t maxBin = std::min<std::size_t>(
        bins - 1, static_cast<std::size_t>(std::floor(maxHz / binWidth))
    );
    if (minBin >= maxBin) {
        return -120.0f;
    }

    constexpr std::size_t kMaxSamples = 128;
    float samples[kMaxSamples]{};
    const std::size_t span = maxBin - minBin + 1;
    const std::size_t stride = std::max<std::size_t>(1, span / kMaxSamples);
    std::size_t count = 0;
    for (std::size_t k = minBin; k <= maxBin && count < kMaxSamples; k += stride) {
        samples[count++] = magDb[k];
    }
    if (count == 0) {
        return -120.0f;
    }
    std::sort(samples, samples + count);
    return samples[count / 2];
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
    if (window_type_ == WindowType::FlatTop) {
        return best;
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
    float minPeakDb,
    float minSnrDb
) const noexcept {
    HarmonicAnalysis result;
    result.noiseFloorDb = estimateNoiseFloorDb(magDb, sampleRate, minHz, maxHz);

    float f0 = 0.0f;
    float f0Db = -120.0f;
    if (!findPeakParabolic(magDb, sampleRate, minHz, maxHz, f0, f0Db)) {
        return result;
    }
    result.snrDb = f0Db - result.noiseFloorDb;
    if (f0Db < minPeakDb || result.snrDb < minSnrDb || f0 <= 0.0f) {
        return result;
    }

    result.fundamentalHz = f0;
    result.fundamentalDb = f0Db;

    const float binWidth = sampleRate / static_cast<float>(size_);
    const float nyquist = sampleRate * 0.495f;

    double harmPowerSum = 0.0;
    const auto measure = [&](int multiple, float& outHz, float& outRelDb) {
        const float targetHz = f0 * static_cast<float>(multiple);
        outHz = targetHz;
        if (targetHz >= nyquist) {
            outRelDb = -120.0f;
            return;
        }
        const float peakDb = interpolatePeakDbNear(magDb, targetHz / binWidth, 3);
        const float relDb = peakDb - f0Db;
        outRelDb = relDb;
        // Only accumulate real harmonics rising meaningfully above noise floor.
        if ((peakDb - result.noiseFloorDb) >= 6.0f) {
            harmPowerSum += std::pow(10.0, static_cast<double>(relDb) / 10.0);
        }
    };

    measure(2, result.harmonic2Hz, result.harmonic2RelDb);
    measure(3, result.harmonic3Hz, result.harmonic3RelDb);
    measure(4, result.harmonic4Hz, result.harmonic4RelDb);

    // Include 5th harmonic in THD% without altering struct slots.
    const float h5Hz = f0 * 5.0f;
    if (h5Hz < nyquist) {
        const float h5Db = interpolatePeakDbNear(magDb, h5Hz / binWidth, 3);
        if ((h5Db - result.noiseFloorDb) >= 6.0f) {
            harmPowerSum += std::pow(10.0, static_cast<double>(h5Db - f0Db) / 10.0);
        }
    }

    result.thdPercent = static_cast<float>(std::sqrt(harmPowerSum) * 100.0);

    // Fault signature heuristic (only evaluated when fundamental SNR >= minSnrDb):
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

float FftEngine::computeBandRmsVelocityMmPerSec(
    const float* magLinearMps2,
    float sampleRate,
    float minHz,
    float maxHz
) const noexcept {
    if (magLinearMps2 == nullptr || sampleRate <= 0.0f) {
        return 0.0f;
    }
    const std::size_t bins = numBins();
    const float binWidth = sampleRate / static_cast<float>(size_);
    const std::size_t kStart = std::max<std::size_t>(
        1, static_cast<std::size_t>(std::ceil(std::max(minHz, 1.0f) / binWidth))
    );
    const std::size_t kEnd = std::min<std::size_t>(
        bins - 1, static_cast<std::size_t>(std::floor(maxHz / binWidth))
    );
    if (kStart > kEnd) {
        return 0.0f;
    }

    // Parseval frequency-domain integration:
    // For single-sided peak acceleration magnitude A_k (m/s^2),
    // V_k_peak (mm/s) = A_k * 1000 / (2 * pi * f_k).
    // RMS^2 = 0.5 * sum(V_k_peak^2) / ENBW.
    double powerSum = 0.0;
    for (std::size_t k = kStart; k <= kEnd; ++k) {
        const float freq = static_cast<float>(k) * binWidth;
        const double vPeakMmS = static_cast<double>(magLinearMps2[k]) * 1000.0 / (kTwoPi * freq);
        powerSum += vPeakMmS * vPeakMmS;
    }
    const double rmsSq = (0.5 * powerSum) / static_cast<double>(enbw_);
    return static_cast<float>(std::sqrt(std::max(rmsSq, 0.0)));
}

}  // namespace vibrascope
