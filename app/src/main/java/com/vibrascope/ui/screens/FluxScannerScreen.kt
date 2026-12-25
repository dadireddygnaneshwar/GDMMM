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
import com.vibrascope.ui.components.XAxisLabelsRow
import com.vibrascope.ui.components.YAxisColumn
import com.vibrascope.ui.theme.VsColors
import com.vibrascope.ui.theme.VsText
import java.util.Locale
import kotlin.math.abs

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
    val scalarDelta = telemetry[5]   // Rotation-invariant |B|-|B_tare| when tared, else |B|
    val acScalarRms = telemetry[6]   // Rotation-invariant fluctuation RMS of |B|
    val isTared = telemetry[7] > 0.5f
    val peakDeltaUt = telemetry[12]
    val inclinationDeg = telemetry[13]
    val acPeakHz = telemetry[14]
    val statusCode = telemetry[15].toInt()
    val resolveLevel = statusCode % 10
    val vecDeltaUt = telemetry[16]   // Stationary 3D vector delta |B - B_tare|
    val tareScalarUt = telemetry[17]
    val magEvents = telemetry[18].toLong()
    val validSamples = telemetry[19].toInt().coerceIn(0, trace.size)

    val traceStartIdx = if (validSamples >= 2) (trace.size - validSamples).coerceIn(0, trace.size - 2) else 0

    // Auto-range using ONLY valid live samples so startup zeros never squash the real trace.
    val plotMin: Float
    val plotMax: Float
    if (isTared) {
        var maxAbs = 2.5f
        for (i in traceStartIdx until trace.size) {
            val a = abs(trace[i])
            if (a > maxAbs) maxAbs = a
        }
        val span = (maxAbs * 1.25f).coerceIn(5f, 2000f)
        plotMin = -span
        plotMax = span
    } else if (validSamples >= 2) {
        var lo = trace[traceStartIdx]
        var hi = trace[traceStartIdx]
        for (i in (traceStartIdx + 1) until trace.size) {
            val v = trace[i]
            if (v < lo) lo = v
            if (v > hi) hi = v
        }
        val mid = 0.5f * (lo + hi)
        val halfSpan = maxOf((hi - lo) * 0.65f, 5f).coerceAtMost(1000f)
        plotMin = (mid - halfSpan).coerceAtLeast(0f)
        plotMax = mid + halfSpan
    } else {
        plotMin = 0f
        plotMax = 100f
    }

    // Untared Earth field (typically 25–65 uT) is NORMAL cyan; anomalies only trigger when TARED!
    val absDelta = abs(scalarDelta)
    val anomalyColor = when {
        !hasSignal -> VsColors.TextMuted
        !isTared -> VsColors.Cyan
        absDelta >= 50f -> VsColors.Red
        absDelta >= 10f -> VsColors.Amber
        else -> VsColors.Green
    }

    val acNorm = if (hasSignal) (acScalarRms / 15f).coerceIn(0f, 1f) else 0f
    val acColor = when {
        !hasSignal -> VsColors.TextMuted
        acScalarRms >= 8f -> VsColors.Red
        acScalarRms >= 2.5f -> VsColors.Amber
        else -> VsColors.Green
    }

    val nyquist = (magFs * 0.5f).coerceAtLeast(10f)
    val windowSec = if (magFs > 1f) validSamples / magFs else 0f
    val mainsNote = when {
        !config.hasMag -> "No magnetometer hardware detected on this device."
        resolveLevel >= 2 -> String.format(Locale.US, "%.0f Hz MEMS mag: magnets/DC & 50/60 Hz AC directly resolvable", magFs)
        resolveLevel == 1 -> String.format(Locale.US, "%.0f Hz MEMS mag: magnets/DC + near-Nyquist 50 Hz AC (60 Hz aliases)", magFs)
        magFs > 0f -> String.format(Locale.US, "%.0f Hz MEMS mag: detects magnets, steel, speakers & DC (50 Hz AC mains is filtered/aliased)", magFs)
        else -> "Waiting for hardware magnetometer samples..."
    }

    val crosshairLabel = crosshairX?.let { norm ->
        if (!hasSignal) "WAITING FOR MAGNETOMETER DATA..."
        else if (config.fluxShowSpectrum) {
            val freq = norm * nyquist
            val k = (norm * (magFftDb.size - 1)).toInt().coerceIn(0, magFftDb.size - 1)
            String.format(Locale.US, "CURSOR  %.2f Hz   %.1f dBµT", freq, magFftDb[k])
        } else {
            val count = (trace.size - traceStartIdx).coerceAtLeast(2)
            val idx = traceStartIdx + (norm * (count - 1)).toInt().coerceIn(0, count - 1)
            val tSec = -(1f - norm) * windowSec
            String.format(Locale.US, "CURSOR  %.2fs   %+.2f µT", tSec, trace[idx])
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        // Primary Rotation-Invariant Vector Magnitude / Scalar Delta Readout
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(VsColors.PanelSlate, RoundedCornerShape(8.dp))
                .border(1.dp, VsColors.BorderHairline, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (isTared) "SCALAR ANOMALY Δ|B| (ROTATION-SAFE)" else "AMBIENT EARTH FLUX |B|",
                    style = VsText.Label
                )
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = if (hasSignal) {
                            if (isTared) String.format(Locale.US, "%+.1f", scalarDelta)
                            else String.format(Locale.US, "%.1f", totalUt)
                        } else "---",
                        style = VsText.ReadoutLarge.copy(color = anomalyColor, fontSize = 31.sp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("µT", style = VsText.Chip.copy(color = VsColors.TextSecondary), modifier = Modifier.padding(bottom = 3.dp))
                    if (hasSignal && isTared) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = when {
                                absDelta >= 50f -> "STRONG"
                                absDelta >= 10f -> "ANOMALY"
                                else -> "NORMAL"
                            },
                            style = VsText.Chip.copy(color = anomalyColor, fontSize = 9.sp, fontWeight = FontWeight.Bold),
                            modifier = Modifier
                                .padding(bottom = 4.dp)
                                .background(anomalyColor.copy(alpha = 0.14f), RoundedCornerShape(3.dp))
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(
                    text = if (hasSignal) {
                        if (isTared) {
                            String.format(Locale.US, "BASE %.1f · PK|Δ| %.1f · 3DΔ %.1f · #%d", tareScalarUt, peakDeltaUt, vecDeltaUt, magEvents)
                        } else {
                            String.format(Locale.US, "DIP %+.0f° · PK %.1f µT · #%d EVENTS", inclinationDeg, peakDeltaUt, magEvents)
                        }
                    } else if (!config.hasMag) {
                        "Hardware magnetometer absent"
                    } else {
                        "Waiting for live magnetic samples..."
                    },
                    style = VsText.Chip.copy(color = VsColors.Amber, fontSize = 9.5.sp),
                    maxLines = 1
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

        // Rotation-Invariant Scalar Fluctuation Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(VsColors.PanelSlate, RoundedCornerShape(8.dp))
                .border(1.dp, VsColors.BorderHairline, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("SCALAR FLUCTUATION RMS (|B|)", style = VsText.Label)
                Text(
                    text = if (hasSignal) {
                        String.format(
                            Locale.US,
                            "%.2f µT RMS (%s)",
                            acScalarRms,
                            when {
                                acScalarRms >= 8f -> "STRONG"
                                acScalarRms >= 2.5f -> "ELEVATED"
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
            Text(mainsNote, style = VsText.Chip.copy(color = VsColors.TextMuted, fontSize = 9.sp))
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = crosshairLabel ?: if (config.fluxShowSpectrum) {
                    String.format(Locale.US, "3-AXIS PSD (STATIONARY · 0 – %.1f Hz)", nyquist)
                } else {
                    if (isTared) String.format(Locale.US, "DELTA TRACE (±%.0f µT AUTO)", plotMax)
                    else String.format(Locale.US, "EARTH FLUX (%.0f – %.0f µT AUTO)", plotMin, plotMax)
                },
                style = VsText.Chip.copy(color = if (crosshairLabel != null) VsColors.Amber else VsColors.TextMuted, fontSize = 10.sp),
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(4.dp))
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
            Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                YAxisColumn(
                    topLabel = "+30",
                    midLabel = "-15",
                    bottomLabel = "-60",
                    modifier = Modifier.fillMaxHeight()
                )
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
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }
            XAxisLabelsRow(
                labels = listOf(
                    "0 Hz",
                    String.format(Locale.US, "%.0f", nyquist * 0.5f),
                    String.format(Locale.US, "%.0f Hz", nyquist)
                )
            )
        } else {
            Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                YAxisColumn(
                    topLabel = String.format(Locale.US, if (isTared) "%+.0f" else "%.0f", plotMax),
                    midLabel = String.format(Locale.US, if (isTared) "%+.0f" else "%.0f", 0.5f * (plotMin + plotMax)),
                    bottomLabel = String.format(Locale.US, if (isTared) "%+.0f" else "%.0f", plotMin),
                    modifier = Modifier.fillMaxHeight()
                )
                OscilloscopeCanvas(
                    samples = trace,
                    sampleCount = trace.size,
                    startIndex = traceStartIdx,
                    minValue = plotMin,
                    maxValue = plotMax,
                    traceColor = anomalyColor,
                    frameTick = frameTick,
                    baselineValue = if (isTared) 0f else null,
                    crosshairNormX = crosshairX,
                    onCrosshairChange = { crosshairX = it },
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }
            XAxisLabelsRow(
                labels = if (windowSec > 0.2f) {
                    listOf(
                        String.format(Locale.US, "-%.1fs", windowSec),
                        String.format(Locale.US, "-%.1fs", windowSec * 0.5f),
                        "NOW"
                    )
                } else {
                    listOf("START", "MID", "NOW")
                }
            )
        }

        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = "Tip: Tap TARE in open air, then bring a magnet, speaker, or steel near the sensor. Tilting stays ~0 µT. Hold still for 3-axis FFT.",
            style = VsText.Chip.copy(color = VsColors.TextSecondary, fontSize = 9.sp)
        )
    }
}
