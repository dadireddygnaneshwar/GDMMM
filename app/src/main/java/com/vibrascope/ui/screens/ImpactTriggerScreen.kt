package com.vibrascope.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import com.vibrascope.data.ImpactRecord
import com.vibrascope.data.SensorConfig
import com.vibrascope.data.TriggerStatus
import com.vibrascope.ui.components.CompactChip
import com.vibrascope.ui.components.MetricCell
import com.vibrascope.ui.components.OscilloscopeCanvas
import com.vibrascope.ui.components.XAxisLabelsRow
import com.vibrascope.ui.components.YAxisColumn
import com.vibrascope.ui.theme.VsColors
import com.vibrascope.ui.theme.VsText
import java.util.Locale

@Composable
fun ImpactTriggerScreen(
    config: SensorConfig,
    waveG: FloatArray,
    telemetry: FloatArray,
    history: List<ImpactRecord>,
    frameTick: Long,
    onSetThresholdG: (Float) -> Unit,
    onToggleAutoRearm: (Boolean) -> Unit,
    onToggleArm: (Boolean) -> Unit,
    onRearm: () -> Unit,
    onClearHistory: () -> Unit
) {
    var crosshairX by remember { mutableStateOf<Float?>(null) }

    val accelFs = telemetry[0]
    val hasSensor = config.hasAccel && accelFs > 0.5f
    val status = TriggerStatus.fromNative(telemetry[1].toInt())
    val liveG = telemetry[2]
    val maxSliderG = (config.accelMaxRangeG - 0.1f).coerceIn(1.5f, 16f)
    val thresholdG = telemetry[3].coerceIn(1.5f, maxSliderG)
    val peakG = telemetry[4]
    val durationMs = telemetry[5]
    val peakJerk = telemetry[6]
    val windowMs = telemetry[7]
    val hasCapture = telemetry[9].toInt() > 0 && windowMs > 10f
    val trigNormX = telemetry[11].coerceIn(0.01f, 0.99f)
    val impulseGms = telemetry[12]
    val deltaVMps = telemetry[13]
    val captureHz = telemetry[14]
    val saturated = telemetry[15] > 0.5f
    val showLivePreview = telemetry[16] > 0.5f
    val accelEvents = telemetry[17].toLong()

    val statusColor = when {
        !config.hasAccel -> VsColors.Red
        status == TriggerStatus.ARMED -> VsColors.Green
        status == TriggerStatus.CAPTURING -> VsColors.Amber
        status == TriggerStatus.FROZEN -> VsColors.Red
        else -> VsColors.TextMuted
    }

    val plotMaxG = maxOf(thresholdG * 1.4f, if (hasCapture) peakG * 1.15f else 0f, 4f)
        .coerceAtMost(config.accelMaxRangeG.coerceAtLeast(4f))
    val preMs = windowMs * trigNormX

    val crosshairLabel = crosshairX?.let { norm ->
        if (!hasCapture) "LIVE PREVIEW — HIT OR TAP TO CAPTURE SHOCK"
        else {
            val idx = (norm * (waveG.size - 1)).toInt().coerceIn(0, waveG.size - 1)
            val tMs = norm * windowMs - preMs
            String.format(Locale.US, "CURSOR  t = %+.1f ms   %.3f G", tMs, waveG[idx])
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        // Trigger Status Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(VsColors.PanelSlate, RoundedCornerShape(8.dp))
                .border(1.dp, statusColor.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    if (hasCapture) String.format(Locale.US, "CAPTURED SHOCK (CAP %.0f Hz)", captureHz)
                    else String.format(Locale.US, "PRE/POST TRIGGER (MAX %.1f G · #%d)", config.accelMaxRangeG, accelEvents),
                    style = VsText.Label
                )
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = if (hasCapture) String.format(Locale.US, "%.2f", peakG) else "--.--",
                        style = VsText.ReadoutLarge.copy(color = if (hasCapture && peakG >= thresholdG) VsColors.Red else VsColors.Cyan, fontSize = 30.sp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("PEAK G", style = VsText.Chip.copy(color = VsColors.TextSecondary), modifier = Modifier.padding(bottom = 3.dp))
                    if (hasCapture && saturated) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "CLIPPED!",
                            style = VsText.Chip.copy(color = VsColors.Red, fontSize = 9.sp, fontWeight = FontWeight.Bold),
                            modifier = Modifier
                                .padding(bottom = 4.dp)
                                .background(VsColors.RedDim, RoundedCornerShape(3.dp))
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (!config.hasAccel) "NO ACCEL" else status.label,
                    style = VsText.Chip.copy(color = statusColor, fontWeight = FontWeight.Bold),
                    modifier = Modifier
                        .background(statusColor.copy(alpha = 0.16f), RoundedCornerShape(4.dp))
                        .border(1.dp, statusColor, RoundedCornerShape(4.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    CompactChip(
                        label = if (status == TriggerStatus.FROZEN) "RE-ARM" else if (config.impactArmed) "DISARM" else "ARM",
                        selected = status == TriggerStatus.ARMED || status == TriggerStatus.FROZEN,
                        accent = if (status == TriggerStatus.FROZEN) VsColors.Green else VsColors.Cyan,
                        onClick = {
                            if (status == TriggerStatus.FROZEN) onRearm()
                            else onToggleArm(!config.impactArmed)
                        }
                    )
                    CompactChip(
                        label = if (config.impactAutoRearm) "AUTO" else "SINGLE",
                        selected = config.impactAutoRearm,
                        accent = VsColors.Amber,
                        onClick = { onToggleAutoRearm(!config.impactAutoRearm) }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(5.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            MetricCell("DUR", if (hasCapture) String.format(Locale.US, "%.1f", durationMs) else "---", "ms", VsColors.Amber, Modifier.weight(0.95f))
            MetricCell("JERK", if (hasCapture) String.format(Locale.US, "%.0f", peakJerk) else "---", "G/s", VsColors.Red, Modifier.weight(1.0f))
            MetricCell("IMP", if (hasCapture) String.format(Locale.US, "%.0f", impulseGms) else "---", "G·ms", VsColors.Cyan, Modifier.weight(1.0f))
            MetricCell("ΔV", if (hasCapture) String.format(Locale.US, "%.2f", deltaVMps) else "---", "m/s", VsColors.Green, Modifier.weight(0.9f))
        }

        Spacer(modifier = Modifier.height(5.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(VsColors.PanelSlate, RoundedCornerShape(6.dp))
                .border(1.dp, VsColors.BorderHairline, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = String.format(Locale.US, "TRIG %.1fG", config.impactThresholdG),
                style = VsText.Chip.copy(color = VsColors.Red, fontWeight = FontWeight.Bold),
                modifier = Modifier.width(72.dp)
            )
            Slider(
                value = config.impactThresholdG.coerceIn(1.5f, maxSliderG),
                valueRange = 1.5f..maxSliderG,
                onValueChange = onSetThresholdG,
                colors = SliderDefaults.colors(thumbColor = VsColors.Red, activeTrackColor = VsColors.Red),
                modifier = Modifier.weight(1f).height(26.dp)
            )
            Text(
                text = if (hasSensor) String.format(Locale.US, "%.2fG", liveG) else "WAIT",
                style = VsText.Chip.copy(color = if (hasSensor) VsColors.Green else VsColors.Amber, fontSize = 10.sp),
                modifier = Modifier.padding(start = 6.dp)
            )
        }

        Spacer(modifier = Modifier.height(5.dp))

        Text(
            text = crosshairLabel ?: if (hasCapture) {
                String.format(Locale.US, "CAPTURED SHOCK (-%.0f to +%.0f ms) · Drag for (t, G)", preMs, windowMs - preMs)
            } else if (showLivePreview && hasSensor) {
                String.format(Locale.US, "LIVE PREVIEW (~2s) · ARMED >= %.1fG (range %.1fG)", config.impactThresholdG, config.accelMaxRangeG)
            } else {
                String.format(Locale.US, "WAITING FOR IMPACT >= %.1fG (real hardware range %.1fG)", config.impactThresholdG, config.accelMaxRangeG)
            },
            style = VsText.Chip.copy(
                color = when {
                    crosshairLabel != null -> VsColors.Amber
                    hasCapture -> VsColors.Cyan
                    showLivePreview && hasSensor -> VsColors.Green
                    else -> VsColors.TextMuted
                },
                fontSize = 10.sp
            )
        )
        Spacer(modifier = Modifier.height(3.dp))

        Row(modifier = Modifier.fillMaxWidth().weight(1.25f)) {
            YAxisColumn(
                topLabel = String.format(Locale.US, "%.1fG", plotMaxG),
                midLabel = String.format(Locale.US, "%.1fG", plotMaxG * 0.5f),
                bottomLabel = "0.0G",
                modifier = Modifier.fillMaxHeight()
            )
            OscilloscopeCanvas(
                samples = waveG,
                sampleCount = waveG.size,
                minValue = 0f,
                maxValue = plotMaxG,
                traceColor = if (hasCapture) VsColors.Cyan else VsColors.Green,
                frameTick = frameTick,
                thresholdValue = thresholdG,
                triggerMarkerNormX = if (hasCapture) trigNormX else null,
                baselineValue = 1.0f,
                crosshairNormX = if (hasCapture) crosshairX else null,
                onCrosshairChange = { crosshairX = it },
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
        }
        XAxisLabelsRow(
            labels = if (hasCapture) {
                listOf(
                    String.format(Locale.US, "-%.0fms", preMs),
                    "TRIG 0",
                    String.format(Locale.US, "+%.0fms", windowMs - preMs)
                )
            } else {
                listOf("-2.0s", "-1.0s", "NOW")
            }
        )

        Spacer(modifier = Modifier.height(5.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("RECENT CAPTURES (${history.size}/10)", style = VsText.Label)
            if (history.isNotEmpty()) {
                CompactChip("CLR LOG", false, VsColors.TextSecondary, onClick = onClearHistory)
            }
        }
        Spacer(modifier = Modifier.height(3.dp))

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.75f)
                .background(VsColors.PanelSlate, RoundedCornerShape(6.dp))
                .border(1.dp, VsColors.BorderHairline, RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (history.isEmpty()) {
                item {
                    Text(
                        "Armed and waiting for shock >= threshold...",
                        style = VsText.Chip.copy(color = VsColors.TextMuted),
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            } else {
                items(history, key = { it.index }) { rec ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(VsColors.OledBlack, RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(if (rec.saturated) "#${rec.index}!" else "#${rec.index}", style = VsText.Chip.copy(color = if (rec.saturated) VsColors.Red else VsColors.TextMuted))
                        Text(String.format(Locale.US, "%.2fG", rec.peakG), style = VsText.Chip.copy(color = VsColors.Red, fontWeight = FontWeight.Bold))
                        Text(String.format(Locale.US, "%.1fms", rec.durationMs), style = VsText.Chip.copy(color = VsColors.Amber))
                        Text(String.format(Locale.US, "%.2fm/s", rec.deltaVMps), style = VsText.Chip.copy(color = VsColors.Green))
                        Text(String.format(Locale.US, "%.0fG/s", rec.peakJerkGPerSec), style = VsText.Chip.copy(color = VsColors.Cyan))
                    }
                }
            }
        }
    }
}
