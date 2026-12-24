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
import com.vibrascope.ui.theme.VsColors
import com.vibrascope.ui.theme.VsText
import java.util.Locale

@Composable
fun FluxScannerScreen(
    config: SensorConfig,
    trace: FloatArray,
    telemetry: FloatArray,
    frameTick: Long,
    onTare: () -> Unit,
    onClearTare: () -> Unit,
    onToggleGeiger: (Boolean) -> Unit
) {
    var crosshairX by remember { mutableStateOf<Float?>(null) }

    val magFs = telemetry[0]
    val xUt = telemetry[1]
    val yUt = telemetry[2]
    val zUt = telemetry[3]
    val totalUt = telemetry[4]
    val deltaUt = telemetry[5]
    val acVariance = telemetry[6]
    val isTared = telemetry[7] > 0.5f

    // Determine dynamic plot ceiling with comfortable headroom.
    var maxSample = 10f
    for (i in trace.indices) {
        if (trace[i] > maxSample) maxSample = trace[i]
    }
    val plotMax = (maxSample * 1.18f).coerceIn(20f, 2000f)

    val anomalyColor = when {
        deltaUt >= 100f -> VsColors.Red
        deltaUt >= 25f -> VsColors.Amber
        else -> VsColors.Cyan
    }

    val acNorm = (acVariance / 18f).coerceIn(0f, 1f)
    val acColor = when {
        acVariance >= 8f -> VsColors.Red
        acVariance >= 2.5f -> VsColors.Amber
        else -> VsColors.Green
    }

    val crosshairLabel = crosshairX?.let { norm ->
        val idx = (norm * (trace.size - 1)).toInt().coerceIn(0, trace.size - 1)
        String.format(Locale.US, "CURSOR  Sample #%d  %.2f µT", idx, trace[idx])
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
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(if (isTared) "LOCAL DELTA ANOMALY (TARED)" else "TOTAL FLUX MAGNITUDE", style = VsText.Label)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = String.format(Locale.US, "%.1f", deltaUt),
                        style = VsText.ReadoutLarge.copy(color = anomalyColor, fontSize = 34.sp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("µT", style = VsText.Chip.copy(color = VsColors.TextSecondary), modifier = Modifier.padding(bottom = 4.dp))
                }
                Text(
                    text = String.format(Locale.US, "ABS %.1f µT · %.0f Hz sensor", totalUt, magFs),
                    style = VsText.Chip.copy(color = VsColors.TextMuted, fontSize = 10.sp)
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CompactChip("ZERO / TARE", isTared, VsColors.Cyan, onClick = onTare)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isTared) {
                        CompactChip("CLEAR", false, VsColors.TextSecondary, onClick = onClearTare)
                    }
                    CompactChip(
                        label = if (config.fluxGeigerHaptics) "TICK ON" else "TICK",
                        selected = config.fluxGeigerHaptics,
                        accent = VsColors.Amber,
                        onClick = { onToggleGeiger(!config.fluxGeigerHaptics) }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // 3-Axis XYZ µT Readouts
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MetricCell("X AXIS", String.format(Locale.US, "%+.1f", xUt), "µT", VsColors.TextPrimary, Modifier.weight(1f))
            MetricCell("Y AXIS", String.format(Locale.US, "%+.1f", yUt), "µT", VsColors.TextPrimary, Modifier.weight(1f))
            MetricCell("Z AXIS", String.format(Locale.US, "%+.1f", zUt), "µT", VsColors.TextPrimary, Modifier.weight(1f))
        }

        Spacer(modifier = Modifier.height(8.dp))

        // AC Variance / Live Wire Indicator Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(VsColors.PanelSlate, RoundedCornerShape(8.dp))
                .border(1.dp, VsColors.BorderHairline, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("AC VARIANCE / FIELD FLUCTUATION", style = VsText.Label)
                Text(
                    text = String.format(
                        Locale.US,
                        "%.2f µT RMS  (%s)",
                        acVariance,
                        when {
                            acVariance >= 8f -> "STRONG AC"
                            acVariance >= 2.5f -> "ELEVATED"
                            else -> "QUIET"
                        }
                    ),
                    style = VsText.Chip.copy(color = acColor, fontWeight = FontWeight.Bold)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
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
            if (magFs > 0f && magFs < 120f) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = String.format(Locale.US, "Note: sensor rate is %.0f Hz — AC detection reflects aliased variance.", magFs),
                    style = VsText.Chip.copy(color = VsColors.TextMuted, fontSize = 9.sp)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = crosshairLabel ?: String.format(Locale.US, "ROLLING FLUX TRACE (0 – %.0f µT)  ·  Drag for cursor", plotMax),
            style = VsText.Chip.copy(color = if (crosshairLabel != null) VsColors.Amber else VsColors.TextMuted, fontSize = 10.sp)
        )
        Spacer(modifier = Modifier.height(4.dp))

        OscilloscopeCanvas(
            samples = trace,
            sampleCount = trace.size,
            minValue = 0f,
            maxValue = plotMax,
            traceColor = anomalyColor,
            frameTick = frameTick,
            baselineValue = if (isTared) 0f else 48f,
            crosshairNormX = crosshairX,
            onCrosshairChange = { crosshairX = it },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Tip: Tap ZERO / TARE in open air before scanning walls for metal studs, rebar, speakers, or powered conduits.",
            style = VsText.Chip.copy(color = VsColors.TextSecondary, fontSize = 10.sp)
        )
    }
}
