package com.vibrascope.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import com.vibrascope.data.PeakHoldMode
import com.vibrascope.ui.components.CompactChip
import com.vibrascope.ui.components.MetricCell
import com.vibrascope.ui.components.SpectrumCanvas
import com.vibrascope.ui.components.WaterfallCanvas
import com.vibrascope.ui.components.WaterfallSurfaceState
import com.vibrascope.ui.theme.VsColors
import com.vibrascope.ui.theme.VsText
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln

@Composable
fun AcousticRtaScreen(
    config: AudioConfig,
    magDb: FloatArray,
    peakHoldDb: FloatArray,
    octaveDb: FloatArray,
    telemetry: FloatArray,
    waterfallState: WaterfallSurfaceState,
    frameTick: Long,
    onRequestMicPermission: () -> Unit,
    onToggleAWeighting: (Boolean) -> Unit,
    onSelectPeakHold: (PeakHoldMode) -> Unit,
    onResetPeakHold: () -> Unit,
    onToggleOctaveBars: (Boolean) -> Unit,
    onToggleWaterfall: (Boolean) -> Unit,
    onSetSplOffset: (Float) -> Unit,
    onSetGenMode: (GeneratorMode) -> Unit,
    onSetGenFreq: (Float) -> Unit,
    onSetGenGain: (Float) -> Unit
) {
    var crosshairX by remember { mutableStateOf<Float?>(null) }
    var genExpanded by remember { mutableStateOf(false) }
    var showCalDialog by remember { mutableStateOf(false) }

    val sr = telemetry[0].coerceAtLeast(8000f)
    val dbfs = telemetry[1]
    val splDb = telemetry[2]
    val peakFreqHz = telemetry[5]
    val binCount = telemetry[7].toInt().coerceIn(2, magDb.size)
    val fftSize = telemetry[8].toInt().coerceAtLeast(256)

    val minHz = 20f
    val maxHz = 20000f
    val crosshairLabel = crosshairX?.let { norm ->
        val freq = exp(ln(minHz) + norm * (ln(maxHz) - ln(minHz)))
        val binWidth = sr / fftSize
        val k = (freq / binWidth).toInt().coerceIn(0, binCount - 1)
        String.format(Locale.US, "CURSOR  %.1f Hz  %.1f dBFS  (%.1f dB SPL)", freq, magDb[k], magDb[k] + config.splOffsetDb)
    }

    val splColor = when {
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
                    .padding(horizontal = 10.dp, vertical = 8.dp),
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
                CompactChip(label = "GRANT", selected = true, accent = VsColors.Amber, onClick = onRequestMicPermission)
            }
            Spacer(modifier = Modifier.height(6.dp))
        }

        // SPL Meter & Readouts
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(VsColors.PanelSlate, RoundedCornerShape(8.dp))
                .border(1.dp, VsColors.BorderHairline, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(if (config.aWeighting) "SOUND PRESSURE (dBA)" else "SOUND PRESSURE (dBZ)", style = VsText.Label)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = String.format(Locale.US, "%.1f", splDb),
                        style = VsText.ReadoutLarge.copy(color = splColor, fontSize = 32.sp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("dB SPL", style = VsText.Chip.copy(color = VsColors.TextSecondary), modifier = Modifier.padding(bottom = 4.dp))
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    CompactChip(
                        label = if (config.aWeighting) "A-WT" else "Z-WT",
                        selected = config.aWeighting,
                        accent = VsColors.Cyan,
                        onClick = { onToggleAWeighting(!config.aWeighting) }
                    )
                    CompactChip(
                        label = "CAL",
                        selected = false,
                        accent = VsColors.Amber,
                        onClick = { showCalDialog = true }
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = String.format(Locale.US, "%.1f dBFS · Off %+.0f", dbfs, config.splOffsetDb),
                    style = VsText.Chip.copy(color = VsColors.TextMuted, fontSize = 10.sp)
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MetricCell("PEAK FREQ", String.format(Locale.US, "%.1f", peakFreqHz), "Hz", VsColors.Cyan, Modifier.weight(1f))
            MetricCell("FFT", "$fftSize", "pts", VsColors.TextPrimary, Modifier.weight(0.8f))
            MetricCell("RATE", String.format(Locale.US, "%.1f", sr / 1000f), "kHz", VsColors.TextSecondary, Modifier.weight(0.9f))
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Controls row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CompactChip("1/3 OCT", config.showOctaveBars, VsColors.Cyan) { onToggleOctaveBars(!config.showOctaveBars) }
            CompactChip("WTRFL", config.showWaterfall, VsColors.Green) { onToggleWaterfall(!config.showWaterfall) }
            PeakHoldMode.entries.forEach { mode ->
                CompactChip(mode.label, config.peakHoldMode == mode, VsColors.Amber) { onSelectPeakHold(mode) }
            }
            CompactChip("CLR", false, VsColors.Red, onClick = onResetPeakHold)
        }

        Spacer(modifier = Modifier.height(5.dp))

        Text(
            text = crosshairLabel ?: "LOG RTA (20 Hz – 20 kHz)  ·  Drag for cursor",
            style = VsText.Chip.copy(color = if (crosshairLabel != null) VsColors.Amber else VsColors.TextMuted, fontSize = 10.sp)
        )
        Spacer(modifier = Modifier.height(3.dp))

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
            modifier = Modifier
                .fillMaxWidth()
                .weight(if (config.showWaterfall) 1.3f else 2.0f)
        )

        if (config.showWaterfall) {
            Spacer(modifier = Modifier.height(6.dp))
            Text("ACOUSTIC WATERFALL (LOG 20 Hz – 20 kHz)", style = VsText.Label.copy(fontSize = 9.sp))
            Spacer(modifier = Modifier.height(3.dp))
            WaterfallCanvas(
                state = waterfallState,
                frameTick = frameTick,
                crosshairNormX = crosshairX,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.9f)
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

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
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (config.genMode == GeneratorMode.OFF) "SIGNAL GENERATOR (OFF)"
                    else "GEN ACTIVE: ${config.genMode.label.uppercase()} · LIMITER ON",
                    style = VsText.Label.copy(color = if (config.genMode == GeneratorMode.OFF) VsColors.TextSecondary else VsColors.Amber)
                )
                CompactChip(
                    label = if (genExpanded) "HIDE" else "OPEN",
                    selected = genExpanded,
                    accent = VsColors.Amber,
                    onClick = { genExpanded = !genExpanded }
                )
            }

            AnimatedVisibility(visible = genExpanded) {
                Column(modifier = Modifier.padding(top = 6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GeneratorMode.entries.forEach { mode ->
                            CompactChip(
                                label = mode.label,
                                selected = config.genMode == mode,
                                accent = if (mode == GeneratorMode.OFF) VsColors.TextSecondary else VsColors.Amber,
                                onClick = { onSetGenMode(mode) }
                            )
                        }
                    }

                    if (config.genMode == GeneratorMode.SINE) {
                        Spacer(modifier = Modifier.height(4.dp))
                        val logVal = ((ln(config.genFreqHz) - ln(20f)) / (ln(20000f) - ln(20f))).coerceIn(0f, 1f)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("FREQUENCY", style = VsText.Label)
                            Text(String.format(Locale.US, "%.0f Hz", config.genFreqHz), style = VsText.Chip.copy(color = VsColors.Cyan))
                        }
                        Slider(
                            value = logVal,
                            onValueChange = { norm ->
                                val f = exp(ln(20f) + norm * (ln(20000f) - ln(20f)))
                                onSetGenFreq(f)
                            },
                            colors = SliderDefaults.colors(thumbColor = VsColors.Cyan, activeTrackColor = VsColors.Cyan),
                            modifier = Modifier.height(28.dp)
                        )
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
                        modifier = Modifier.height(28.dp)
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
                        String.format(Locale.US, "Offset: %+.1f dB   (Now: %.1f dB SPL)", tempOffset, dbfs + tempOffset),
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
