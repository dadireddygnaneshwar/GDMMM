package com.vibrascope.ui.screens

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
import com.vibrascope.data.SmoothingMode
import com.vibrascope.data.VibroAxis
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

private val VIBRO_FFT_SIZES = intArrayOf(256, 512, 1024, 2048)

@Composable
fun VibroRpmScreen(
    config: SensorConfig,
    magDb: FloatArray,
    waveSamples: FloatArray,
    telemetry: FloatArray,
    waterfallState: WaterfallSurfaceState,
    frameTick: Long,
    onSelectAxis: (VibroAxis) -> Unit,
    onToggleGravityRemoval: (Boolean) -> Unit,
    onSelectFftSize: (Int) -> Unit,
    onSelectWindow: (WindowKind) -> Unit,
    onSelectSmoothing: (SmoothingMode) -> Unit,
    onSelectMinFreqHz: (Float) -> Unit,
    onToggleWaterfall: (Boolean) -> Unit
) {
    var crosshairX by remember { mutableStateOf<Float?>(null) }
    var showWave by remember { mutableStateOf(false) }

    val rawFs = telemetry[0]
    val hasSignal = config.hasAccel && rawFs >= 5f
    val fs = rawFs.coerceAtLeast(10f)
    val f0 = telemetry[1]
    val rpm = telemetry[3]
    val h2Rel = telemetry[5]
    val h3Rel = telemetry[7]
    val diagFlag = telemetry[10].toInt()
    val rmsMps2 = telemetry[11]
    val rmsG = telemetry[12]
    val binCount = telemetry[14].toInt().coerceIn(2, magDb.size)
    val fftSize = telemetry[15].toInt().coerceAtLeast(256)
    val velMmS = telemetry[16]
    val isoZone = telemetry[17].toInt()
    val crestFactor = telemetry[18]
    val kurtosis = telemetry[19]
    val pkPkG = telemetry[20]
    val snrDb = telemetry[21]
    val mainsFlag = telemetry[23].toInt()
    val maxHz = (fs * 0.5f).coerceAtLeast(20f)

    val (diagText, diagColor) = when {
        !config.hasAccel -> "NO ACCEL" to VsColors.Red
        !hasSignal -> "WAITING" to VsColors.TextMuted
        diagFlag == 3 -> "BEARING / 3x–4x" to VsColors.Red
        diagFlag == 2 -> "MISALIGN (2x)" to VsColors.Amber
        diagFlag == 1 -> "UNBALANCE (1x)" to VsColors.Cyan
        else -> "NOMINAL" to VsColors.Green
    }

    val (isoText, isoColor) = when {
        !hasSignal -> "ISO ---" to VsColors.TextMuted
        isoZone == 0 -> "ISO A" to VsColors.Green
        isoZone == 1 -> "ISO B" to VsColors.Cyan
        isoZone == 2 -> "ISO C" to VsColors.Amber
        else -> "ISO D" to VsColors.Red
    }

    val waveScale = if (showWave) {
        var pk = 0.25f
        for (i in waveSamples.indices) {
            val a = abs(waveSamples[i])
            if (a > pk) pk = a
        }
        when {
            pk <= 0.5f -> 0.5f
            pk <= 2f -> 2f
            pk <= 5f -> 5f
            pk <= 15f -> 15f
            pk <= 40f -> 40f
            else -> 100f
        }
    } else 2f

    val crosshairLabel = crosshairX?.let { norm ->
        if (!hasSignal) "WAITING FOR ACCELEROMETER DATA..."
        else {
            val freq = norm * maxHz
            val binWidth = fs / fftSize
            val k = (freq / binWidth).toInt().coerceIn(0, binCount - 1)
            String.format(Locale.US, "CURSOR  %.2f Hz  (%.0f RPM)  %.1f dB", freq, freq * 60f, magDb[k])
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        // Tachometer & ISO Severity Row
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
                Text("PRIMARY RPM TACHOMETER", style = VsText.Label)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = if (hasSignal && f0 > 0.5f) String.format(Locale.US, "%.0f", rpm) else "---",
                        style = VsText.ReadoutLarge.copy(color = VsColors.Cyan, fontSize = 30.sp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("RPM", style = VsText.Chip.copy(color = VsColors.TextSecondary), modifier = Modifier.padding(bottom = 3.dp))
                    if (hasSignal && (mainsFlag == 50 || mainsFlag == 60)) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "${mainsFlag}Hz MAINS",
                            style = VsText.Chip.copy(color = VsColors.Amber, fontSize = 9.sp, fontWeight = FontWeight.Bold),
                            modifier = Modifier
                                .padding(bottom = 4.dp)
                                .background(VsColors.AmberDim, RoundedCornerShape(3.dp))
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(
                    text = if (hasSignal && f0 > 0.5f) {
                        String.format(Locale.US, "f₀ %.2f Hz · SNR %.0f dB · 2× %+.0f · 3× %+.0f", f0, snrDb, h2Rel, h3Rel)
                    } else if (hasSignal) {
                        String.format(Locale.US, "No tonal peak ≥ %.0f Hz (≥10 dB SNR)", config.vibroMinFreqHz)
                    } else {
                        "Waiting for live hardware samples..."
                    },
                    style = VsText.Chip.copy(color = VsColors.Amber, fontSize = 9.5.sp)
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = diagText,
                    style = VsText.Chip.copy(color = diagColor, fontWeight = FontWeight.Bold, fontSize = 10.sp),
                    modifier = Modifier
                        .background(diagColor.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
                        .border(1.dp, diagColor.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
                Text(
                    text = if (hasSignal) String.format(Locale.US, "%s · %.2f mm/s", isoText, velMmS) else isoText,
                    style = VsText.Chip.copy(color = isoColor, fontWeight = FontWeight.Bold, fontSize = 10.sp),
                    modifier = Modifier
                        .background(isoColor.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
                        .border(1.dp, isoColor.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(5.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            MetricCell("RMS", if (hasSignal) String.format(Locale.US, "%.3f", rmsMps2) else "---", "m/s²", VsColors.TextPrimary, Modifier.weight(1f))
            MetricCell("PK-PK", if (hasSignal) String.format(Locale.US, "%.3f", pkPkG) else "---", "g", VsColors.Cyan, Modifier.weight(1f))
            MetricCell(
                "CREST",
                if (hasSignal) String.format(Locale.US, "%.2f", crestFactor) else "---",
                "",
                if (hasSignal && crestFactor > 3.5f) VsColors.Red else VsColors.TextPrimary,
                Modifier.weight(0.85f)
            )
            MetricCell(
                "KURT",
                if (hasSignal) String.format(Locale.US, "%+.2f", kurtosis) else "---",
                "",
                if (hasSignal && kurtosis > 3.0f) VsColors.Amber else VsColors.Green,
                Modifier.weight(0.9f)
            )
        }

        Spacer(modifier = Modifier.height(5.dp))

        // Axis, DC removal, Min-RPM floor, Wave, Waterfall, Smoothing toggles
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            VibroAxis.entries.forEach { axis ->
                CompactChip(axis.label, config.vibroAxis == axis, VsColors.Cyan) { onSelectAxis(axis) }
            }
            CompactChip(
                if (config.gravityRemoval) "-1g DC" else "RAW DC",
                config.gravityRemoval,
                VsColors.Amber
            ) { onToggleGravityRemoval(!config.gravityRemoval) }
            CompactChip(
                if (config.vibroMinFreqHz >= 4f) "MIN 5Hz" else "MIN 2Hz",
                config.vibroMinFreqHz >= 4f,
                VsColors.Cyan
            ) { onSelectMinFreqHz(if (config.vibroMinFreqHz >= 4f) 2f else 5f) }
            CompactChip("WAVE", showWave, VsColors.Amber) { showWave = !showWave }
            CompactChip("WTRFL", config.vibroWaterfall, VsColors.Green) { onToggleWaterfall(!config.vibroWaterfall) }
            SmoothingMode.entries.forEach { sm ->
                CompactChip(sm.label, config.vibroSmoothing == sm, VsColors.TextSecondary) { onSelectSmoothing(sm) }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = crosshairLabel ?: String.format(Locale.US, "FFT (0 – %.0f Hz) · RMS %.4fg · Drag cursor", maxHz, rmsG),
                style = VsText.Chip.copy(color = if (crosshairLabel != null) VsColors.Amber else VsColors.TextMuted, fontSize = 10.sp)
            )
            if (f0 > 1.5f) {
                Text("1×/2×/3×", style = VsText.Chip.copy(color = VsColors.Cyan, fontSize = 10.sp))
            }
        }

        Spacer(modifier = Modifier.height(3.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(if (config.vibroWaterfall || showWave) 1.2f else 1.85f)
        ) {
            YAxisColumn(
                topLabel = "+15",
                midLabel = "-33",
                bottomLabel = "-80",
                modifier = Modifier.fillMaxHeight()
            )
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
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
        }
        XAxisLabelsRow(
            labels = listOf(
                "0 Hz",
                String.format(Locale.US, "%.0f", maxHz * 0.5f),
                String.format(Locale.US, "%.0f Hz", maxHz)
            )
        )

        if (showWave) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = String.format(Locale.US, "LIVE ACCEL WAVEFORM (±%.1f m/s² AUTO)", waveScale),
                style = VsText.Label.copy(fontSize = 9.sp)
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(modifier = Modifier.fillMaxWidth().weight(0.75f)) {
                YAxisColumn(
                    topLabel = String.format(Locale.US, "%+.1f", waveScale),
                    midLabel = "0",
                    bottomLabel = String.format(Locale.US, "-%.1f", waveScale),
                    modifier = Modifier.fillMaxHeight()
                )
                OscilloscopeCanvas(
                    samples = waveSamples,
                    sampleCount = waveSamples.size,
                    minValue = -waveScale,
                    maxValue = waveScale,
                    traceColor = VsColors.Green,
                    frameTick = frameTick,
                    baselineValue = 0f,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }
        } else if (config.vibroWaterfall) {
            Spacer(modifier = Modifier.height(4.dp))
            Text("SPECTROGRAM WATERFALL (TIME ↓)", style = VsText.Label.copy(fontSize = 9.sp))
            Spacer(modifier = Modifier.height(2.dp))
            WaterfallCanvas(
                state = waterfallState,
                frameTick = frameTick,
                crosshairNormX = crosshairX,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.95f)
                    .padding(start = 34.dp)
            )
        }

        Spacer(modifier = Modifier.height(5.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("N:", style = VsText.Label)
            VIBRO_FFT_SIZES.forEach { sz ->
                CompactChip(sz.toString(), config.vibroFftSize == sz, VsColors.Cyan) { onSelectFftSize(sz) }
            }
            Spacer(modifier = Modifier.width(4.dp))
            WindowKind.entries.forEach { win ->
                CompactChip(win.label, config.vibroWindow == win, VsColors.Amber) { onSelectWindow(win) }
            }
        }
    }
}
