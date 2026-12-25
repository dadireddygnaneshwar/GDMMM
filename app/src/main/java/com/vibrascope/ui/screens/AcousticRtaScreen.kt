package com.vibrascope.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibrascope.data.AudioConfig
import com.vibrascope.data.GeneratorMode
import com.vibrascope.data.MusicalNoteHelper
import com.vibrascope.data.PeakHoldMode
import com.vibrascope.data.SmoothingMode
import com.vibrascope.data.WeightingMode
import com.vibrascope.data.WindowKind
import com.vibrascope.ui.components.CompactChip
import com.vibrascope.ui.components.MetricCell
import com.vibrascope.ui.components.OscilloscopeCanvas
import com.vibrascope.ui.components.SpectrumCanvas
import com.vibrascope.ui.components.WaterfallCanvas
import com.vibrascope.ui.components.WaterfallSurfaceState
import com.vibrascope.ui.components.XAxisLabelsRow
import com.vibrascope.ui.components.YAxisColumn
import com.vibrascope.ui.theme.VsColors
import com.vibrascope.ui.theme.VsText
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

private val AUDIO_FFT_SIZES = intArrayOf(1024, 2048, 4096, 8192)
private val TONE_PRESETS_HZ = floatArrayOf(100f, 440f, 1000f, 10000f)
private val LOG_FREQ_LABELS = listOf("20 Hz", "112", "632", "3.6k", "20k Hz")

@Composable
fun AcousticRtaScreen(
    config: AudioConfig,
    magDb: FloatArray,
    peakHoldDb: FloatArray,
    octaveDb: FloatArray,
    waveSamples: FloatArray,
    telemetry: FloatArray,
    waterfallState: WaterfallSurfaceState,
    frameTick: Long,
    onRequestMicPermission: () -> Unit,
    onSelectWeighting: (WeightingMode) -> Unit,
    onSelectFftSize: (Int) -> Unit,
    onSelectWindow: (WindowKind) -> Unit,
    onSelectSmoothing: (SmoothingMode) -> Unit,
    onSelectPeakHold: (PeakHoldMode) -> Unit,
    onResetPeakHold: () -> Unit,
    onResetLeq: () -> Unit,
    onToggleOctaveBars: (Boolean) -> Unit,
    onToggleWaterfall: (Boolean) -> Unit,
    onToggleScope: (Boolean) -> Unit,
    onToggleRawMic: (Boolean) -> Unit,
    onSetSplOffset: (Float) -> Unit,
    onSetGenMode: (GeneratorMode) -> Unit,
    onSetGenFreq: (Float) -> Unit,
    onSetGenSweepRange: (Float, Float, Float) -> Unit,
    onSetGenGain: (Float) -> Unit
) {
    var crosshairX by remember { mutableStateOf<Float?>(null) }
    var genExpanded by remember { mutableStateOf(false) }
    var showCalDialog by remember { mutableStateOf(false) }

    val rawSr = telemetry[0]
    val micLive = telemetry[10] > 0.5f && rawSr >= 1000f
    val sr = rawSr.coerceAtLeast(8000f)
    val dbfs = telemetry[1]
    val splDb = telemetry[2]
    val peakFreqHz = telemetry[5]
    val binCount = telemetry[7].toInt().coerceIn(2, magDb.size)
    val fftSize = telemetry[8].toInt().coerceAtLeast(256)
    val dbaFast = telemetry[12]
    val dbcFast = telemetry[13]
    val dbzFast = telemetry[14]
    val slowSpl = telemetry[15]
    val leqSpl = telemetry[16]
    val crestDb = telemetry[17]
    val thdPct = telemetry[18]
    val pitchText = if (micLive) MusicalNoteHelper.formatPitch(peakFreqHz) else "---"

    val minHz = 20f
    val maxHz = 20000f
    val calLabel = if (config.isSplCalibrated) "CAL" else "EST"
    val crosshairLabel = crosshairX?.let { norm ->
        if (!micLive) "WAITING FOR LIVE MICROPHONE STREAM..."
        else {
            val freq = exp(ln(minHz) + norm * (ln(maxHz) - ln(minHz)))
            val binWidth = sr / fftSize
            val k = (freq / binWidth).toInt().coerceIn(0, binCount - 1)
            String.format(
                Locale.US,
                "CURSOR  %.1f Hz (%s)  %.1f dBFS  (%.1f %s)",
                freq,
                MusicalNoteHelper.formatPitch(freq),
                magDb[k],
                magDb[k] + config.splOffsetDb,
                config.weightingMode.unit
            )
        }
    }

    val splColor = when {
        !micLive -> VsColors.TextMuted
        splDb >= 95f -> VsColors.Red
        splDb >= 80f -> VsColors.Amber
        else -> VsColors.Green
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        if (!config.hasMicPermission) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(VsColors.AmberDim, RoundedCornerShape(6.dp))
                    .border(1.dp, VsColors.Amber, RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "Mic permission required for AAudio RTA",
                    color = VsColors.Amber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                CompactChip("GRANT", true, VsColors.Amber, onClick = onRequestMicPermission)
            }
            Spacer(modifier = Modifier.height(5.dp))
        }

        // SPL Meter: Fast, Slow, Leq + A/C/Z weighting
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(VsColors.PanelSlate, RoundedCornerShape(8.dp))
                .border(1.dp, VsColors.BorderHairline, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("SOUND PRESSURE (${config.weightingMode.unit} FAST · $calLabel)", style = VsText.Label)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = if (micLive) String.format(Locale.US, "%.1f", splDb) else "---",
                        style = VsText.ReadoutLarge.copy(color = splColor, fontSize = 30.sp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(config.weightingMode.unit, style = VsText.Chip.copy(color = VsColors.TextSecondary), modifier = Modifier.padding(bottom = 3.dp))
                }
                Text(
                    text = if (micLive) {
                        String.format(Locale.US, "SLOW %.1f · Leq %.1f · A %.0f  C %.0f  Z %.0f", slowSpl, leqSpl, dbaFast, dbcFast, dbzFast)
                    } else if (!config.hasMicPermission) {
                        "Grant microphone permission to start"
                    } else {
                        "Opening AAudio stream..."
                    },
                    style = VsText.Chip.copy(color = VsColors.TextMuted, fontSize = 9.5.sp)
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    WeightingMode.entries.forEach { wm ->
                        CompactChip(wm.unit.takeLast(1), config.weightingMode == wm, VsColors.Cyan) { onSelectWeighting(wm) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    CompactChip(if (config.isSplCalibrated) "CAL ✓" else "CAL", config.isSplCalibrated, VsColors.Amber) { showCalDialog = true }
                    CompactChip("RST Leq", false, VsColors.TextSecondary, onClick = onResetLeq)
                }
            }
        }

        Spacer(modifier = Modifier.height(5.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            MetricCell("PEAK", if (micLive && peakFreqHz > 0f) String.format(Locale.US, "%.1f", peakFreqHz) else "---", "Hz", VsColors.Cyan, Modifier.weight(1.05f))
            MetricCell("NOTE", pitchText, "", VsColors.Amber, Modifier.weight(1.0f))
            MetricCell("THD", if (micLive && peakFreqHz > 0f) String.format(Locale.US, "%.1f", thdPct) else "---", "%", VsColors.TextPrimary, Modifier.weight(0.75f))
            MetricCell("CREST", if (micLive) String.format(Locale.US, "%.1f", crestDb) else "---", "dB", VsColors.TextSecondary, Modifier.weight(0.85f))
        }

        Spacer(modifier = Modifier.height(5.dp))

        // Controls row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CompactChip("1/3 OCT", config.showOctaveBars, VsColors.Cyan) { onToggleOctaveBars(!config.showOctaveBars) }
            CompactChip(
                if (config.rawMicPreset) "RAW" else "MIC",
                config.rawMicPreset,
                VsColors.Green
            ) { onToggleRawMic(!config.rawMicPreset) }
            CompactChip("WTRFL", config.showWaterfall, VsColors.Green) { onToggleWaterfall(!config.showWaterfall) }
            CompactChip("SCOPE", config.showScope, VsColors.Amber) { onToggleScope(!config.showScope) }
            PeakHoldMode.entries.forEach { mode ->
                CompactChip(mode.label, config.peakHoldMode == mode, VsColors.Amber) { onSelectPeakHold(mode) }
            }
            CompactChip("CLR", false, VsColors.Red, onClick = onResetPeakHold)
            SmoothingMode.entries.forEach { sm ->
                CompactChip(sm.label, config.smoothingMode == sm, VsColors.TextSecondary) { onSelectSmoothing(sm) }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = crosshairLabel ?: if (micLive) {
                String.format(
                    Locale.US,
                    "LOG RTA (20 Hz – 20 kHz) · %.1f dBFS · %s · Drag cursor",
                    dbfs,
                    if (config.rawMicPreset) "UNPROC" else "NORMAL GAIN"
                )
            } else {
                "LOG RTA (20 Hz – 20 kHz) · Mic inactive"
            },
            style = VsText.Chip.copy(color = if (crosshairLabel != null) VsColors.Amber else VsColors.TextMuted, fontSize = 10.sp)
        )
        Spacer(modifier = Modifier.height(3.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(if (config.showWaterfall || config.showScope) 1.25f else 1.95f)
        ) {
            YAxisColumn(
                topLabel = "0 dB",
                midLabel = "-48",
                bottomLabel = "-96",
                modifier = Modifier.fillMaxHeight()
            )
            SpectrumCanvas(
                magDb = magDb,
                binCount = binCount,
                sampleRateHz = sr,
                fftSize = fftSize,
                minHz = minHz,
                maxHz = maxHz,
                minDb = -96f,
                maxDb = 0f,
                logScale = true,
                traceColor = VsColors.Cyan,
                frameTick = frameTick,
                peakHoldDb = if (config.peakHoldMode != PeakHoldMode.OFF) peakHoldDb else null,
                octaveDb = octaveDb,
                showOctaveBars = config.showOctaveBars,
                crosshairNormX = crosshairX,
                onCrosshairChange = { crosshairX = it },
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
        }
        XAxisLabelsRow(labels = LOG_FREQ_LABELS)

        if (config.showScope) {
            var peakSample = 0.01f
            for (i in waveSamples.indices) {
                val a = abs(waveSamples[i])
                if (a > peakSample) peakSample = a
            }
            val waveRange = when {
                peakSample <= 0.05f -> 0.05f
                peakSample <= 0.10f -> 0.10f
                peakSample <= 0.25f -> 0.25f
                peakSample <= 0.50f -> 0.50f
                else -> 1.00f
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = String.format(Locale.US, "TIME-DOMAIN WAVEFORM (±%.2f AUTO SCALE)", waveRange),
                style = VsText.Label.copy(fontSize = 9.sp)
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(modifier = Modifier.fillMaxWidth().weight(0.65f)) {
                YAxisColumn(
                    topLabel = String.format(Locale.US, "%+.2f", waveRange),
                    midLabel = "0.00",
                    bottomLabel = String.format(Locale.US, "-%.2f", waveRange),
                    modifier = Modifier.fillMaxHeight()
                )
                OscilloscopeCanvas(
                    samples = waveSamples,
                    sampleCount = waveSamples.size,
                    minValue = -waveRange,
                    maxValue = waveRange,
                    traceColor = VsColors.Green,
                    frameTick = frameTick,
                    baselineValue = 0f,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }
        } else if (config.showWaterfall) {
            Spacer(modifier = Modifier.height(4.dp))
            Text("ACOUSTIC WATERFALL (LOG 20 Hz – 20 kHz)", style = VsText.Label.copy(fontSize = 9.sp))
            Spacer(modifier = Modifier.height(2.dp))
            WaterfallCanvas(
                state = waterfallState,
                frameTick = frameTick,
                crosshairNormX = crosshairX,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.85f)
                    .padding(start = 34.dp)
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        // FFT Size & Window row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("N:", style = VsText.Label)
            AUDIO_FFT_SIZES.forEach { sz ->
                CompactChip(sz.toString(), config.fftSize == sz, VsColors.Cyan) { onSelectFftSize(sz) }
            }
            Spacer(modifier = Modifier.width(3.dp))
            WindowKind.entries.forEach { win ->
                CompactChip(win.label, config.windowKind == win, VsColors.Amber) { onSelectWindow(win) }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Collapsible Signal Generator bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(VsColors.PanelSlate, RoundedCornerShape(8.dp))
                .border(
                    1.dp,
                    if (config.genMode != GeneratorMode.OFF) VsColors.Amber else VsColors.BorderHairline,
                    RoundedCornerShape(8.dp)
                )
                .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (config.genMode == GeneratorMode.OFF) "SIGNAL GENERATOR (OFF)"
                    else "GEN: ${config.genMode.label.uppercase()} · LIMITER ON",
                    style = VsText.Label.copy(color = if (config.genMode == GeneratorMode.OFF) VsColors.TextSecondary else VsColors.Amber)
                )
                CompactChip(if (genExpanded) "HIDE" else "OPEN", genExpanded, VsColors.Amber) { genExpanded = !genExpanded }
            }

            AnimatedVisibility(visible = genExpanded) {
                Column(modifier = Modifier.padding(top = 5.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        GeneratorMode.entries.forEach { mode ->
                            CompactChip(
                                label = mode.label,
                                selected = config.genMode == mode,
                                accent = if (mode == GeneratorMode.OFF) VsColors.TextSecondary else VsColors.Amber
                            ) { onSetGenMode(mode) }
                        }
                    }

                    if (config.genMode == GeneratorMode.SINE) {
                        Spacer(modifier = Modifier.height(4.dp))
                        val logVal = ((ln(config.genFreqHz) - ln(20f)) / (ln(20000f) - ln(20f))).coerceIn(0f, 1f)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TONE_PRESETS_HZ.forEach { f ->
                                    val lbl = if (f >= 1000f) "${(f / 1000f).toInt()}k" else "${f.toInt()}"
                                    CompactChip(lbl, kotlin.math.abs(config.genFreqHz - f) < 2f, VsColors.Cyan) { onSetGenFreq(f) }
                                }
                            }
                            Text(String.format(Locale.US, "%.0f Hz", config.genFreqHz), style = VsText.Chip.copy(color = VsColors.Cyan))
                        }
                        Slider(
                            value = logVal,
                            onValueChange = { norm -> onSetGenFreq(exp(ln(20f) + norm * (ln(20000f) - ln(20f)))) },
                            colors = SliderDefaults.colors(thumbColor = VsColors.Cyan, activeTrackColor = VsColors.Cyan),
                            modifier = Modifier.height(26.dp)
                        )
                    } else if (config.genMode == GeneratorMode.LOG_SWEEP) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                String.format(Locale.US, "SWEEP %.0f – %.0f Hz · %.1fs", config.genSweepStartHz, config.genSweepEndHz, config.genSweepDurationSec),
                                style = VsText.Chip.copy(color = VsColors.Cyan, fontSize = 10.sp)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 3.dp)) {
                            CompactChip("20–20k", config.genSweepStartHz <= 25f && config.genSweepEndHz >= 19000f, VsColors.Cyan) {
                                onSetGenSweepRange(20f, 20000f, config.genSweepDurationSec)
                            }
                            CompactChip("20–500", config.genSweepEndHz <= 600f, VsColors.Cyan) {
                                onSetGenSweepRange(20f, 500f, config.genSweepDurationSec)
                            }
                            CompactChip("2s", kotlin.math.abs(config.genSweepDurationSec - 2f) < 0.3f, VsColors.Amber) {
                                onSetGenSweepRange(config.genSweepStartHz, config.genSweepEndHz, 2f)
                            }
                            CompactChip("4s", kotlin.math.abs(config.genSweepDurationSec - 4f) < 0.3f, VsColors.Amber) {
                                onSetGenSweepRange(config.genSweepStartHz, config.genSweepEndHz, 4f)
                            }
                            CompactChip("8s", kotlin.math.abs(config.genSweepDurationSec - 8f) < 0.3f, VsColors.Amber) {
                                onSetGenSweepRange(config.genSweepStartHz, config.genSweepEndHz, 8f)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(2.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("OUTPUT GAIN (SOFT LIMIT -1.4 dBFS)", style = VsText.Label)
                        Text(String.format(Locale.US, "%.0f%%", config.genGain / 0.85f * 100f), style = VsText.Chip.copy(color = VsColors.Amber))
                    }
                    Slider(
                        value = config.genGain,
                        valueRange = 0f..0.85f,
                        onValueChange = onSetGenGain,
                        colors = SliderDefaults.colors(thumbColor = VsColors.Amber, activeTrackColor = VsColors.Amber),
                        modifier = Modifier.height(26.dp)
                    )
                }
            }
        }
    }

    if (showCalDialog) {
        var tempOffset by remember(config.splOffsetDb) { mutableFloatStateOf(config.splOffsetDb) }
        AlertDialog(
            onDismissRequest = { showCalDialog = false },
            containerColor = VsColors.PanelSlate,
            title = { Text("Calibrate SPL Offset", color = VsColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(
                        "Match against a reference SPL meter using a steady tone (e.g. 94 dB @ 1 kHz). Saved offline.",
                        color = VsColors.TextSecondary,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        String.format(Locale.US, "Offset: %+.1f dB   (Now: %.1f %s)", tempOffset, dbfs + tempOffset, config.weightingMode.unit),
                        style = VsText.Chip.copy(color = VsColors.Cyan)
                    )
                    Slider(
                        value = tempOffset,
                        valueRange = 40f..150f,
                        onValueChange = { tempOffset = it },
                        colors = SliderDefaults.colors(thumbColor = VsColors.Cyan, activeTrackColor = VsColors.Cyan)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onSetSplOffset(tempOffset)
                    showCalDialog = false
                }) {
                    Text("SAVE", color = VsColors.Cyan, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCalDialog = false }) {
                    Text("CANCEL", color = VsColors.TextMuted)
                }
            }
        )
    }
}
