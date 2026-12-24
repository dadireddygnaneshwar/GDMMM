package com.vibrascope.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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

    val status = TriggerStatus.fromNative(telemetry[1].toInt())
    val liveG = telemetry[2]
    val thresholdG = telemetry[3].coerceIn(1.5f, 16f)
    val peakG = telemetry[4]
    val durationMs = telemetry[5]
    val peakJerk = telemetry[6]
    val windowMs = telemetry[7].coerceAtLeast(100f)

    val statusColor = when (status) {
        TriggerStatus.ARMED -> VsColors.Green
        TriggerStatus.CAPTURING -> VsColors.Amber
        TriggerStatus.FROZEN -> VsColors.Red
        TriggerStatus.DISARMED -> VsColors.TextMuted
    }

    val plotMaxG = maxOf(thresholdG * 1.4f, peakG * 1.15f, 4f).coerceAtMost(24f)
    val preMs = windowMs * 0.25f

    val crosshairLabel = crosshairX?.let { norm ->
        val idx = (norm * (waveG.size - 1)).toInt().coerceIn(0, waveG.size - 1)
        val tMs = norm * windowMs - preMs
        String.format(Locale.US, "CURSOR  t = %+.1f ms   %.3f G", tMs, waveG[idx])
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
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("PRE/POST TRIGGER (-500 / +1500 ms)", style = VsText.Label)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = if (peakG > 0f) String.format(Locale.US, "%.2f", peakG) else "--.--",
                        style = VsText.ReadoutLarge.copy(color = if (peakG >= thresholdG) VsColors.Red else VsColors.Cyan, fontSize = 30.sp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("PEAK G", style = VsText.Chip.copy(color = VsColors.TextSecondary), modifier = Modifier.padding(bottom = 4.dp))
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = status.label,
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

        Spacer(modifier = Modifier.height(6.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MetricCell("DURATION", String.format(Locale.US, "%.1f", durationMs), "ms", VsColors.Amber, Modifier.weight(1f))
            MetricCell("PEAK JERK", String.format(Locale.US, "%.0f", peakJerk), "G/s", VsColors.Red, Modifier.weight(1f))
            MetricCell("LIVE", String.format(Locale.US, "%.2f", liveG), "G", VsColors.Green, Modifier.weight(0.85f))
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Threshold slider
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(VsColors.PanelSlate, RoundedCornerShape(6.dp))
                .border(1.dp, VsColors.BorderHairline, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = String.format(Locale.US, "TRIG %.1fG", config.impactThresholdG),
                style = VsText.Chip.copy(color = VsColors.Red, fontWeight = FontWeight.Bold),
                modifier = Modifier.width(74.dp)
            )
            Slider(
                value = config.impactThresholdG,
                valueRange = 1.5f..16f,
                onValueChange = onSetThresholdG,
                colors = SliderDefaults.colors(thumbColor = VsColors.Red, activeTrackColor = VsColors.Red),
                modifier = Modifier.weight(1f).height(28.dp)
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = crosshairLabel ?: String.format(Locale.US, "SHOCK CURVE (-%.0f to +%.0f ms)  ·  Drag for (t, G)", preMs, windowMs - preMs),
            style = VsText.Chip.copy(color = if (crosshairLabel != null) VsColors.Amber else VsColors.TextMuted, fontSize = 10.sp)
        )
        Spacer(modifier = Modifier.height(3.dp))

        OscilloscopeCanvas(
            samples = waveG,
            sampleCount = waveG.size,
            minValue = 0f,
            maxValue = plotMaxG,
            traceColor = VsColors.Cyan,
            frameTick = frameTick,
            thresholdValue = thresholdG,
            triggerMarkerNormX = 0.25f,
            baselineValue = 1.0f,
            crosshairNormX = crosshairX,
            onCrosshairChange = { crosshairX = it },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1.25f)
        )

        Spacer(modifier = Modifier.height(6.dp))

        // Rolling last-10 captures history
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
        Spacer(modifier = Modifier.height(4.dp))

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
                        Text("#${rec.index}", style = VsText.Chip.copy(color = VsColors.TextMuted))
                        Text(String.format(Locale.US, "%.2f G", rec.peakG), style = VsText.Chip.copy(color = VsColors.Red, fontWeight = FontWeight.Bold))
                        Text(String.format(Locale.US, "%.1f ms", rec.durationMs), style = VsText.Chip.copy(color = VsColors.Amber))
                        Text(String.format(Locale.US, "%.0f G/s", rec.peakJerkGPerSec), style = VsText.Chip.copy(color = VsColors.Cyan))
                    }
                }
            }
        }
    }
}
