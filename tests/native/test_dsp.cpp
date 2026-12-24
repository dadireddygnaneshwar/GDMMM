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

    // Force wraparound push
    float in2[12];
    for (int i = 0; i < 12; ++i) in2[i] = static_cast<float>(100 + i);
    assert(rb.pushBulk(in2, 12) == 12);
    assert(rb.availableRead() == 16);

    float latest[4]{};
    assert(rb.copyLatest(latest, 4) == 4);
    assert(latest[0] == 108.0f && latest[3] == 111.0f);

    // Should still have 16 items unread after copyLatest
    assert(rb.availableRead() == 16);
    std::printf("[PASS] SpscRingBuffer wraparound & copyLatest\n");
}

void testFftParabolicAndHarmonics() {
    const float sampleRate = 2000.0f;
    const std::size_t n = 1024;
    const float f0Target = 123.4f;
    const float f2Target = 246.8f;

    std::vector<float> sig(n);
    for (std::size_t i = 0; i < n; ++i) {
        const double t = static_cast<double>(i) / static_cast<double>(sampleRate);
        sig[i] = static_cast<float>(
            0.80 * std::sin(kTwoPi * f0Target * t) +
            0.40 * std::sin(kTwoPi * f2Target * t)  // -6.02 dBc 2nd harmonic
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

    for (auto w : windows) {
        assert(fft.configure(n, w));
        const float rms = fft.computeMagnitudeSpectrum(sig.data(), magLin.data(), magDb.data(), -120.0f);
        assert(rms > 0.55f && rms < 0.70f);

        float peakHz = 0.0f;
        float peakDb = -120.0f;
        assert(fft.findPeakParabolic(magDb.data(), sampleRate, 20.0f, 500.0f, peakHz, peakDb));
        const float errHz = std::fabs(peakHz - f0Target);
        std::printf("  Window %d -> detected f0=%.4f Hz (err=%.4f Hz), peak=%.2f dB\n",
                    static_cast<int>(w), peakHz, errHz, peakDb);
        assert(errHz <= 0.25f);

        const auto h = fft.analyzeHarmonics(magDb.data(), sampleRate, 20.0f, 500.0f, -60.0f);
        assert(std::fabs(h.fundamentalHz - f0Target) <= 0.25f);
        assert(std::fabs(h.harmonic2Hz - f2Target) <= 0.50f);
        assert(approxEq(h.harmonic2RelDb, -6.02, 0.8));
        assert(h.harmonic3RelDb < -30.0f);
        assert(h.diagnosticFlag == 2);  // Strong 2x harmonic -> misalignment flag
    }

    // Verify all supported FFT sizes configure and run cleanly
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

    std::printf("[PASS] FFT parabolic peak (<=0.25 Hz), harmonics (-6.02 dBc 2x), all sizes 256..8192\n");
}

void testAWeightingAndBiquad() {
    vibrascope::AWeightingFilter aw;
    aw.configure(48000.0f);
    const float g1k = aw.magnitudeResponseDb(1000.0f);
    const float g31 = aw.magnitudeResponseDb(31.5f);
    const float g4k = aw.magnitudeResponseDb(4000.0f);
    std::printf("  A-weight response: 31.5Hz=%.2fdB, 1kHz=%.2fdB, 4kHz=%.2fdB\n", g31, g1k, g4k);
    assert(approxEq(g1k, 0.0, 0.1));
    assert(g31 < -36.0f && g31 > -43.0f);
    assert(g4k > 0.5f && g4k < 2.0f);

    vibrascope::Biquad dc = vibrascope::Biquad::makeDcBlock(1000.0f, 5.0f);
    float last = 0.0f;
    for (int i = 0; i < 2000; ++i) last = dc.process(9.81f);
    assert(std::fabs(last) < 0.05f);
    std::printf("[PASS] A-weighting curve & DC blocker\n");
}

void testSensorDspAndImpactTrigger() {
    vibrascope::SensorDsp dsp;
    dsp.setVibroAxis(vibrascope::VibroAxis::Z);
    dsp.setGravityRemoval(true);
    dsp.configureVibroFft(512, vibrascope::WindowType::Hann);

    const float fs = 400.0f;
    const int64_t dtNs = 2500000LL;  // 400 Hz
    int64_t ts = 1000000000LL;

    // Feed 600 samples with 25 Hz vibration + 9.81 m/s^2 gravity on Z
    for (int i = 0; i < 600; ++i) {
        const double t = static_cast<double>(i) / static_cast<double>(fs);
        const float z = 9.80665f + static_cast<float>(1.5 * std::sin(kTwoPi * 25.0 * t));
        dsp.onAccelSample(0.0f, 0.0f, z, ts);
        ts += dtNs;
    }

    dsp.computeVibroFrame();
    const float* vt = dsp.vibroTelemetryData();
    std::printf("  Vibro empirical Fs=%.2f Hz, f0=%.3f Hz, RPM=%.1f\n", vt[0], vt[1], vt[3]);
    assert(approxEq(vt[0], 400.0, 2.0));
    assert(approxEq(vt[1], 25.0, 0.3));
    assert(approxEq(vt[3], 1500.0, 18.0));

    // Magnetometer tare & AC variance
    for (int i = 0; i < 40; ++i) {
        dsp.onMagSample(30.0f, 40.0f, 0.0f, ts);
        ts += 10000000LL;  // 100 Hz
    }
    dsp.setMagTare();
    dsp.onMagSample(30.0f, 40.0f, 0.0f, ts);
    ts += 10000000LL;
    dsp.onMagSample(33.0f, 44.0f, 0.0f, ts);  // delta = 5 uT
    dsp.updateMagTelemetry();
    const float* mt = dsp.magTelemetryData();
    assert(approxEq(mt[5], 5.0, 0.05));
    assert(mt[7] == 1.0f);  // tare active

    // Impact trigger: arm at 3.0G threshold, deliver 7.5G shock pulse
    dsp.setImpactThresholdG(3.0f);
    dsp.setImpactAutoRearm(false);
    dsp.armImpactTrigger();
    for (int i = 0; i < 1000; ++i) {
        float az = 9.80665f;
        if (i >= 250 && i <= 260) {
            az = 9.80665f * 7.5f;
        }
        dsp.onAccelSample(0.0f, 0.0f, az, ts);
        ts += dtNs;
    }
    dsp.updateImpactTelemetry();
    const float* it = dsp.impactTelemetryData();
    std::printf("  Impact state=%.0f, peakG=%.2f, dur=%.1f ms, peakJerk=%.1f G/s, seq=%.0f\n",
                it[1], it[4], it[5], it[6], it[8]);
    assert(it[1] == static_cast<float>(vibrascope::TriggerState::TriggeredFrozen));
    assert(approxEq(it[4], 7.5, 0.05));
    assert(it[5] >= 20.0f && it[5] <= 40.0f);
    assert(it[6] > 2000.0f);
    assert(it[8] >= 1.0f);

    std::printf("[PASS] SensorDsp empirical Hz, RPM, Mag Tare, and Impact Trigger\n");
}

}  // namespace

int main() {
    testRingBuffer();
    testFftParabolicAndHarmonics();
    testAWeightingAndBiquad();
    testSensorDspAndImpactTrigger();
    std::printf("ALL NATIVE C++ DSP TESTS PASSED.\n");
    return 0;
}
