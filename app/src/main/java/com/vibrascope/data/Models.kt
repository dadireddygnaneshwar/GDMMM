package com.vibrascope.data

import java.util.Locale
import kotlin.math.ln
import kotlin.math.roundToInt

enum class InstrumentTab(val shortLabel: String, val title: String) {
    VIBRO("VIBRO", "Vibro & RPM Lab"),
    ACOUSTIC("RTA", "Acoustic RTA & Sweep"),
    FLUX("FLUX", "Flux & AC Scanner"),
    IMPACT("IMPACT", "Impact Trigger Scope")
}

enum class VibroAxis(val nativeId: Int, val label: String) {
    X(0, "X"),
    Y(1, "Y"),
    Z(2, "Z"),
    MAG_3D(3, "3D")
}

enum class WindowKind(val nativeId: Int, val label: String) {
    HANN(0, "Hann"),
    BLACKMAN_HARRIS(1, "Blackman-H"),
    FLAT_TOP(2, "Flat-Top")
}

enum class WeightingMode(val nativeId: Int, val label: String, val unit: String) {
    A(1, "A-WT", "dBA"),
    C(2, "C-WT", "dBC"),
    Z(0, "Z-WT", "dBZ");

    companion object {
        fun fromNative(id: Int): WeightingMode = entries.firstOrNull { it.nativeId == id } ?: A
    }
}

enum class SmoothingMode(val nativeId: Int, val label: String) {
    OFF(0, "RAW"),
    MED(1, "MED"),
    SLOW(2, "SLOW")
}

enum class PeakHoldMode(val nativeId: Int, val label: String) {
    OFF(0, "Off"),
    DECAY(1, "Decay"),
    INFINITE(2, "Hold")
}

enum class GeneratorMode(val nativeId: Int, val label: String) {
    OFF(0, "Off"),
    SINE(1, "Sine"),
    LOG_SWEEP(2, "Sweep"),
    PINK_NOISE(3, "Pink")
}

enum class TriggerStatus(val nativeId: Int, val label: String) {
    DISARMED(0, "IDLE"),
    ARMED(1, "ARMED"),
    CAPTURING(2, "CAPTURING"),
    FROZEN(3, "TRIGGERED");

    companion object {
        fun fromNative(value: Int): TriggerStatus = entries.firstOrNull { it.nativeId == value } ?: DISARMED
    }
}

enum class ExportFormat(val extension: String, val mimeType: String) {
    CSV("csv", "text/csv"),
    JSON("json", "application/json")
}

data class SensorHardwareInfo(
    val sensorType: String,
    val name: String,
    val vendor: String,
    val maxRange: Float,
    val resolution: Float,
    val unit: String,
    val liveHz: Float = 0f,
    val isUncalibrated: Boolean = false
)

data class ImpactRecord(
    val index: Int,
    val timestampMs: Long,
    val peakG: Float,
    val durationMs: Float,
    val peakJerkGPerSec: Float,
    val thresholdG: Float,
    val windowMs: Float,
    val impulseGms: Float = 0f,
    val deltaVMps: Float = 0f,
    val saturated: Boolean = false
)

/**
 * Bounded rolling history storing up to maxItems most recent captured impacts.
 */
class ImpactHistoryTracker(private val maxItems: Int = 10) {
    private val items = ArrayDeque<ImpactRecord>(maxItems)
    private var lastSeq = 0
    private var counter = 0

    fun recordIfNew(
        seq: Int,
        timestampMs: Long,
        peakG: Float,
        durationMs: Float,
        peakJerkGPerSec: Float,
        thresholdG: Float,
        windowMs: Float,
        impulseGms: Float = 0f,
        deltaVMps: Float = 0f,
        saturated: Boolean = false
    ): Boolean {
        if (seq <= lastSeq || peakG <= 0f) return false
        lastSeq = seq
        counter++
        if (items.size >= maxItems) {
            items.removeLast()
        }
        items.addFirst(
            ImpactRecord(
                index = counter,
                timestampMs = timestampMs,
                peakG = peakG,
                durationMs = durationMs,
                peakJerkGPerSec = peakJerkGPerSec,
                thresholdG = thresholdG,
                windowMs = windowMs,
                impulseGms = impulseGms,
                deltaVMps = deltaVMps,
                saturated = saturated
            )
        )
        return true
    }

    fun snapshot(): List<ImpactRecord> = items.toList()

    fun clear() {
        items.clear()
        lastSeq = 0
        counter = 0
    }
}

/**
 * Equal-temperament pitch converter (A4 = 440 Hz) for acoustic peak diagnostics.
 */
object MusicalNoteHelper {
    private val NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    fun formatPitch(freqHz: Float): String {
        if (!freqHz.isFinite() || freqHz < 20f || freqHz > 16000f) return "---"
        val midiExact = 69.0 + 12.0 * (ln(freqHz.toDouble() / 440.0) / ln(2.0))
        val midi = midiExact.roundToInt()
        val cents = ((midiExact - midi) * 100.0).roundToInt()
        val noteIdx = ((midi % 12) + 12) % 12
        val octave = (midi / 12) - 1
        return String.format(Locale.US, "%s%d %+dc", NOTE_NAMES[noteIdx], octave, cents)
    }
}

/**
 * 30 standard ISO 1/3-octave center frequencies (Hz).
 */
object IsoOctaveBands {
    val CENTERS_HZ = floatArrayOf(
        25f, 31.5f, 40f, 50f, 63f, 80f,
        100f, 125f, 160f, 200f, 250f, 315f,
        400f, 500f, 630f, 800f, 1000f, 1250f,
        1600f, 2000f, 2500f, 3150f, 4000f, 5000f,
        6300f, 8000f, 10000f, 12500f, 16000f, 20000f
    )
}
