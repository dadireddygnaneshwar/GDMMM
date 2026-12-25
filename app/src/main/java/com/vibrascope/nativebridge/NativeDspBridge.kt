package com.vibrascope.nativebridge

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Zero-copy JNI bridge to libvibrascope_dsp.so.
 * All telemetry, spectrum, and waveform buffers are direct native ByteBuffers
 * mapped once at startup so Compose draw passes perform zero array copies or heap allocations.
 */
object NativeDspBridge {
    const val AUDIO_MAX_BINS = 4097
    const val AUDIO_WAVE_SAMPLES = 1024
    const val AUDIO_OCTAVE_BANDS = 30
    const val AUDIO_TELEMETRY_SIZE = 24

    const val VIBRO_MAX_BINS = 1025
    const val VIBRO_WAVE_SAMPLES = 512
    const val VIBRO_TELEMETRY_SIZE = 24

    const val MAG_TRACE_SIZE = 256
    const val MAG_FFT_BINS = 129
    const val MAG_TELEMETRY_SIZE = 20

    const val IMPACT_OUT_SIZE = 1024
    const val IMPACT_TELEMETRY_SIZE = 18

    init {
        System.loadLibrary("vibrascope_dsp")
    }

    val audioMagDb: FloatBuffer by lazy { getAudioMagDbBuffer().asNativeFloatBuffer() }
    val audioPeakHoldDb: FloatBuffer by lazy { getAudioPeakHoldBuffer().asNativeFloatBuffer() }
    val audioWave: FloatBuffer by lazy { getAudioWaveBuffer().asNativeFloatBuffer() }
    val audioOctaveDb: FloatBuffer by lazy { getAudioOctaveBuffer().asNativeFloatBuffer() }
    val audioTelemetry: FloatBuffer by lazy { getAudioTelemetryBuffer().asNativeFloatBuffer() }

    val vibroMagDb: FloatBuffer by lazy { getVibroMagDbBuffer().asNativeFloatBuffer() }
    val vibroWave: FloatBuffer by lazy { getVibroWaveBuffer().asNativeFloatBuffer() }
    val vibroTelemetry: FloatBuffer by lazy { getVibroTelemetryBuffer().asNativeFloatBuffer() }

    val magTrace: FloatBuffer by lazy { getMagTraceBuffer().asNativeFloatBuffer() }
    val magFftDb: FloatBuffer by lazy { getMagFftBuffer().asNativeFloatBuffer() }
    val magTelemetry: FloatBuffer by lazy { getMagTelemetryBuffer().asNativeFloatBuffer() }

    val impactWave: FloatBuffer by lazy { getImpactWaveBuffer().asNativeFloatBuffer() }
    val impactTelemetry: FloatBuffer by lazy { getImpactTelemetryBuffer().asNativeFloatBuffer() }

    private fun ByteBuffer.asNativeFloatBuffer(): FloatBuffer =
        this.order(ByteOrder.nativeOrder()).asFloatBuffer()

    // Direct ByteBuffer accessors
    private external fun getAudioMagDbBuffer(): ByteBuffer
    private external fun getAudioPeakHoldBuffer(): ByteBuffer
    private external fun getAudioWaveBuffer(): ByteBuffer
    private external fun getAudioOctaveBuffer(): ByteBuffer
    private external fun getAudioTelemetryBuffer(): ByteBuffer

    private external fun getVibroMagDbBuffer(): ByteBuffer
    private external fun getVibroWaveBuffer(): ByteBuffer
    private external fun getVibroTelemetryBuffer(): ByteBuffer

    private external fun getMagTraceBuffer(): ByteBuffer
    private external fun getMagFftBuffer(): ByteBuffer
    private external fun getMagTelemetryBuffer(): ByteBuffer

    private external fun getImpactWaveBuffer(): ByteBuffer
    private external fun getImpactTelemetryBuffer(): ByteBuffer

    // Audio controls
    external fun startAudioInput(): Boolean
    external fun stopAudioInput()
    external fun startAudioOutput(): Boolean
    external fun stopAudioOutput()
    external fun stopAllAudio()
    external fun setAudioInputPreset(preset: Int)
    external fun configureAudioFft(fftSize: Int, windowType: Int)
    external fun setWeightingMode(mode: Int)
    external fun setAudioSmoothing(mode: Int)
    external fun setPeakHoldMode(mode: Int)
    external fun resetPeakHold()
    external fun resetLeq()
    external fun setSplOffsetDb(offsetDb: Float)
    external fun setGeneratorParams(
        mode: Int,
        freqHz: Float,
        sweepStartHz: Float,
        sweepEndHz: Float,
        sweepDurationSec: Float,
        gainLinear: Float
    )
    external fun computeAudioFrame()

    // Sensor DSP controls & ingestion
    external fun resetSensors()
    external fun onAccelSample(x: Float, y: Float, z: Float, timestampNs: Long)
    external fun onGyroSample(x: Float, y: Float, z: Float, timestampNs: Long)
    external fun onMagSample(x: Float, y: Float, z: Float, timestampNs: Long)
    external fun setVibroAxis(axis: Int)
    external fun setGravityRemoval(enabled: Boolean)
    external fun configureVibroFft(fftSize: Int, windowType: Int)
    external fun setVibroSmoothing(mode: Int)
    external fun setVibroMinFreqHz(minHz: Float)
    external fun setAccelMaxRangeMps2(maxRangeMps2: Float)
    external fun setMagTare()
    external fun clearMagTare()
    external fun resetMagPeakHold()
    external fun setImpactThresholdG(thresholdG: Float)
    external fun setImpactAutoRearm(autoRearm: Boolean)
    external fun armImpactTrigger()
    external fun disarmImpactTrigger()
    external fun forceImpactRearm()
    external fun computeVibroFrame()
    external fun updateMagTelemetry()
    external fun updateImpactTelemetry()
}
