#include "audio_engine.hpp"
#include "sensor_dsp.hpp"

#include <jni.h>

#include <cstddef>
#include <cstdint>

namespace {
vibrascope::AudioEngine g_audio_engine;
vibrascope::SensorDsp g_sensor_dsp;

jobject wrapFloatBuffer(JNIEnv* env, float* data, std::size_t count) {
    return env->NewDirectByteBuffer(data, static_cast<jlong>(count * sizeof(float)));
}
}  // namespace

extern "C" {

// ---------- Zero-copy Direct ByteBuffer Accessors ----------

JNIEXPORT jobject JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_getAudioMagDbBuffer(JNIEnv* env, jobject) {
    return wrapFloatBuffer(env, g_audio_engine.magDbData(), vibrascope::AudioEngine::kMaxBins);
}

JNIEXPORT jobject JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_getAudioPeakHoldBuffer(JNIEnv* env, jobject) {
    return wrapFloatBuffer(env, g_audio_engine.peakHoldDbData(), vibrascope::AudioEngine::kMaxBins);
}

JNIEXPORT jobject JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_getAudioWaveBuffer(JNIEnv* env, jobject) {
    return wrapFloatBuffer(env, g_audio_engine.waveData(), vibrascope::AudioEngine::kWaveSamples);
}

JNIEXPORT jobject JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_getAudioOctaveBuffer(JNIEnv* env, jobject) {
    return wrapFloatBuffer(
        env, g_audio_engine.octaveDbData(), vibrascope::AudioEngine::kOneThirdOctaveBands
    );
}

JNIEXPORT jobject JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_getAudioTelemetryBuffer(JNIEnv* env, jobject) {
    return wrapFloatBuffer(env, g_audio_engine.telemetryData(), vibrascope::AudioEngine::kTelemetrySize);
}

JNIEXPORT jobject JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_getVibroMagDbBuffer(JNIEnv* env, jobject) {
    return wrapFloatBuffer(env, g_sensor_dsp.vibroMagDbData(), vibrascope::SensorDsp::kMaxVibroBins);
}

JNIEXPORT jobject JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_getVibroWaveBuffer(JNIEnv* env, jobject) {
    return wrapFloatBuffer(env, g_sensor_dsp.vibroWaveData(), vibrascope::SensorDsp::kVibroWaveSamples);
}

JNIEXPORT jobject JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_getVibroTelemetryBuffer(JNIEnv* env, jobject) {
    return wrapFloatBuffer(
        env, g_sensor_dsp.vibroTelemetryData(), vibrascope::SensorDsp::kVibroTelemetrySize
    );
}

JNIEXPORT jobject JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_getMagTraceBuffer(JNIEnv* env, jobject) {
    return wrapFloatBuffer(env, g_sensor_dsp.magTraceData(), vibrascope::SensorDsp::kMagTraceSize);
}

JNIEXPORT jobject JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_getMagFftBuffer(JNIEnv* env, jobject) {
    return wrapFloatBuffer(env, g_sensor_dsp.magMagDbData(), vibrascope::SensorDsp::kMagFftBins);
}

JNIEXPORT jobject JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_getMagTelemetryBuffer(JNIEnv* env, jobject) {
    return wrapFloatBuffer(
        env, g_sensor_dsp.magTelemetryData(), vibrascope::SensorDsp::kMagTelemetrySize
    );
}

JNIEXPORT jobject JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_getImpactWaveBuffer(JNIEnv* env, jobject) {
    return wrapFloatBuffer(env, g_sensor_dsp.impactWaveData(), vibrascope::SensorDsp::kImpactOutSize);
}

JNIEXPORT jobject JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_getImpactTelemetryBuffer(JNIEnv* env, jobject) {
    return wrapFloatBuffer(
        env, g_sensor_dsp.impactTelemetryData(), vibrascope::SensorDsp::kImpactTelemetrySize
    );
}

// ---------- Audio Engine Control ----------

JNIEXPORT jboolean JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_startAudioInput(JNIEnv*, jobject) {
    return g_audio_engine.startInput() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_stopAudioInput(JNIEnv*, jobject) {
    g_audio_engine.stopInput();
}

JNIEXPORT jboolean JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_startAudioOutput(JNIEnv*, jobject) {
    return g_audio_engine.startOutput() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_stopAudioOutput(JNIEnv*, jobject) {
    g_audio_engine.stopOutput();
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_stopAllAudio(JNIEnv*, jobject) {
    g_audio_engine.stopAll();
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_setAudioInputPreset(JNIEnv*, jobject, jint preset) {
    g_audio_engine.setInputPreset(preset);
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_configureAudioFft(
    JNIEnv*, jobject, jint fftSize, jint windowType
) {
    g_audio_engine.configureFft(
        static_cast<std::size_t>(fftSize),
        static_cast<vibrascope::WindowType>(windowType)
    );
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_setWeightingMode(JNIEnv*, jobject, jint mode) {
    g_audio_engine.setWeightingMode(static_cast<vibrascope::WeightingMode>(mode));
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_setAudioSmoothing(JNIEnv*, jobject, jint mode) {
    g_audio_engine.setSmoothing(mode);
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_setPeakHoldMode(JNIEnv*, jobject, jint mode) {
    g_audio_engine.setPeakHoldMode(mode);
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_resetPeakHold(JNIEnv*, jobject) {
    g_audio_engine.resetPeakHold();
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_resetLeq(JNIEnv*, jobject) {
    g_audio_engine.resetLeq();
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_setSplOffsetDb(JNIEnv*, jobject, jfloat offsetDb) {
    g_audio_engine.setSplOffsetDb(offsetDb);
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_setGeneratorParams(
    JNIEnv*, jobject, jint mode, jfloat freqHz, jfloat sweepStartHz,
    jfloat sweepEndHz, jfloat sweepDurationSec, jfloat gainLinear
) {
    g_audio_engine.setGeneratorMode(static_cast<vibrascope::GenMode>(mode));
    g_audio_engine.setGeneratorFrequency(freqHz);
    g_audio_engine.setGeneratorSweepRange(sweepStartHz, sweepEndHz, sweepDurationSec);
    g_audio_engine.setGeneratorGain(gainLinear);
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_computeAudioFrame(JNIEnv*, jobject) {
    g_audio_engine.computeAudioFrame();
}

// ---------- Sensor DSP Control & Ingestion ----------

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_resetSensors(JNIEnv*, jobject) {
    g_sensor_dsp.resetAll();
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_onAccelSample(
    JNIEnv*, jobject, jfloat x, jfloat y, jfloat z, jlong timestampNs
) {
    g_sensor_dsp.onAccelSample(x, y, z, static_cast<int64_t>(timestampNs));
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_onGyroSample(
    JNIEnv*, jobject, jfloat x, jfloat y, jfloat z, jlong timestampNs
) {
    g_sensor_dsp.onGyroSample(x, y, z, static_cast<int64_t>(timestampNs));
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_onMagSample(
    JNIEnv*, jobject, jfloat x, jfloat y, jfloat z, jlong timestampNs
) {
    g_sensor_dsp.onMagSample(x, y, z, static_cast<int64_t>(timestampNs));
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_setVibroAxis(JNIEnv*, jobject, jint axis) {
    g_sensor_dsp.setVibroAxis(static_cast<vibrascope::VibroAxis>(axis));
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_setGravityRemoval(JNIEnv*, jobject, jboolean enabled) {
    g_sensor_dsp.setGravityRemoval(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_configureVibroFft(
    JNIEnv*, jobject, jint fftSize, jint windowType
) {
    g_sensor_dsp.configureVibroFft(
        static_cast<std::size_t>(fftSize),
        static_cast<vibrascope::WindowType>(windowType)
    );
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_setVibroSmoothing(JNIEnv*, jobject, jint mode) {
    g_sensor_dsp.setVibroSmoothing(mode);
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_setVibroMinFreqHz(JNIEnv*, jobject, jfloat minHz) {
    g_sensor_dsp.setVibroMinFreqHz(minHz);
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_setAccelMaxRangeMps2(JNIEnv*, jobject, jfloat maxRangeMps2) {
    g_sensor_dsp.setAccelMaxRangeMps2(maxRangeMps2);
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_setMagTare(JNIEnv*, jobject) {
    g_sensor_dsp.setMagTare();
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_clearMagTare(JNIEnv*, jobject) {
    g_sensor_dsp.clearMagTare();
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_resetMagPeakHold(JNIEnv*, jobject) {
    g_sensor_dsp.resetMagPeakHold();
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_setImpactThresholdG(JNIEnv*, jobject, jfloat thresholdG) {
    g_sensor_dsp.setImpactThresholdG(thresholdG);
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_setImpactAutoRearm(JNIEnv*, jobject, jboolean autoRearm) {
    g_sensor_dsp.setImpactAutoRearm(autoRearm == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_armImpactTrigger(JNIEnv*, jobject) {
    g_sensor_dsp.armImpactTrigger();
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_disarmImpactTrigger(JNIEnv*, jobject) {
    g_sensor_dsp.disarmImpactTrigger();
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_forceImpactRearm(JNIEnv*, jobject) {
    g_sensor_dsp.forceImpactRearm();
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_computeVibroFrame(JNIEnv*, jobject) {
    g_sensor_dsp.computeVibroFrame();
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_updateMagTelemetry(JNIEnv*, jobject) {
    g_sensor_dsp.updateMagTelemetry();
}

JNIEXPORT void JNICALL
Java_com_vibrascope_nativebridge_NativeDspBridge_updateImpactTelemetry(JNIEnv*, jobject) {
    g_sensor_dsp.updateImpactTelemetry();
}

}  // extern "C"
