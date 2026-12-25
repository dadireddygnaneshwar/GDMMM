#include "fft_engine.hpp"
#include "ring_buffer.hpp"
#include "sensor_dsp.hpp"

#include <cassert>
#include <cmath>
#include <cstdio>
#include <vector>

namespace {
constexpr double kTwoPi = 6.28318530717958647692;

bool approxEq(double a, double b, double tol) {
    return std::fabs(a - b) <= tol;
}

void testRingBuffer() {
    vibrascope::SpscRingBuffer<float, 16> rb;
    assert(rb.availableRead() == 0);
    assert(rb.availableWrite() == 16);

    float in[10];
    for (int i = 0; i < 10; ++i) in[i] = static_cast<float>(i + 1);
    assert(rb.pushBulk(in, 10) == 10);
    assert(rb.availableRead() == 10);

    float out[6];
    assert(rb.popBulk(out, 6) == 6);
    assert(out[0] == 1.0f && out[5] == 6.0f);

    float in2[12];
    for (int i = 0; i < 12; ++i) in2[i] = static_cast<float>(100 + i);
    assert(rb.pushBulk(in2, 12) == 12);
    assert(rb.availableRead() == 16);

    float latest[4]{};
    assert(rb.copyLatest(latest, 4) == 4);
    assert(latest[0] == 108.0f && latest[3] == 111.0f);
    assert(rb.availableRead() == 16);
    std::printf("[PASS] SpscRingBuffer wraparound & copyLatest\n");
}

void testFftParabolicEnbwHarmonicsAndThd() {
    const float sampleRate = 2000.0f;
    const std::size_t n = 1024;
    const float f0Target = 123.4f;
    const float f2Target = 246.8f;

    // 0.80 fundamental + 0.40 second harmonic => exact THD = 50.0%
    std::vector<float> sig(n);
    for (std::size_t i = 0; i < n; ++i) {
        const double t = static_cast<double>(i) / static_cast<double>(sampleRate);
        sig[i] = static_cast<float>(
            0.80 * std::sin(kTwoPi * f0Target * t) +
            0.40 * std::sin(kTwoPi * f2Target * t)
        );
    }

    vibrascope::FftEngine fft;
    std::vector<float> magLin(n / 2 + 1);
    std::vector<float> magDb(n / 2 + 1);

    const vibrascope::WindowType windows[] = {
        vibrascope::WindowType::Hann,
        vibrascope::WindowType::BlackmanHarris,
        vibrascope::WindowType::FlatTop
    };
    const float expectedEnbw[] = {1.500f, 2.004f, 3.770f};

    for (int wi = 0; wi < 3; ++wi) {
        assert(fft.configure(n, windows[wi]));
        assert(approxEq(fft.enbw(), expectedEnbw[wi], 0.02));

        const float rms = fft.computeMagnitudeSpectrum(sig.data(), magLin.data(), magDb.data(), -120.0f);
        assert(rms > 0.55f && rms < 0.70f);

        float peakHz = 0.0f;
        float peakDb = -120.0f;
        assert(fft.findPeakParabolic(magDb.data(), sampleRate, 20.0f, 500.0f, peakHz, peakDb));
        const float errHz = std::fabs(peakHz - f0Target);
        std::printf("  Window %d -> ENBW=%.3f, f0=%.4f Hz (err=%.4f Hz), peak=%.2f dB\n",
                    wi, fft.enbw(), peakHz, errHz, peakDb);
        assert(errHz <= 0.25f);

        const auto h = fft.analyzeHarmonics(magDb.data(), sampleRate, 20.0f, 500.0f, -60.0f, 10.0f);
        std::printf("    SNR=%.1f dB, H2=%.2f dBc, THD=%.2f%%, flag=%d\n",
                    h.snrDb, h.harmonic2RelDb, h.thdPercent, h.diagnosticFlag);
        assert(h.snrDb > 30.0f);
        assert(approxEq(h.harmonic2RelDb, -6.02, 0.8));
        assert(approxEq(h.thdPercent, 50.0, 5.0));
        assert(h.diagnosticFlag == 2);
    }

    // Verify ENBW-corrected RMS velocity integration:
    // Pure sine A = 1.0 m/s^2 peak at f = 50 Hz -> exact V_rms = 1000 / (sqrt(2) * 2*pi*50) = 2.25079 mm/s.
    const float fsV = 400.0f;
    const float fV = 50.0f;
    const double expectedVel = 1000.0 / (std::sqrt(2.0) * kTwoPi * fV);
    std::vector<float> vib(n);
    for (std::size_t i = 0; i < n; ++i) {
        vib[i] = static_cast<float>(std::sin(kTwoPi * fV * i / fsV));
    }
    for (int wi = 0; wi < 3; ++wi) {
        assert(fft.configure(n, windows[wi]));
        fft.computeMagnitudeSpectrum(vib.data(), magLin.data(), magDb.data(), -120.0f);
        const float vel = fft.computeBandRmsVelocityMmPerSec(magLin.data(), fsV, 10.0f, 180.0f);
        std::printf("  Window %d velocity: %.4f mm/s (expected %.4f mm/s)\n", wi, vel, expectedVel);
        assert(approxEq(vel, expectedVel, 0.10));
    }

    // Verify all supported FFT sizes configure cleanly
    const std::size_t sizes[] = {256, 512, 1024, 2048, 4096, 8192};
    for (auto sz : sizes) {
        assert(fft.configure(sz, vibrascope::WindowType::Hann));
        std::vector<float> buf(sz, 0.0f);
        for (std::size_t i = 0; i < sz; ++i) {
            buf[i] = static_cast<float>(std::sin(kTwoPi * 123.4 * i / 48000.0));
        }
        std::vector<float> db(sz / 2 + 1);
        fft.computeMagnitudeSpectrum(buf.data(), nullptr, db.data(), -120.0f);
    }

    std::printf("[PASS] FFT ENBW, parabolic peak, THD%%, SNR guard, Parseval mm/s velocity\n");
}

void testWeightingFiltersAndBiquad() {
    vibrascope::AWeightingFilter aw;
    aw.configure(48000.0f);
    const float a1k = aw.magnitudeResponseDb(1000.0f);
    const float a31 = aw.magnitudeResponseDb(31.5f);
    const float a4k = aw.magnitudeResponseDb(4000.0f);
    std::printf("  A-weight: 31.5Hz=%.2fdB, 1kHz=%.2fdB, 4kHz=%.2fdB\n", a31, a1k, a4k);
    assert(approxEq(a1k, 0.0, 0.1));
    assert(a31 < -36.0f && a31 > -43.0f);
    assert(a4k > 0.5f && a4k < 2.0f);

    vibrascope::CWeightingFilter cw;
    cw.configure(48000.0f);
    const float c1k = cw.magnitudeResponseDb(1000.0f);
    const float c31 = cw.magnitudeResponseDb(31.5f);
    const float c8k = cw.magnitudeResponseDb(8000.0f);
    std::printf("  C-weight: 31.5Hz=%.2fdB, 1kHz=%.2fdB, 8kHz=%.2fdB\n", c31, c1k, c8k);
    assert(approxEq(c1k, 0.0, 0.1));
    assert(approxEq(c31, -3.0, 0.6));   // IEC 61672: -3.0 dB at 31.5 Hz
    assert(approxEq(c8k, -3.0, 0.8));   // IEC 61672: -3.0 dB at 8 kHz

    vibrascope::Biquad dc = vibrascope::Biquad::makeDcBlock(1000.0f, 5.0f);
    float last = 0.0f;
    for (int i = 0; i < 2000; ++i) last = dc.process(9.81f);
    assert(std::fabs(last) < 0.05f);
    std::printf("[PASS] IEC 61672 A-weighting, C-weighting & DC blocker\n");
}

void testRateEstimatorOutlierRejection() {
    vibrascope::RateEstimator re;
    re.reset(100.0f);
    int64_t ts = 1000000000LL;
    for (int i = 0; i < 20; ++i) {
        // Inject massive scheduler hiccup on sample 10 (50 ms instead of 2.5 ms)
        ts += (i == 10) ? 50000000LL : 2500000LL;
        re.pushTimestamp(ts);
    }
    const float est = re.sampleRateHz();
    std::printf("  RateEstimator with outlier spike: %.2f Hz (expected 400.00 Hz)\n", est);
    assert(approxEq(est, 400.0, 1.0));
    std::printf("[PASS] Trimmed-mean RateEstimator outlier rejection\n");
}

void testSensorDspAndAdvancedMetrics() {
    vibrascope::SensorDsp dsp;
    dsp.setVibroAxis(vibrascope::VibroAxis::Z);
    dsp.setGravityRemoval(true);
    dsp.setVibroSmoothing(0);  // raw instantaneous for deterministic check
    dsp.configureVibroFft(512, vibrascope::WindowType::Hann);
    dsp.setAccelMaxRangeMps2(8.0f * 9.80665f);  // 8G phone sensor

    const float fs = 400.0f;
    const int64_t dtNs = 2500000LL;  // 400 Hz
    int64_t ts = 1000000000LL;

    // 50 Hz vibration (mains-induced!) with 1.5 m/s^2 peak => V_rms = 3.376 mm/s (ISO Zone B)
    for (int i = 0; i < 700; ++i) {
        const double t = static_cast<double>(i) / static_cast<double>(fs);
        const float z = 9.80665f + static_cast<float>(1.5 * std::sin(kTwoPi * 50.0 * t));
        dsp.onAccelSample(0.0f, 0.0f, z, ts);
        ts += dtNs;
    }

    dsp.computeVibroFrame();
    const float* vt = dsp.vibroTelemetryData();
    std::printf("  Vibro: Fs=%.2f Hz, f0=%.3f Hz, RPM=%.1f, Vel=%.3f mm/s (Zone %.0f), CF=%.2f, Kurt=%.2f, Mains=%.0f\n",
                vt[0], vt[1], vt[3], vt[16], vt[17], vt[18], vt[19], vt[23]);
    assert(approxEq(vt[0], 400.0, 1.0));
    assert(approxEq(vt[1], 50.0, 0.3));
    assert(approxEq(vt[3], 3000.0, 18.0));
    assert(approxEq(vt[16], 3.376, 0.25));
    assert(vt[17] == 1.0f);     // Zone B (1.8..4.5 mm/s)
    assert(approxEq(vt[18], 1.414, 0.2));  // Pure sine crest factor = sqrt(2)
    assert(approxEq(vt[19], -1.5, 0.35));  // Pure sine excess kurtosis = -1.5
    assert(vt[23] == 50.0f);    // India 50 Hz mains flag

    // Magnetometer 256-pt FFT + Peak Hold + Inclination
    const float magFs = 100.0f;
    const int64_t magDtNs = 10000000LL;
    for (int i = 0; i < 300; ++i) {
        const double t = static_cast<double>(i) / static_cast<double>(magFs);
        const float x = 30.0f + static_cast<float>(8.0 * std::sin(kTwoPi * 12.5 * t));
        dsp.onMagSample(x, 0.0f, 30.0f, ts);  // inclination ~45 deg
        ts += magDtNs;
    }
    dsp.updateMagTelemetry();
    const float* mt = dsp.magTelemetryData();
    std::printf("  Mag: Fs=%.1f Hz, peakHold=%.1f uT, incl=%.1f deg, acPeak=%.2f Hz\n",
                mt[0], mt[12], mt[13], mt[14]);
    assert(approxEq(mt[0], 100.0, 1.0));
    assert(mt[12] >= 40.0f);
    assert(approxEq(mt[13], 45.0, 12.0));
    assert(approxEq(mt[14], 12.5, 0.6));

    // Impact trigger: deliver 8.0G shock (hits 8G sensor maxRange -> SATURATED flag!)
    dsp.setImpactThresholdG(3.0f);
    dsp.setImpactAutoRearm(false);
    dsp.armImpactTrigger();
    for (int i = 0; i < 1000; ++i) {
        float az = 9.80665f;
        if (i >= 250 && i <= 260) {
            az = 9.80665f * 8.0f;
        }
        dsp.onAccelSample(0.0f, 0.0f, az, ts);
        ts += dtNs;
    }
    dsp.updateImpactTelemetry();
    const float* it = dsp.impactTelemetryData();
    std::printf("  Impact: peakG=%.2f, dur=%.1f ms, jerk=%.0f G/s, trigX=%.3f, imp=%.1f G*ms, dV=%.2f m/s, capHz=%.1f, sat=%.0f\n",
                it[4], it[5], it[6], it[11], it[12], it[13], it[14], it[15]);
    assert(approxEq(it[4], 8.0, 0.05));
    assert(approxEq(it[11], 0.25, 0.02));
    assert(it[12] > 150.0f && it[12] < 210.0f);  // ~7G excess * 25 ms = ~175 G*ms
    assert(it[13] > 1.4f && it[13] < 2.1f);      // ~1.72 m/s delta-V
    assert(approxEq(it[14], 400.0, 2.0));
    assert(it[15] == 1.0f);  // saturated at 8G max range!

    std::printf("[PASS] SensorDsp ISO 20816-3, CF/Kurtosis, Mag FFT, and Impact Physics\n");
}

void testHonestZeroStateAndRegressions() {
    // 1. Zero-sample startup state: NO fake 100 Hz or 1.0 G or phantom RPM/velocity.
    vibrascope::SensorDsp empty;
    empty.computeVibroFrame();
    empty.updateMagTelemetry();
    empty.updateImpactTelemetry();
    assert(empty.accelSampleRateHz() == 0.0f);
    assert(empty.magSampleRateHz() == 0.0f);
    assert(empty.vibroTelemetryData()[0] == 0.0f);
    assert(empty.vibroTelemetryData()[1] == 0.0f);
    assert(empty.vibroTelemetryData()[11] == 0.0f);
    assert(empty.vibroTelemetryData()[16] == 0.0f);
    assert(empty.magTelemetryData()[0] == 0.0f);
    assert(empty.magTelemetryData()[4] == 0.0f);
    assert(empty.impactTelemetryData()[2] == 0.0f);
    assert(empty.impactTelemetryData()[9] == 0.0f);

    // 2. Tare clears pre-tare Earth field AND 3-axis vector PSD detects 12.5 Hz (NOT 25 Hz doubled!).
    vibrascope::SensorDsp magDsp;
    int64_t ts = 1000000000LL;
    const int64_t magDtNs = 10000000LL;  // 100 Hz
    for (int i = 0; i < 40; ++i) {
        magDsp.onMagSample(30.0f, 40.0f, 0.0f, ts);  // 50 uT Earth field
        ts += magDtNs;
    }
    magDsp.setMagTare();
    magDsp.onMagSample(30.0f, 40.0f, 0.0f, ts);
    ts += magDtNs;
    magDsp.updateMagTelemetry();
    assert(approxEq(magDsp.magTelemetryData()[12], 0.0, 0.01));  // pre-tare 50 uT must NOT leak!

    for (int i = 0; i < 280; ++i) {
        const double t = static_cast<double>(i) / 100.0;
        const float ac = static_cast<float>(10.0 * std::sin(kTwoPi * 12.5 * t));
        magDsp.onMagSample(30.0f + ac, 40.0f - ac * 0.5f, 0.0f, ts);
        ts += magDtNs;
    }
    magDsp.updateMagTelemetry();
    const float* mt = magDsp.magTelemetryData();
    const float expectedScalarPeak = std::sqrt(40.0f * 40.0f + 35.0f * 35.0f) - 50.0f;  // 3.15 uT radial projection
    std::printf("  Tared 3-axis Mag: scalarPeakHold=%.2f uT (exp %.2f), acPeak=%.2f Hz (exp 12.50, NOT 25.0!)\n",
                mt[12], expectedScalarPeak, mt[14]);
    assert(approxEq(mt[12], expectedScalarPeak, 0.05));
    assert(approxEq(mt[14], 12.5, 0.4));

    // 3. Partial warmup Vibro RMS (128 samples < 512 FFT size): must NOT be diluted by zero padding!
    vibrascope::SensorDsp warmDsp;
    warmDsp.setVibroAxis(vibrascope::VibroAxis::Z);
    warmDsp.setGravityRemoval(true);
    warmDsp.setVibroSmoothing(0);
    warmDsp.configureVibroFft(512, vibrascope::WindowType::Hann);
    for (int i = 0; i < 128; ++i) {
        const double t = static_cast<double>(i) / 400.0;
        warmDsp.onAccelSample(0.0f, 0.0f, 9.80665f + static_cast<float>(std::sin(kTwoPi * 25.0 * t)), ts);
        ts += 2500000LL;
    }
    warmDsp.computeVibroFrame();
    const float warmRms = warmDsp.vibroTelemetryData()[11];
    std::printf("  Partial warmup RMS (128/512): %.3f m/s^2 (expected ~0.707, diluted would be ~0.354)\n", warmRms);
    assert(approxEq(warmRms, 0.7071, 0.08));

    // 4. Biased 3D Magnitude gravity removal (sensor reads 10.15 m/s^2 at rest instead of 9.80665)
    vibrascope::SensorDsp biasDsp;
    biasDsp.setVibroAxis(vibrascope::VibroAxis::Magnitude3D);
    biasDsp.setGravityRemoval(true);
    for (int i = 0; i < 400; ++i) {
        biasDsp.onAccelSample(0.0f, 0.0f, 10.15f, ts);
        ts += 2500000LL;
    }
    biasDsp.computeVibroFrame();
    std::printf("  Biased 3D DC residual: %.4f m/s^2 (expected ~0.000)\n", biasDsp.vibroTelemetryData()[11]);
    assert(biasDsp.vibroTelemetryData()[11] < 0.05f);

    std::printf("[PASS] Honest zero state, rectification-free Mag PSD, tare reset, warmup RMS, biased 3D DC\n");
}

void testV120RotationInvariantFluxLivePreviewAndMinFreq() {
    // 1. Rotation-invariant scalar delta: rotating a 50 uT Earth vector 90 deg after TARE
    //    must report ~0 uT anomaly and ~0 uT scalar RMS (NO fake 70 uT red anomaly!).
    vibrascope::SensorDsp magDsp;
    int64_t ts = 2000000000LL;
    const int64_t dtNs = 10000000LL;  // 100 Hz
    for (int i = 0; i < 10; ++i) {
        magDsp.onMagSample(30.0f, 40.0f, 0.0f, ts);  // |B| = 50.0 uT
        ts += dtNs;
    }
    magDsp.setMagTare();
    magDsp.onMagSample(30.0f, 40.0f, 0.0f, ts);
    ts += dtNs;

    // Rotate 90 deg around Z and X axes while keeping exact |B| = 50.0 uT
    for (int i = 0; i < 100; ++i) {
        const double angle = (static_cast<double>(i) / 100.0) * (kTwoPi * 0.5);
        const float bx = static_cast<float>(50.0 * std::cos(angle));
        const float by = static_cast<float>(50.0 * std::sin(angle));
        magDsp.onMagSample(bx, by, 0.0f, ts);
        ts += dtNs;
    }
    magDsp.updateMagTelemetry();
    const float* mt = magDsp.magTelemetryData();
    std::printf("  Mag 180-deg rotation: scalarDelta=%.4f uT, acScalarRms=%.4f uT, peakHold=%.4f uT, vecDelta=%.1f uT, events=%.0f\n",
                mt[5], mt[6], mt[12], mt[16], mt[18]);
    assert(std::fabs(mt[5]) < 0.05f);
    assert(mt[6] < 0.05f);
    assert(mt[12] < 0.05f);
    assert(approxEq(mt[17], 50.0, 0.05));
    assert(mt[16] > 60.0f);  // 3D vector delta still exposed separately for stationary scans
    assert(mt[18] >= 111.0f);
    assert(mt[19] >= 101.0f);

    // 2. Signed magnet polarity: +30 uT then -15 uT
    magDsp.onMagSample(-80.0f, 0.0f, 0.0f, ts);  // |B| = 80 uT => +30 uT
    ts += dtNs;
    magDsp.updateMagTelemetry();
    assert(approxEq(mt[5], 30.0, 0.05));
    assert(approxEq(mt[12], 30.0, 0.05));

    magDsp.onMagSample(-35.0f, 0.0f, 0.0f, ts);  // |B| = 35 uT => -15 uT
    ts += dtNs;
    magDsp.updateMagTelemetry();
    assert(approxEq(mt[5], -15.0, 0.05));
    assert(approxEq(mt[12], 30.0, 0.05));  // Peak hold tracks max |scalarDelta|

    // 3. Impact live preview while ARMED before trigger, then frozen after shock
    vibrascope::SensorDsp impDsp;
    impDsp.setImpactThresholdG(4.0f);
    impDsp.setImpactAutoRearm(false);
    impDsp.armImpactTrigger();
    const int64_t aDtNs = 2500000LL;  // 400 Hz
    for (int i = 0; i < 100; ++i) {
        impDsp.onAccelSample(0.0f, 0.0f, 9.80665f, ts);
        ts += aDtNs;
    }
    impDsp.updateImpactTelemetry();
    const float* it = impDsp.impactTelemetryData();
    assert(it[16] == 1.0f);  // Live preview active
    assert(it[17] >= 100.0f);
    assert(approxEq(impDsp.impactWaveData()[1023], 1.0, 0.05));

    // Deliver shock and finish post-trigger capture
    for (int i = 0; i < 900; ++i) {
        const float az = (i >= 10 && i <= 16) ? (9.80665f * 6.0f) : 9.80665f;
        impDsp.onAccelSample(0.0f, 0.0f, az, ts);
        ts += aDtNs;
    }
    impDsp.updateImpactTelemetry();
    assert(it[16] == 0.0f);  // Frozen shock curve, NOT live preview
    assert(approxEq(it[4], 6.0, 0.1));

    // 4. Vibro min-frequency floor ignores 3.0 Hz slow hand wobble at default 5.0 Hz floor
    vibrascope::SensorDsp vibDsp;
    vibDsp.setVibroAxis(vibrascope::VibroAxis::Z);
    vibDsp.setGravityRemoval(true);
    vibDsp.setVibroSmoothing(0);
    vibDsp.configureVibroFft(512, vibrascope::WindowType::Hann);
    vibDsp.setVibroMinFreqHz(5.0f);
    for (int i = 0; i < 600; ++i) {
        const double t = static_cast<double>(i) / 400.0;
        vibDsp.onAccelSample(0.0f, 0.0f, 9.80665f + static_cast<float>(1.2 * std::sin(kTwoPi * 3.0 * t)), ts);
        ts += aDtNs;
    }
    vibDsp.computeVibroFrame();
    assert(vibDsp.vibroTelemetryData()[1] == 0.0f);  // 3 Hz ignored under 5 Hz floor!

    vibDsp.setVibroMinFreqHz(2.0f);
    vibDsp.computeVibroFrame();
    std::printf("  Vibro 3 Hz wobble: floor 5Hz -> ignored, floor 2Hz -> f0=%.2f Hz\n",
                vibDsp.vibroTelemetryData()[1]);
    assert(approxEq(vibDsp.vibroTelemetryData()[1], 3.0, 0.5));

    std::printf("[PASS] v1.2.0 rotation-invariant Flux, signed polarity, live Impact preview, Vibro min-freq floor\n");
}

}  // namespace

int main() {
    testRingBuffer();
    testFftParabolicEnbwHarmonicsAndThd();
    testWeightingFiltersAndBiquad();
    testRateEstimatorOutlierRejection();
    testSensorDspAndAdvancedMetrics();
    testHonestZeroStateAndRegressions();
    testV120RotationInvariantFluxLivePreviewAndMinFreq();
    std::printf("ALL NATIVE C++ DSP v1.2.0 REGRESSION TESTS PASSED.\n");
    return 0;
}
