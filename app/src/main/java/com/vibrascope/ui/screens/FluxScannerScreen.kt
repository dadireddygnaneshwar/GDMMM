package com.vibrascope.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibrascope.data.SensorConfig
import com.vibrascope.ui.components.CompactChip
import com.vibrascope.ui.components.MetricCell
import com.vibrascope.ui.components.OscilloscopeCanvas
import com.vibrascope.ui.components.SpectrumCanvas
import com.vibrascope.ui.theme.VsColors
import com.vibrascope.ui.theme.VsText
import java.util.Locale

@Composable
fun FluxScannerScreen(
    config: SensorConfig,
    trace: FloatArray,
    magFftDb: FloatArray,
    telemetry: FloatArray,
    frameTick: Long,
    onTare: () -> Unit,
    onClearTare: () -> Unit,
    onResetPeakHold: () -> Unit,
    onToggleSpectrum: (Boolean) -> Unit,
    onToggleGeiger: (Boolean) -> Unit
) {
    var crosshairX by remember { mutableStateOf<Float?>(null) }

    val magFs = telemetry[0]
    val hasSignal = config.hasMag && magFs > 0.5f
    val xUt = telemetry[1]
    val yUt = telemetry[2]
    val zUt = telemetry[3]
    val totalUt = telemetry[4]
    val deltaUt = telemetry[5]
    val acVariance = telemetry[6]
    val isTared = telemetry[7] > 0.5f
    val peakDeltaUt = telemetry[12]
    val inclinationDeg = telemetry[13]
    val acPeakHz = telemetry[14]
    val statusCode = telemetry[15].toInt()
    val resolveLevel = statusCode % 10

    var maxSample = 10f
    for (i in trace.indices) {
        if (trace[i] > maxSample) maxSample = trace[i]
    }
    val plotMax = (maxSample * 1.18f).coerceIn(20f, 2000f)

    val anomalyColor = when {
        !hasSignal -> VsColors.TextMuted
        deltaUt >= 100f -> VsColors.Red
        deltaUt >= 25f -> VsColors.Amber
        else -> VsColors.Cyan
    }

    val acNorm = if (hasSignal) (acVariance / 18f).coerceIn(0f, 1f) else 0f
    val acColor = when {
        !hasSignal -> VsColors.TextMuted
        acVariance >= 8f -> VsColors.Red
        acVariance >= 2.5f -> VsColors.Amber
        else -> VsColors.Green
    }

    val nyquist = (magFs * 0.5f).coerceAtLeast(10f)
    val mainsNote = when {
        !config.hasMag -> "No magnetometer hardware detected on this device."
        resolveLevel >= 2 -> String.format(Locale.US, "%.0f Hz sensor: 50/60 Hz AC directly resolvable", magFs)
        resolveLevel == 1 -> String.format(Locale.US, "%.0f Hz sensor: 50 Hz near Nyquist, 60 Hz aliases", magFs)
        magFs > 0f -> String.format(Locale.US, "%.0f Hz sensor: 50 Hz aliases to %.1f Hz / DC", magFs, kotlin.math.abs(50f - kotlin.math.round(50f / magFs) * magFs))
        else -> "Waiting for magnetometer samples..."
    }

    val crosshairLabel = crosshairX?.let { norm ->
        if (!hasSignal) "WAITING FOR MAGNETOMETER DATA..."
        else if (config.fluxShowSpectrum) {
            val freq = norm * nyquist
            val k = (norm * (magFftDb.size - 1)).toInt().coerceIn(0, magFftDb.size - 1)
            String.format(Locale.US, "CURSOR  %.2f Hz   %.1f dBµT", freq, magFftDb[k])
        } else {
            val idx = (norm * (trace.size - 1)).toInt().coerceIn(0, trace.size - 1)
            String.format(Locale.US, "CURSOR  Sample #%d   %.2f µT", idx, trace[idx])
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        // Primary Vector Magnitude / Delta Anomaly Readout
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
                Text(if (isTared) "LOCAL DELTA ANOMALY (TARED)" else "TOTAL FLUX MAGNITUDE", style = VsText.Label)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = if (hasSignal) String.format(Locale.US, "%.1f", deltaUt) else "---",
                        style = VsText.ReadoutLarge.copy(color = anomalyColor, fontSize = 32.sp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("µT", style = VsText.Chip.copy(color = VsColors.TextSecondary), modifier = Modifier.padding(bottom = 3.dp))
                }
                Text(
                    text = if (hasSignal) {
                        String.format(Locale.US, "ABS %.1f µT · PK %.1f µT · DIP %+.0f°", totalUt, peakDeltaUt, inclinationDeg)
                    } else if (!config.hasMag) {
                        "Hardware magnetometer absent"
                    } else {
                        "Waiting for live magnetic samples..."
                    },
                    style = VsText.Chip.copy(color = VsColors.Amber, fontSize = 9.5.sp)
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    CompactChip("TARE", isTared, VsColors.Cyan, onClick = onTare)
                    if (isTared) {
                        CompactChip("CLR", false, VsColors.TextSecondary, onClick = onClearTare)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    CompactChip("PK RST", false, VsColors.Red, onClick = onResetPeakHold)
                    CompactChip(if (config.fluxGeigerHaptics) "TICK ON" else "TICK", config.fluxGeigerHaptics, VsColors.Amber) {
                        onToggleGeiger(!config.fluxGeigerHaptics)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            MetricCell("X AXIS", if (hasSignal) String.format(Locale.US, "%+.1f", xUt) else "---", "µT", VsColors.TextPrimary, Modifier.weight(1f))
            MetricCell("Y AXIS", if (hasSignal) String.format(Locale.US, "%+.1f", yUt) else "---", "µT", VsColors.TextPrimary, Modifier.weight(1f))
            MetricCell("Z AXIS", if (hasSignal) String.format(Locale.US, "%+.1f", zUt) else "---", "µT", VsColors.TextPrimary, Modifier.weight(1f))
            MetricCell("AC PK", if (hasSignal && acPeakHz > 0f) String.format(Locale.US, "%.1f", acPeakHz) else "---", "Hz", VsColors.Amber, Modifier.weight(0.95f))
        }

        Spacer(modifier = Modifier.height(6.dp))

        // AC Variance / Live Wire Indicator Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(VsColors.PanelSlate, RoundedCornerShape(8.dp))
                .border(1.dp, VsColors.BorderHairline, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("AC VECTOR RMS / FLUCTUATION", style = VsText.Label)
                Text(
                    text = if (hasSignal) {
                        String.format(
                            Locale.US,
                            "%.2f µT RMS (%s)",
                            acVariance,
                            when {
                                acVariance >= 8f -> "STRONG"
                                acVariance >= 2.5f -> "ELEVATED"
                                else -> "QUIET"
                            }
                        )
                    } else "---",
                    style = VsText.Chip.copy(color = acColor, fontWeight = FontWeight.Bold)
                )
            }
            Spacer(modifier = Modifier.height(5.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(9.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(VsColors.OledBlack)
                    .border(1.dp, VsColors.BorderHairline, RoundedCornerShape(5.dp))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(acNorm)
                        .fillMaxHeight()
                        .background(acColor)
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(mainsNote, style = VsText.Chip.copy(color = VsColors.TextMuted, fontSize = 9.5.sp))
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = crosshairLabel ?: if (config.fluxShowSpectrum) {
                    String.format(Locale.US, "3-AXIS MAG PSD (0 – %.1f Hz)", nyquist)
                } else {
                    String.format(Locale.US, "ROLLING FLUX TRACE (0 – %.0f µT)", plotMax)
                },
                style = VsText.Chip.copy(color = if (crosshairLabel != null) VsColors.Amber else VsColors.TextMuted, fontSize = 10.sp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                CompactChip("TRACE", !config.fluxShowSpectrum, VsColors.Cyan) {
                    crosshairX = null
                    onToggleSpectrum(false)
                }
                CompactChip("FFT", config.fluxShowSpectrum, VsColors.Amber) {
                    crosshairX = null
                    onToggleSpectrum(true)
                }
            }
        }
        Spacer(modifier = Modifier.height(3.dp))

        if (config.fluxShowSpectrum) {
            SpectrumCanvas(
                magDb = magFftDb,
                binCount = magFftDb.size,
                sampleRateHz = magFs.coerceAtLeast(10f),
                fftSize = trace.size,
                minHz = 0f,
                maxHz = nyquist,
                minDb = -60f,
                maxDb = 30f,
                logScale = false,
                traceColor = VsColors.Amber,
                frameTick = frameTick,
                crosshairNormX = crosshairX,
                onCrosshairChange = { crosshairX = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        } else {
            OscilloscopeCanvas(
                samples = trace,
                sampleCount = trace.size,
                minValue = 0f,
                maxValue = plotMax,
                traceColor = anomalyColor,
                frameTick = frameTick,
                baselineValue = if (isTared) 0f else null,
                crosshairNormX = crosshairX,
                onCrosshairChange = { crosshairX = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = "Tip: Tap TARE in open air before sweeping walls for studs, rebar, speakers, or powered conduits.",
            style = VsText.Chip.copy(color = VsColors.TextSecondary, fontSize = 9.5.sp)
        )
    }
}
