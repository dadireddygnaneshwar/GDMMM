package com.vibrascope.data

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.vibrascope.nativebridge.NativeDspBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.FloatBuffer

data class SensorConfig(
    val vibroAxis: VibroAxis = VibroAxis.Z,
    val gravityRemoval: Boolean = true,
    val vibroFftSize: Int = 512,
    val vibroWindow: WindowKind = WindowKind.HANN,
    val vibroSmoothing: SmoothingMode = SmoothingMode.MED,
    val vibroMinFreqHz: Float = 5.0f,
    val vibroWaterfall: Boolean = true,
    val impactThresholdG: Float = CalibrationStore.DEFAULT_IMPACT_THRESHOLD_G,
    val impactAutoRearm: Boolean = false,
    val impactArmed: Boolean = true,
    val fluxGeigerHaptics: Boolean = false,
    val fluxShowSpectrum: Boolean = false,
    val sensorsActive: Boolean = false,
    val hasAccel: Boolean = true,
    val hasGyro: Boolean = true,
    val hasMag: Boolean = true,
    val accelMaxRangeG: Float = 16f
)

class SensorRepository(
    context: Context,
    private val calibrationStore: CalibrationStore
) : SensorEventListener {

    private val sensorManager = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val vibrator: Vibrator? = resolveVibrator(context.applicationContext)

    private val accelSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER_UNCALIBRATED)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val accelUncalibrated: Boolean =
        accelSensor?.type == Sensor.TYPE_ACCELEROMETER_UNCALIBRATED
    private val gyroSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val magSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    private val realMaxRangeG: Float =
        ((accelSensor?.maximumRange ?: (16f * 9.80665f)) / 9.80665f).coerceIn(2f, 32f)

    private val _config = MutableStateFlow(
        SensorConfig(
            gravityRemoval = calibrationStore.gravityRemovalEnabled,
            impactThresholdG = calibrationStore.impactThresholdG.coerceIn(1.5f, (realMaxRangeG - 0.1f).coerceAtLeast(1.5f)),
            hasAccel = accelSensor != null,
            hasGyro = gyroSensor != null,
            hasMag = magSensor != null,
            accelMaxRangeG = realMaxRangeG
        )
    )
    val config: StateFlow<SensorConfig> = _config.asStateFlow()

    val vibroMagDbBuffer: FloatBuffer get() = NativeDspBridge.vibroMagDb
    val vibroWaveBuffer: FloatBuffer get() = NativeDspBridge.vibroWave
    val vibroTelemetryBuffer: FloatBuffer get() = NativeDspBridge.vibroTelemetry

    val magTraceBuffer: FloatBuffer get() = NativeDspBridge.magTrace
    val magFftBuffer: FloatBuffer get() = NativeDspBridge.magFftDb
    val magTelemetryBuffer: FloatBuffer get() = NativeDspBridge.magTelemetry

    val impactWaveBuffer: FloatBuffer get() = NativeDspBridge.impactWave
    val impactTelemetryBuffer: FloatBuffer get() = NativeDspBridge.impactTelemetry

    val impactHistory = ImpactHistoryTracker(maxItems = 10)
    private val _impactRecords = MutableStateFlow<List<ImpactRecord>>(emptyList())
    val impactRecords: StateFlow<List<ImpactRecord>> = _impactRecords.asStateFlow()

    private var lastHapticMs: Long = 0L

    fun start() {
        if (_config.value.sensorsActive) return
        applyInitialConfig()
        accelSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST)
        }
        gyroSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST)
        }
        magSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST)
        }
        _config.value = _config.value.copy(sensorsActive = true)
    }

    fun stop() {
        if (!_config.value.sensorsActive) return
        sensorManager.unregisterListener(this)
        _config.value = _config.value.copy(sensorsActive = false)
    }

    fun applyInitialConfig() {
        val c = _config.value
        accelSensor?.let { NativeDspBridge.setAccelMaxRangeMps2(it.maximumRange) }
        NativeDspBridge.setVibroAxis(c.vibroAxis.nativeId)
        NativeDspBridge.setGravityRemoval(c.gravityRemoval)
        NativeDspBridge.configureVibroFft(c.vibroFftSize, c.vibroWindow.nativeId)
        NativeDspBridge.setVibroSmoothing(c.vibroSmoothing.nativeId)
        NativeDspBridge.setVibroMinFreqHz(c.vibroMinFreqHz)
        NativeDspBridge.setImpactThresholdG(c.impactThresholdG)
        NativeDspBridge.setImpactAutoRearm(c.impactAutoRearm)
        if (c.impactArmed) {
            NativeDspBridge.armImpactTrigger()
        } else {
            NativeDspBridge.disarmImpactTrigger()
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val v = event.values
        val ts = event.timestamp
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER_UNCALIBRATED,
            Sensor.TYPE_ACCELEROMETER -> NativeDspBridge.onAccelSample(v[0], v[1], v[2], ts)
            Sensor.TYPE_GYROSCOPE -> NativeDspBridge.onGyroSample(v[0], v[1], v[2], ts)
            Sensor.TYPE_MAGNETIC_FIELD -> NativeDspBridge.onMagSample(v[0], v[1], v[2], ts)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    fun setVibroAxis(axis: VibroAxis) {
        _config.value = _config.value.copy(vibroAxis = axis)
        NativeDspBridge.setVibroAxis(axis.nativeId)
    }

    fun setGravityRemoval(enabled: Boolean) {
        calibrationStore.gravityRemovalEnabled = enabled
        _config.value = _config.value.copy(gravityRemoval = enabled)
        NativeDspBridge.setGravityRemoval(enabled)
    }

    fun setVibroFftSize(fftSize: Int) {
        val c = _config.value.copy(vibroFftSize = fftSize)
        _config.value = c
        NativeDspBridge.configureVibroFft(c.vibroFftSize, c.vibroWindow.nativeId)
    }

    fun setVibroWindow(window: WindowKind) {
        val c = _config.value.copy(vibroWindow = window)
        _config.value = c
        NativeDspBridge.configureVibroFft(c.vibroFftSize, c.vibroWindow.nativeId)
    }

    fun setVibroSmoothing(mode: SmoothingMode) {
        _config.value = _config.value.copy(vibroSmoothing = mode)
        NativeDspBridge.setVibroSmoothing(mode.nativeId)
    }

    fun setVibroMinFreqHz(minHz: Float) {
        val clamped = minHz.coerceIn(1f, 30f)
        _config.value = _config.value.copy(vibroMinFreqHz = clamped)
        NativeDspBridge.setVibroMinFreqHz(clamped)
    }

    fun setVibroWaterfall(show: Boolean) {
        _config.value = _config.value.copy(vibroWaterfall = show)
    }

    fun tareMagnetometer() {
        NativeDspBridge.setMagTare()
    }

    fun clearMagnetometerTare() {
        NativeDspBridge.clearMagTare()
    }

    fun resetMagPeakHold() {
        NativeDspBridge.resetMagPeakHold()
    }

    fun setFluxShowSpectrum(show: Boolean) {
        _config.value = _config.value.copy(fluxShowSpectrum = show)
    }

    fun setFluxGeigerHaptics(enabled: Boolean) {
        _config.value = _config.value.copy(fluxGeigerHaptics = enabled)
    }

    fun setImpactThresholdG(thresholdG: Float) {
        val maxTrig = (realMaxRangeG - 0.1f).coerceIn(1.5f, 16f)
        val clamped = thresholdG.coerceIn(1.5f, maxTrig)
        calibrationStore.impactThresholdG = clamped
        _config.value = _config.value.copy(impactThresholdG = clamped)
        NativeDspBridge.setImpactThresholdG(clamped)
    }

    fun setImpactAutoRearm(autoRearm: Boolean) {
        _config.value = _config.value.copy(impactAutoRearm = autoRearm)
        NativeDspBridge.setImpactAutoRearm(autoRearm)
    }

    fun setImpactArmed(armed: Boolean) {
        _config.value = _config.value.copy(impactArmed = armed)
        if (armed) {
            NativeDspBridge.armImpactTrigger()
        } else {
            NativeDspBridge.disarmImpactTrigger()
        }
    }

    fun rearmImpact() {
        _config.value = _config.value.copy(impactArmed = true)
        NativeDspBridge.forceImpactRearm()
    }

    fun clearImpactHistory() {
        impactHistory.clear()
        _impactRecords.value = emptyList()
    }

    fun computeVibroFrame() {
        NativeDspBridge.computeVibroFrame()
    }

    fun updateMagFrame(nowMs: Long) {
        NativeDspBridge.updateMagTelemetry()
        if (_config.value.fluxGeigerHaptics) {
            val isTared = magTelemetryBuffer.get(7) > 0.5f
            if (isTared) {
                val absDeltaUt = kotlin.math.abs(magTelemetryBuffer.get(5))
                if (absDeltaUt > 5f) {
                    val norm = ((absDeltaUt - 5f) / 115f).coerceIn(0f, 1f)
                    val intervalMs = (900f - norm * 835f).toLong()
                    if (nowMs - lastHapticMs >= intervalMs) {
                        lastHapticMs = nowMs
                        triggerGeigerPulse((40 + (norm * 200f)).toInt())
                    }
                }
            }
        }
    }

    fun updateImpactFrame(nowMs: Long) {
        NativeDspBridge.updateImpactTelemetry()
        val t = impactTelemetryBuffer
        val seq = t.get(8).toInt()
        val peakG = t.get(4)
        val durationMs = t.get(5)
        val peakJerk = t.get(6)
        val threshG = t.get(3)
        val windowMs = t.get(7)
        val impulseGms = t.get(12)
        val deltaVMps = t.get(13)
        val saturated = t.get(15) > 0.5f
        if (impactHistory.recordIfNew(
                seq, nowMs, peakG, durationMs, peakJerk, threshG, windowMs,
                impulseGms, deltaVMps, saturated
            )
        ) {
            _impactRecords.value = impactHistory.snapshot()
        }
    }

    fun getHardwareInfoList(): List<SensorHardwareInfo> {
        val accelHz = maxOf(vibroTelemetryBuffer.get(0), impactTelemetryBuffer.get(0))
        val magHz = magTelemetryBuffer.get(0)
        val gyroHz = magTelemetryBuffer.get(8)
        return listOf(
            accelSensor?.let {
                SensorHardwareInfo(
                    sensorType = if (accelUncalibrated) "Accelerometer (Uncalibrated)" else "Accelerometer",
                    name = it.name,
                    vendor = it.vendor,
                    maxRange = it.maximumRange,
                    resolution = it.resolution,
                    unit = "m/s²",
                    liveHz = accelHz,
                    isUncalibrated = accelUncalibrated
                )
            } ?: SensorHardwareInfo(
                sensorType = "Accelerometer",
                name = "Not present on device",
                vendor = "-",
                maxRange = 0f,
                resolution = 0f,
                unit = "m/s²",
                liveHz = 0f
            ),
            gyroSensor?.let {
                SensorHardwareInfo(
                    sensorType = "Gyroscope",
                    name = it.name,
                    vendor = it.vendor,
                    maxRange = it.maximumRange,
                    resolution = it.resolution,
                    unit = "rad/s",
                    liveHz = gyroHz
                )
            } ?: SensorHardwareInfo(
                sensorType = "Gyroscope",
                name = "Not present on device",
                vendor = "-",
                maxRange = 0f,
                resolution = 0f,
                unit = "rad/s",
                liveHz = 0f
            ),
            magSensor?.let {
                SensorHardwareInfo(
                    sensorType = "Magnetometer",
                    name = it.name,
                    vendor = it.vendor,
                    maxRange = it.maximumRange,
                    resolution = it.resolution,
                    unit = "µT",
                    liveHz = magHz
                )
            } ?: SensorHardwareInfo(
                sensorType = "Magnetometer",
                name = "Not present on device",
                vendor = "-",
                maxRange = 0f,
                resolution = 0f,
                unit = "µT",
                liveHz = 0f
            )
        )
    }

    private fun triggerGeigerPulse(amplitude: Int) {
        val vib = vibrator ?: return
        if (!vib.hasVibrator()) return
        val amp = amplitude.coerceIn(1, 255)
        vib.vibrate(VibrationEffect.createOneShot(12L, amp))
    }

    private fun resolveVibrator(context: Context): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }
}
