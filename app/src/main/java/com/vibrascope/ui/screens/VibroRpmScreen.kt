package com.vibrascope.ui.screens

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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibrascope.data.SensorConfig
import com.vibrascope.data.VibroAxis
import com.vibrascope.data.WindowKind
import com.vibrascope.ui.components.CompactChip
import com.vibrascope.ui.components.MetricCell
import com.vibrascope.ui.components.SpectrumCanvas
import com.vibrascope.ui.components.WaterfallCanvas
import com.vibrascope.ui.components.WaterfallSurfaceState
import com.vibrascope.ui.theme.VsColors
import com.vibrascope.ui.theme.VsText
import java.util.Locale

private val VIBRO_FFT_SIZES = intArrayOf(256, 512, 1024, 2048)

@Composable
fun VibroRpmScreen(
    config: SensorConfig,
    magDb: FloatArray,
    telemetry: FloatArray,
    waterfallState: WaterfallSurfaceState,
    frameTick: Long,
    onSelectAxis: (VibroAxis) -> Unit,
    onToggleGravityRemoval: (Boolean) -> Unit,
    onSelectFftSize: (Int) -> Unit,
    onSelectWindow: (WindowKind) -> Unit,
    onToggleWaterfall: (Boolean) -> Unit
) {
    var crosshairX by remember { mutableStateOf<Float?>(null) }

    val fs = telemetry[0].coerceAtLeast(10f)
    val f0 = telemetry[1]
    val rpm = telemetry[3]
    val h2Rel = telemetry[5]
    val h3Rel = telemetry[7]
    val h4Rel = telemetry[9]
    val diagFlag = telemetry[10].toInt()
    val rmsMps2 = telemetry[11]
    val rmsG = telemetry[12]
    val binCount = telemetry[14].toInt().coerceIn(2, magDb.size)
    val fftSize = telemetry[15].toInt().coerceAtLeast(256)
    val maxHz = (fs * 0.5f).coerceAtLeast(20f)

    val (diagText, diagColor) = when (diagFlag) {
        3 -> "BEARING / 3x–4x" to VsColors.Red
        2 -> "MISALIGN (2x)" to VsColors.Amber
        1 -> "UNBALANCE (1x)" to VsColors.Cyan
        else -> "NOMINAL" to VsColors.Green
    }

    val crosshairLabel = crosshairX?.let { norm ->
        val freq = norm * maxHz
        val binWidth = fs / fftSize
        val k = (freq / binWidth).toInt().coerceIn(0, binCount - 1)
        String.format(Locale.US, "CURSOR  %.2f Hz  (%.0f RPM)  %.1f dB", freq, freq * 60f, magDb[k])
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        // Tachometer & RMS Readout Row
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
                Text("PRIMARY RPM TACHOMETER", style = VsText.Label)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = if (f0 > 0.5f) String.format(Locale.US, "%.0f", rpm) else "---",
                        style = VsText.ReadoutLarge.copy(color = VsColors.Cyan, fontSize = 32.sp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("RPM", style = VsText.Chip.copy(color = VsColors.TextSecondary), modifier = Modifier.padding(bottom = 4.dp))
                }
                Text(
                    text = String.format(Locale.US, "f₀ %.2f Hz   2× %+.1f dBc   3× %+.1f dBc", f0, h2Rel, h3Rel),
                    style = VsText.Chip.copy(color = VsColors.Amber, fontSize = 10.sp)
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = diagText,
                    style = VsText.Chip.copy(color = diagColor, fontWeight = FontWeight.Bold),
                    modifier = Modifier
                        .background(diagColor.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
                        .border(1.dp, diagColor.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = String.format(Locale.US, "4× %+.1f dBc", h4Rel),
                    style = VsText.Chip.copy(color = VsColors.TextMuted, fontSize = 10.sp)
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MetricCell("RMS ACCEL", String.format(Locale.US, "%.3f", rmsMps2), "m/s²", VsColors.TextPrimary, Modifier.weight(1f))
            MetricCell("RMS G", String.format(Locale.US, "%.4f", rmsG), "g", VsColors.Cyan, Modifier.weight(1f))
            MetricCell("NYQUIST", String.format(Locale.US, "%.1f", maxHz), "Hz", VsColors.TextSecondary, Modifier.weight(1f))
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Axis selector & Gravity DC removal
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            VibroAxis.entries.forEach { axis ->
                CompactChip(
                    label = axis.label,
                    selected = config.vibroAxis == axis,
                    accent = VsColors.Cyan,
                    onClick = { onSelectAxis(axis) }
                )
            }
            CompactChip(
                label = if (config.gravityRemoval) "-1g DC" else "RAW DC",
                selected = config.gravityRemoval,
                accent = VsColors.Amber,
                onClick = { onToggleGravityRemoval(!config.gravityRemoval) }
            )
            CompactChip(
                label = "WTRFL",
                selected = config.vibroWaterfall,
                accent = VsColors.Green,
                onClick = { onToggleWaterfall(!config.vibroWaterfall) }
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Crosshair readout bar
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = crosshairLabel ?: "FFT SPECTRUM (0 – ${String.format(Locale.US, "%.0f", maxHz)} Hz)  ·  Drag for cursor",
                style = VsText.Chip.copy(color = if (crosshairLabel != null) VsColors.Amber else VsColors.TextMuted, fontSize = 10.sp)
            )
            if (crosshairX != null) {
                Text(
                    text = "1x/2x/3x",
                    style = VsText.Chip.copy(color = VsColors.Cyan, fontSize = 10.sp)
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Live FFT Spectrum with harmonic markers
        SpectrumCanvas(
            magDb = magDb,
            binCount = binCount,
            sampleRateHz = fs,
            fftSize = fftSize,
            minHz = 0f,
            maxHz = maxHz,
            minDb = -80f,
            maxDb = 15f,
            logScale = false,
            traceColor = VsColors.Cyan,
            frameTick = frameTick,
            fundamentalHz = f0,
            showHarmonics = f0 > 1.5f,
            crosshairNormX = crosshairX,
            onCrosshairChange = { crosshairX = it },
            modifier = Modifier
                .fillMaxWidth()
                .weight(if (config.vibroWaterfall) 1.25f else 1.8f)
        )

        if (config.vibroWaterfall) {
            Spacer(modifier = Modifier.height(6.dp))
            Text("SPECTROGRAM WATERFALL (TIME ↓)", style = VsText.Label.copy(fontSize = 9.sp))
            Spacer(modifier = Modifier.height(3.dp))
            WaterfallCanvas(
                state = waterfallState,
                frameTick = frameTick,
                crosshairNormX = crosshairX,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1.0f)
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // FFT Size & Window Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("N:", style = VsText.Label)
            VIBRO_FFT_SIZES.forEach { sz ->
                CompactChip(
                    label = sz.toString(),
                    selected = config.vibroFftSize == sz,
                    accent = VsColors.Cyan,
                    onClick = { onSelectFftSize(sz) }
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            WindowKind.entries.forEach { win ->
                CompactChip(
                    label = win.label,
                    selected = config.vibroWindow == win,
                    accent = VsColors.Amber,
                    onClick = { onSelectWindow(win) }
                )
            }
        }
    }
}
