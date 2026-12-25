package com.vibrascope.data

import com.vibrascope.nativebridge.NativeDspBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.FloatBuffer

data class AudioConfig(
    val fftSize: Int = 2048,
    val windowKind: WindowKind = WindowKind.HANN,
    val weightingMode: WeightingMode = WeightingMode.A,
    val smoothingMode: SmoothingMode = SmoothingMode.MED,
    val peakHoldMode: PeakHoldMode = PeakHoldMode.DECAY,
    val showOctaveBars: Boolean = false,
    val showWaterfall: Boolean = false,
    val showScope: Boolean = false,
    val splOffsetDb: Float = CalibrationStore.DEFAULT_SPL_OFFSET_DB,
    val isSplCalibrated: Boolean = false,
    val genMode: GeneratorMode = GeneratorMode.OFF,
    val genFreqHz: Float = 1000f,
    val genSweepStartHz: Float = 20f,
    val genSweepEndHz: Float = 20000f,
    val genSweepDurationSec: Float = 4f,
    val genGain: Float = 0.25f,
    val isMicRunning: Boolean = false,
    val isGenOutputRunning: Boolean = false,
    val hasMicPermission: Boolean = false,
    val rawMicPreset: Boolean = false
)

class AudioRepository(private val calibrationStore: CalibrationStore) {
    private val _config = MutableStateFlow(
        AudioConfig(
            weightingMode = calibrationStore.weightingMode,
            splOffsetDb = calibrationStore.splOffsetDb,
            isSplCalibrated = calibrationStore.isSplCalibrated
        )
    )
    val config: StateFlow<AudioConfig> = _config.asStateFlow()

    val magDbBuffer: FloatBuffer get() = NativeDspBridge.audioMagDb
    val peakHoldBuffer: FloatBuffer get() = NativeDspBridge.audioPeakHoldDb
    val waveBuffer: FloatBuffer get() = NativeDspBridge.audioWave
    val octaveBuffer: FloatBuffer get() = NativeDspBridge.audioOctaveDb
    val telemetryBuffer: FloatBuffer get() = NativeDspBridge.audioTelemetry

    fun applyInitialConfig() {
        val c = _config.value
        NativeDspBridge.setAudioInputPreset(if (c.rawMicPreset) 1 else 0)
        NativeDspBridge.configureAudioFft(c.fftSize, c.windowKind.nativeId)
        NativeDspBridge.setWeightingMode(c.weightingMode.nativeId)
        NativeDspBridge.setAudioSmoothing(c.smoothingMode.nativeId)
        NativeDspBridge.setPeakHoldMode(c.peakHoldMode.nativeId)
        NativeDspBridge.setSplOffsetDb(c.splOffsetDb)
        pushGeneratorParams(c)
    }

    fun setMicPermission(granted: Boolean) {
        _config.value = _config.value.copy(hasMicPermission = granted)
    }

    fun setRawMicPreset(raw: Boolean) {
        if (_config.value.rawMicPreset == raw) return
        val wasRunning = _config.value.isMicRunning
        _config.value = _config.value.copy(rawMicPreset = raw)
        NativeDspBridge.setAudioInputPreset(if (raw) 1 else 0)
        if (wasRunning && _config.value.hasMicPermission) {
            NativeDspBridge.stopAudioInput()
            val ok = NativeDspBridge.startAudioInput()
            _config.value = _config.value.copy(isMicRunning = ok)
        }
    }

    fun startInputIfPermitted(): Boolean {
        if (!_config.value.hasMicPermission) return false
        applyInitialConfig()
        val ok = NativeDspBridge.startAudioInput()
        _config.value = _config.value.copy(isMicRunning = ok)
        return ok
    }

    fun stopInput() {
        NativeDspBridge.stopAudioInput()
        _config.value = _config.value.copy(isMicRunning = false)
    }

    fun stopAll() {
        NativeDspBridge.stopAllAudio()
        _config.value = _config.value.copy(
            isMicRunning = false,
            isGenOutputRunning = false,
            genMode = GeneratorMode.OFF
        )
    }

    fun setFftSize(fftSize: Int) {
        val c = _config.value.copy(fftSize = fftSize)
        _config.value = c
        NativeDspBridge.configureAudioFft(c.fftSize, c.windowKind.nativeId)
    }

    fun setWindow(window: WindowKind) {
        val c = _config.value.copy(windowKind = window)
        _config.value = c
        NativeDspBridge.configureAudioFft(c.fftSize, c.windowKind.nativeId)
    }

    fun setWeightingMode(mode: WeightingMode) {
        calibrationStore.weightingMode = mode
        _config.value = _config.value.copy(weightingMode = mode)
        NativeDspBridge.setWeightingMode(mode.nativeId)
    }

    fun setSmoothingMode(mode: SmoothingMode) {
        _config.value = _config.value.copy(smoothingMode = mode)
        NativeDspBridge.setAudioSmoothing(mode.nativeId)
    }

    fun setPeakHoldMode(mode: PeakHoldMode) {
        _config.value = _config.value.copy(peakHoldMode = mode)
        NativeDspBridge.setPeakHoldMode(mode.nativeId)
    }

    fun resetPeakHold() {
        NativeDspBridge.resetPeakHold()
    }

    fun resetLeq() {
        NativeDspBridge.resetLeq()
    }

    fun setShowOctaveBars(show: Boolean) {
        _config.value = _config.value.copy(showOctaveBars = show)
    }

    fun setShowWaterfall(show: Boolean) {
        _config.value = _config.value.copy(showWaterfall = show)
    }

    fun setShowScope(show: Boolean) {
        _config.value = _config.value.copy(showScope = show)
    }

    fun setSplOffsetDb(offsetDb: Float) {
        val clamped = offsetDb.coerceIn(40f, 150f)
        calibrationStore.splOffsetDb = clamped
        _config.value = _config.value.copy(splOffsetDb = clamped, isSplCalibrated = true)
        NativeDspBridge.setSplOffsetDb(clamped)
    }

    fun setGeneratorMode(mode: GeneratorMode) {
        val next = _config.value.copy(genMode = mode)
        _config.value = next
        pushGeneratorParams(next)
        if (mode == GeneratorMode.OFF) {
            NativeDspBridge.stopAudioOutput()
            _config.value = _config.value.copy(isGenOutputRunning = false)
        } else {
            val ok = NativeDspBridge.startAudioOutput()
            _config.value = _config.value.copy(isGenOutputRunning = ok)
        }
    }

    fun setGeneratorFreq(freqHz: Float) {
        val next = _config.value.copy(genFreqHz = freqHz.coerceIn(20f, 20000f))
        _config.value = next
        pushGeneratorParams(next)
    }

    fun setGeneratorSweepRange(startHz: Float, endHz: Float, durationSec: Float) {
        val s = startHz.coerceIn(20f, 19000f)
        val e = endHz.coerceIn(s + 10f, 20000f)
        val next = _config.value.copy(
            genSweepStartHz = s,
            genSweepEndHz = e,
            genSweepDurationSec = durationSec.coerceIn(0.5f, 30f)
        )
        _config.value = next
        pushGeneratorParams(next)
    }

    fun setGeneratorGain(gain: Float) {
        val next = _config.value.copy(genGain = gain.coerceIn(0f, 0.85f))
        _config.value = next
        pushGeneratorParams(next)
    }

    fun computeFrame() {
        NativeDspBridge.computeAudioFrame()
    }

    private fun pushGeneratorParams(c: AudioConfig) {
        NativeDspBridge.setGeneratorParams(
            mode = c.genMode.nativeId,
            freqHz = c.genFreqHz,
            sweepStartHz = c.genSweepStartHz,
            sweepEndHz = c.genSweepEndHz,
            sweepDurationSec = c.genSweepDurationSec,
            gainLinear = c.genGain
        )
    }
}
