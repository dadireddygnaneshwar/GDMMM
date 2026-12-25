package com.vibrascope.ui.components

import android.graphics.Bitmap
import android.graphics.Paint as AndroidPaint
import android.graphics.Rect
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibrascope.data.ExportFormat
import com.vibrascope.data.InstrumentTab
import com.vibrascope.data.IsoOctaveBands
import com.vibrascope.data.SensorHardwareInfo
import com.vibrascope.ui.theme.VsColors
import com.vibrascope.ui.theme.VsText
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

/**
 * Reusable zero-allocation phosphor/thermal waterfall color lookup table (256 ARGB ints).
 */
object WaterfallLut {
    val TABLE: IntArray = IntArray(256) { i ->
        val t = i / 255f
        val r: Float
        val g: Float
        val b: Float
        when {
            t < 0.20f -> {
                val u = t / 0.20f
                r = 0.027f + u * (0.04f - 0.027f)
                g = 0.035f + u * (0.14f - 0.035f)
                b = 0.047f + u * (0.28f - 0.047f)
            }
            t < 0.45f -> {
                val u = (t - 0.20f) / 0.25f
                r = 0.04f + u * (0.0f - 0.04f)
                g = 0.14f + u * (0.58f - 0.14f)
                b = 0.28f + u * (0.68f - 0.28f)
            }
            t < 0.70f -> {
                val u = (t - 0.45f) / 0.25f
                r = 0.0f + u * 0.0f
                g = 0.58f + u * (0.90f - 0.58f)
                b = 0.68f + u * (1.0f - 0.68f)
            }
            t < 0.88f -> {
                val u = (t - 0.70f) / 0.18f
                r = u * 1.0f
                g = 0.90f + u * (0.70f - 0.90f)
                b = 1.0f + u * (0.0f - 1.0f)
            }
            else -> {
                val u = (t - 0.88f) / 0.12f
                r = 1.0f
                g = 0.70f + u * (0.24f - 0.70f)
                b = u * 0.34f
            }
        }
        val ri = (r.coerceIn(0f, 1f) * 255f).toInt()
        val gi = (g.coerceIn(0f, 1f) * 255f).toInt()
        val bi = (b.coerceIn(0f, 1f) * 255f).toInt()
        (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
    }
}

/**
 * Reusable zero-allocation ring-row waterfall bitmap controller.
 * Allocates exactly ONE Bitmap and ONE row IntArray for its entire lifetime.
 */
class WaterfallSurfaceState(val width: Int = 256, val height: Int = 140) {
    val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val rowPixels: IntArray = IntArray(width)
    val srcRectTop = Rect()
    val dstRectTop = Rect()
    val srcRectBot = Rect()
    val dstRectBot = Rect()
    val blitPaint = AndroidPaint().apply {
        isFilterBitmap = true
    }
    var writeRow: Int = 0
        private set

    init {
        bitmap.eraseColor(0xFF07090C.toInt())
    }

    fun pushRowLinear(
        magDb: FloatArray,
        binCount: Int,
        minDb: Float,
        maxDb: Float
    ) {
        val valid = binCount.coerceIn(2, magDb.size)
        val range = (maxDb - minDb).coerceAtLeast(1f)
        for (x in 0 until width) {
            val binIdx = ((x.toLong() * (valid - 1)) / (width - 1)).toInt()
            val norm = ((magDb[binIdx] - minDb) / range).coerceIn(0f, 1f)
            rowPixels[x] = WaterfallLut.TABLE[(norm * 255f).toInt()]
        }
        commitRow()
    }

    fun pushRowLog(
        magDb: FloatArray,
        binCount: Int,
        sampleRateHz: Float,
        fftSize: Int,
        minHz: Float,
        maxHz: Float,
        minDb: Float,
        maxDb: Float
    ) {
        val valid = binCount.coerceIn(2, magDb.size)
        val binWidth = if (fftSize > 0) sampleRateHz / fftSize else 1f
        val range = (maxDb - minDb).coerceAtLeast(1f)
        val logMin = ln(minHz.coerceAtLeast(1f))
        val logSpan = ln(maxHz.coerceAtLeast(minHz + 1f)) - logMin
        for (x in 0 until width) {
            val frac = x.toFloat() / (width - 1)
            val freq = (logMin + frac * logSpan).toDouble().let { kotlin.math.exp(it).toFloat() }
            val binIdx = (freq / binWidth).toInt().coerceIn(0, valid - 1)
            val norm = ((magDb[binIdx] - minDb) / range).coerceIn(0f, 1f)
            rowPixels[x] = WaterfallLut.TABLE[(norm * 255f).toInt()]
        }
        commitRow()
    }

    private fun commitRow() {
        bitmap.setPixels(rowPixels, 0, width, 0, writeRow, width, 1)
        writeRow = (writeRow + 1) % height
    }

    fun clear() {
        bitmap.eraseColor(0xFF07090C.toInt())
        writeRow = 0
    }
}

/**
 * Zero-allocation FFT Spectrum Canvas supporting both linear and log frequency scales,
 * peak hold trace, 1/3-octave bar overlay, harmonic markers (1x/2x/3x), and touch crosshair.
 */
@Composable
fun SpectrumCanvas(
    magDb: FloatArray,
    binCount: Int,
    sampleRateHz: Float,
    fftSize: Int,
    minHz: Float,
    maxHz: Float,
    minDb: Float,
    maxDb: Float,
    logScale: Boolean,
    traceColor: Color,
    frameTick: Long,
    modifier: Modifier = Modifier,
    peakHoldDb: FloatArray? = null,
    octaveDb: FloatArray? = null,
    showOctaveBars: Boolean = false,
    fundamentalHz: Float = 0f,
    showHarmonics: Boolean = false,
    crosshairNormX: Float? = null,
    onCrosshairChange: ((Float?) -> Unit)? = null
) {
    // Preallocated Path/Stroke/Brush objects (zero allocation inside onDraw).
    val linePath = remember { Path() }
    val fillPath = remember { Path() }
    val peakPath = remember { Path() }
    val traceStroke = remember { Stroke(width = 2.6f, cap = StrokeCap.Round, join = StrokeJoin.Round) }
    val peakStroke = remember { Stroke(width = 1.6f, cap = StrokeCap.Round, join = StrokeJoin.Round) }
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f) }
    val fillBrush = remember(traceColor) {
        Brush.verticalGradient(listOf(traceColor.copy(alpha = 0.28f), Color.Transparent))
    }

    val gestureModifier = if (onCrosshairChange != null) {
        modifier
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    onCrosshairChange((offset.x / w).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        onCrosshairChange((offset.x / w).coerceIn(0f, 1f))
                    },
                    onHorizontalDrag = { change, _ ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        onCrosshairChange((change.position.x / w).coerceIn(0f, 1f))
                    }
                )
            }
    } else {
        modifier
    }

    Canvas(
        modifier = gestureModifier
            .background(VsColors.OledBlack, RoundedCornerShape(6.dp))
            .border(1.dp, VsColors.BorderHairline, RoundedCornerShape(6.dp))
    ) {
        // Read frameTick so Canvas redraws on each choreographer frame without reallocating Compose tree.
        if (frameTick < 0L) return@Canvas

        val w = size.width
        val h = size.height
        if (w <= 2f || h <= 2f) return@Canvas

        val dbRange = (maxDb - minDb).coerceAtLeast(1f)
        val validBins = binCount.coerceIn(2, magDb.size)
        val binWidth = if (fftSize > 0) sampleRateHz / fftSize else 1f
        val safeMinHz = minHz.coerceAtLeast(if (logScale) 1f else 0f)
        val safeMaxHz = maxHz.coerceAtLeast(safeMinHz + 1f)
        val logMin = if (logScale) ln(safeMinHz) else 0f
        val logSpan = if (logScale) (ln(safeMaxHz) - logMin).coerceAtLeast(0.001f) else 1f

        // Horizontal dB grid lines (4 divisions).
        for (i in 1..3) {
            val gy = h * (i / 4f)
            drawLine(VsColors.GridLine, Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
        }
        // Vertical grid lines (4 divisions).
        for (i in 1..3) {
            val gx = w * (i / 4f)
            drawLine(VsColors.GridLine, Offset(gx, 0f), Offset(gx, h), strokeWidth = 1f)
        }

        // Optional 1/3-octave bar overlay.
        if (showOctaveBars && octaveDb != null) {
            val barCount = octaveDb.size.coerceAtMost(IsoOctaveBands.CENTERS_HZ.size)
            for (i in 0 until barCount) {
                val fc = IsoOctaveBands.CENTERS_HZ[i]
                if (fc < safeMinHz || fc > safeMaxHz) continue
                val normX = if (logScale) {
                    (ln(fc) - logMin) / logSpan
                } else {
                    (fc - safeMinHz) / (safeMaxHz - safeMinHz)
                }
                val barW = (w / barCount) * 0.62f
                val bx = (normX * w) - barW * 0.5f
                val normY = ((octaveDb[i] - minDb) / dbRange).coerceIn(0f, 1f)
                val barH = normY * h
                drawRect(
                    color = VsColors.Cyan.copy(alpha = 0.22f),
                    topLeft = Offset(bx, h - barH),
                    size = Size(barW, barH)
                )
                drawLine(
                    color = VsColors.Cyan.copy(alpha = 0.65f),
                    start = Offset(bx, h - barH),
                    end = Offset(bx + barW, h - barH),
                    strokeWidth = 2f
                )
            }
        }

        // Build FFT spectrum line + fill paths with zero allocations.
        linePath.reset()
        fillPath.reset()
        peakPath.reset()

        val steps = 240
        var started = false
        for (s in 0..steps) {
            val frac = s.toFloat() / steps
            val freq = if (logScale) {
                kotlin.math.exp(logMin + frac * logSpan)
            } else {
                safeMinHz + frac * (safeMaxHz - safeMinHz)
            }
            val k = (freq / binWidth).toInt().coerceIn(0, validBins - 1)
            val normY = ((magDb[k] - minDb) / dbRange).coerceIn(0f, 1f)
            val px = frac * w
            val py = h - normY * h
            if (!started) {
                linePath.moveTo(px, py)
                fillPath.moveTo(px, h)
                fillPath.lineTo(px, py)
                if (peakHoldDb != null) {
                    val pNorm = ((peakHoldDb[k] - minDb) / dbRange).coerceIn(0f, 1f)
                    peakPath.moveTo(px, h - pNorm * h)
                }
                started = true
            } else {
                linePath.lineTo(px, py)
                fillPath.lineTo(px, py)
                if (peakHoldDb != null) {
                    val pNorm = ((peakHoldDb[k] - minDb) / dbRange).coerceIn(0f, 1f)
                    peakPath.lineTo(px, h - pNorm * h)
                }
            }
        }
        fillPath.lineTo(w, h)
        fillPath.close()

        drawPath(fillPath, brush = fillBrush)
        if (peakHoldDb != null) {
            drawPath(peakPath, color = VsColors.Amber.copy(alpha = 0.72f), style = peakStroke)
        }
        drawPath(linePath, color = traceColor, style = traceStroke)

        // Harmonic markers (1x, 2x, 3x).
        if (showHarmonics && fundamentalHz >= safeMinHz) {
            for (mult in 1..3) {
                val fh = fundamentalHz * mult
                if (fh > safeMaxHz) break
                val normX = if (logScale) {
                    (ln(fh) - logMin) / logSpan
                } else {
                    (fh - safeMinHz) / (safeMaxHz - safeMinHz)
                }
                val mx = normX * w
                val markerColor = if (mult == 1) VsColors.Cyan else VsColors.Amber
                drawLine(
                    color = markerColor.copy(alpha = if (mult == 1) 0.85f else 0.55f),
                    start = Offset(mx, 0f),
                    end = Offset(mx, h),
                    strokeWidth = if (mult == 1) 2f else 1.5f,
                    pathEffect = dashEffect
                )
                drawCircle(
                    color = markerColor,
                    radius = if (mult == 1) 5f else 4f,
                    center = Offset(mx, 10f)
                )
            }
        }

        // Touch crosshair line.
        if (crosshairNormX != null) {
            val cx = crosshairNormX * w
            drawLine(
                color = VsColors.TextPrimary.copy(alpha = 0.8f),
                start = Offset(cx, 0f),
                end = Offset(cx, h),
                strokeWidth = 1.6f
            )
            val freq = if (logScale) {
                kotlin.math.exp(logMin + crosshairNormX * logSpan)
            } else {
                safeMinHz + crosshairNormX * (safeMaxHz - safeMinHz)
            }
            val k = (freq / binWidth).toInt().coerceIn(0, validBins - 1)
            val normY = ((magDb[k] - minDb) / dbRange).coerceIn(0f, 1f)
            drawCircle(
                color = VsColors.Amber,
                radius = 5.5f,
                center = Offset(cx, h - normY * h)
            )
        }
    }
}

/**
 * Zero-allocation Spectrogram Waterfall canvas blitting a single reusable Bitmap via two Rects.
 */
@Composable
fun WaterfallCanvas(
    state: WaterfallSurfaceState,
    frameTick: Long,
    modifier: Modifier = Modifier,
    crosshairNormX: Float? = null
) {
    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(VsColors.OledBlack)
            .border(1.dp, VsColors.BorderHairline, RoundedCornerShape(6.dp))
    ) {
        if (frameTick < 0L) return@Canvas
        val w = size.width.toInt()
        val h = size.height.toInt()
        if (w <= 2 || h <= 2) return@Canvas

        val bw = state.width
        val bh = state.height
        val newestRow = state.writeRow
        // Top portion displays newest-to-oldest from writeRow-1 down to 0, then bh-1 down to writeRow.
        val firstRows = newestRow
        val secondRows = bh - newestRow
        val splitY = ((secondRows.toLong() * h) / bh).toInt()

        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            if (secondRows > 0) {
                state.srcRectTop.set(0, newestRow, bw, bh)
                state.dstRectTop.set(0, 0, w, splitY)
                nc.drawBitmap(state.bitmap, state.srcRectTop, state.dstRectTop, state.blitPaint)
            }
            if (firstRows > 0) {
                state.srcRectBot.set(0, 0, bw, newestRow)
                state.dstRectBot.set(0, splitY, w, h)
                nc.drawBitmap(state.bitmap, state.srcRectBot, state.dstRectBot, state.blitPaint)
            }
        }

        if (crosshairNormX != null) {
            val cx = crosshairNormX * size.width
            drawLine(
                color = VsColors.TextPrimary.copy(alpha = 0.7f),
                start = Offset(cx, 0f),
                end = Offset(cx, size.height),
                strokeWidth = 1.5f
            )
        }
    }
}

/**
 * Zero-allocation Oscilloscope Canvas for Magnetometer rolling trace & Impact shock scope.
 */
@Composable
fun OscilloscopeCanvas(
    samples: FloatArray,
    sampleCount: Int,
    minValue: Float,
    maxValue: Float,
    traceColor: Color,
    frameTick: Long,
    modifier: Modifier = Modifier,
    startIndex: Int = 0,
    thresholdValue: Float? = null,
    triggerMarkerNormX: Float? = null,
    baselineValue: Float? = null,
    crosshairNormX: Float? = null,
    onCrosshairChange: ((Float?) -> Unit)? = null
) {
    val tracePath = remember { Path() }
    val traceStroke = remember { Stroke(width = 2.6f, cap = StrokeCap.Round, join = StrokeJoin.Round) }
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f) }

    val gestureModifier = if (onCrosshairChange != null) {
        modifier
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    onCrosshairChange((offset.x / w).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        onCrosshairChange((offset.x / w).coerceIn(0f, 1f))
                    },
                    onHorizontalDrag = { change, _ ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        onCrosshairChange((change.position.x / w).coerceIn(0f, 1f))
                    }
                )
            }
    } else {
        modifier
    }

    Canvas(
        modifier = gestureModifier
            .background(VsColors.OledBlack, RoundedCornerShape(6.dp))
            .border(1.dp, VsColors.BorderHairline, RoundedCornerShape(6.dp))
    ) {
        if (frameTick < 0L) return@Canvas
        val w = size.width
        val h = size.height
        if (w <= 2f || h <= 2f) return@Canvas

        val range = (maxValue - minValue).coerceAtLeast(0.001f)

        for (i in 1..3) {
            val gy = h * (i / 4f)
            drawLine(VsColors.GridLine, Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
            val gx = w * (i / 4f)
            drawLine(VsColors.GridLine, Offset(gx, 0f), Offset(gx, h), strokeWidth = 1f)
        }

        if (baselineValue != null) {
            val norm = ((baselineValue - minValue) / range).coerceIn(0f, 1f)
            val by = h - norm * h
            drawLine(
                color = VsColors.TextMuted.copy(alpha = 0.6f),
                start = Offset(0f, by),
                end = Offset(w, by),
                strokeWidth = 1.2f
            )
        }

        if (triggerMarkerNormX != null) {
            val tx = triggerMarkerNormX * w
            drawLine(
                color = VsColors.Cyan.copy(alpha = 0.55f),
                start = Offset(tx, 0f),
                end = Offset(tx, h),
                strokeWidth = 1.5f,
                pathEffect = dashEffect
            )
        }

        if (thresholdValue != null) {
            val norm = ((thresholdValue - minValue) / range).coerceIn(0f, 1f)
            val ty = h - norm * h
            drawLine(
                color = VsColors.Red.copy(alpha = 0.85f),
                start = Offset(0f, ty),
                end = Offset(w, ty),
                strokeWidth = 1.8f,
                pathEffect = dashEffect
            )
        }

        val start = startIndex.coerceIn(0, (samples.size - 2).coerceAtLeast(0))
        val count = (sampleCount - start).coerceIn(2, samples.size - start)
        tracePath.reset()
        for (i in 0 until count) {
            val px = (i.toFloat() / (count - 1)) * w
            val normY = ((samples[start + i] - minValue) / range).coerceIn(0f, 1f)
            val py = h - normY * h
            if (i == 0) tracePath.moveTo(px, py) else tracePath.lineTo(px, py)
        }
        drawPath(tracePath, color = traceColor, style = traceStroke)

        if (crosshairNormX != null) {
            val cx = crosshairNormX * w
            drawLine(
                color = VsColors.TextPrimary.copy(alpha = 0.8f),
                start = Offset(cx, 0f),
                end = Offset(cx, h),
                strokeWidth = 1.6f
            )
            val idx = start + (crosshairNormX * (count - 1)).toInt().coerceIn(0, count - 1)
            val normY = ((samples[idx] - minValue) / range).coerceIn(0f, 1f)
            drawCircle(
                color = VsColors.Amber,
                radius = 5.5f,
                center = Offset(cx, h - normY * h)
            )
        }
    }
}

@Composable
fun YAxisColumn(
    topLabel: String,
    midLabel: String,
    bottomLabel: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .width(34.dp)
            .padding(end = 3.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.End
    ) {
        Text(topLabel, style = VsText.Chip.copy(color = VsColors.TextMuted, fontSize = 8.5.sp), maxLines = 1)
        Text(midLabel, style = VsText.Chip.copy(color = VsColors.TextMuted, fontSize = 8.5.sp), maxLines = 1)
        Text(bottomLabel, style = VsText.Chip.copy(color = VsColors.TextMuted, fontSize = 8.5.sp), maxLines = 1)
    }
}

@Composable
fun XAxisLabelsRow(
    labels: List<String>,
    startInsetDp: Int = 34,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = startInsetDp.dp, top = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        labels.forEach { lbl ->
            Text(lbl, style = VsText.Chip.copy(color = VsColors.TextMuted, fontSize = 8.5.sp), maxLines = 1)
        }
    }
}

@Composable
fun MetricCell(
    label: String,
    value: String,
    unit: String = "",
    accent: Color = VsColors.TextPrimary,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(VsColors.PanelSlate, RoundedCornerShape(6.dp))
            .border(1.dp, VsColors.BorderHairline, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Text(text = label, style = VsText.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(modifier = Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                style = VsText.ReadoutMedium.copy(color = accent),
                maxLines = 1
            )
            if (unit.isNotEmpty()) {
                Spacer(modifier = Modifier.width(3.dp))
                Text(
                    text = unit,
                    style = VsText.Chip.copy(color = VsColors.TextSecondary),
                    modifier = Modifier.padding(bottom = 1.dp),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun CompactChip(
    label: String,
    selected: Boolean,
    accent: Color = VsColors.Cyan,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(5.dp),
        color = if (selected) accent.copy(alpha = 0.18f) else VsColors.PanelSlate,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) accent else VsColors.BorderHairline
        )
    ) {
        Text(
            text = label,
            style = VsText.Chip.copy(color = if (selected) accent else VsColors.TextSecondary),
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            maxLines = 1
        )
    }
}

@Composable
fun TopStatusStrip(
    title: String,
    liveHzText: String,
    isFrozen: Boolean,
    onToggleFreeze: () -> Unit,
    onExport: () -> Unit,
    onShowSensorInfo: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(VsColors.PanelSlate)
            .border(width = 1.dp, color = VsColors.BorderHairline)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (isFrozen) VsColors.Amber else VsColors.Green)
        )
        Spacer(modifier = Modifier.width(7.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = VsColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = liveHzText,
                style = VsText.Chip.copy(color = VsColors.Cyan, fontSize = 10.sp),
                maxLines = 1
            )
        }
        CompactChip(
            label = if (isFrozen) "HELD" else "HOLD",
            selected = isFrozen,
            accent = VsColors.Amber,
            onClick = onToggleFreeze
        )
        Spacer(modifier = Modifier.width(6.dp))
        CompactChip(
            label = "EXP",
            selected = false,
            accent = VsColors.Cyan,
            onClick = onExport
        )
        Spacer(modifier = Modifier.width(6.dp))
        CompactChip(
            label = "INFO",
            selected = false,
            accent = VsColors.TextSecondary,
            onClick = onShowSensorInfo
        )
    }
}

@Composable
fun InstrumentBottomRail(
    selectedTab: InstrumentTab,
    onSelectTab: (InstrumentTab) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(VsColors.PanelSlate)
            .border(1.dp, VsColors.BorderHairline)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        InstrumentTab.entries.forEach { tab ->
            val active = tab == selectedTab
            val color = if (active) VsColors.Cyan else VsColors.TextMuted
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (active) VsColors.CyanDim else Color.Transparent)
                    .clickable { onSelectTab(tab) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                TabIconCanvas(tab = tab, color = color)
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = tab.shortLabel,
                    style = VsText.Label.copy(
                        color = color,
                        fontSize = 9.sp,
                        letterSpacing = 0.6.sp
                    )
                )
            }
        }
    }
}

private val ACOUSTIC_BAR_XS = floatArrayOf(0.14f, 0.38f, 0.62f, 0.86f)
private val ACOUSTIC_BAR_HS = floatArrayOf(0.35f, 0.78f, 0.52f, 0.90f)

@Composable
private fun TabIconCanvas(tab: InstrumentTab, color: Color) {
    val path = remember { Path() }
    val stroke = remember { Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round) }
    Canvas(modifier = Modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        path.reset()
        when (tab) {
            InstrumentTab.VIBRO -> {
                path.moveTo(0f, h * 0.55f)
                path.lineTo(w * 0.22f, h * 0.55f)
                path.lineTo(w * 0.36f, h * 0.16f)
                path.lineTo(w * 0.52f, h * 0.85f)
                path.lineTo(w * 0.66f, h * 0.30f)
                path.lineTo(w * 0.80f, h * 0.55f)
                path.lineTo(w, h * 0.55f)
                drawPath(path, color, style = stroke)
            }
            InstrumentTab.ACOUSTIC -> {
                for (i in 0..3) {
                    val x = w * ACOUSTIC_BAR_XS[i]
                    drawLine(color, Offset(x, h), Offset(x, h * (1f - ACOUSTIC_BAR_HS[i])), strokeWidth = 3f, cap = StrokeCap.Round)
                }
            }
            InstrumentTab.FLUX -> {
                drawCircle(color, radius = w * 0.38f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
                drawCircle(color, radius = w * 0.14f, center = Offset(w * 0.5f, h * 0.5f))
            }
            InstrumentTab.IMPACT -> {
                path.moveTo(0f, h * 0.75f)
                path.lineTo(w * 0.34f, h * 0.75f)
                path.lineTo(w * 0.45f, h * 0.12f)
                path.lineTo(w * 0.58f, h * 0.88f)
                path.lineTo(w * 0.72f, h * 0.60f)
                path.lineTo(w, h * 0.75f)
                drawPath(path, color, style = stroke)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SensorInfoSheet(
    sensors: List<SensorHardwareInfo>,
    audioSampleRateHz: Float,
    audioRunning: Boolean,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = VsColors.PanelSlate,
        contentColor = VsColors.TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Text("HARDWARE SENSOR DIAGNOSTICS", style = VsText.Label.copy(color = VsColors.Cyan, fontSize = 11.sp))
            Spacer(modifier = Modifier.height(10.dp))

            sensors.forEach { s ->
                val missing = s.maxRange <= 0f
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(VsColors.OledBlack, RoundedCornerShape(6.dp))
                        .border(1.dp, VsColors.BorderHairline, RoundedCornerShape(6.dp))
                        .padding(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(s.sensorType, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = VsColors.TextPrimary)
                        Text(
                            text = when {
                                missing -> "N/A"
                                s.liveHz > 0.5f -> String.format(Locale.US, "%.1f Hz", s.liveHz)
                                else -> "WAIT"
                            },
                            style = VsText.Chip.copy(
                                color = when {
                                    missing -> VsColors.Red
                                    s.liveHz > 0.5f -> VsColors.Green
                                    else -> VsColors.Amber
                                }
                            )
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        if (missing) s.name else "${s.name} · ${s.vendor}",
                        fontSize = 11.sp,
                        color = if (missing) VsColors.Red else VsColors.TextSecondary
                    )
                    if (!missing) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = String.format(Locale.US, "Max: %.2f %s   Res: %.5f %s", s.maxRange, s.unit, s.resolution, s.unit),
                            style = VsText.Chip.copy(color = VsColors.TextMuted, fontSize = 10.sp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(VsColors.OledBlack, RoundedCornerShape(6.dp))
                    .border(1.dp, VsColors.BorderHairline, RoundedCornerShape(6.dp))
                    .padding(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("AAudio Low-Latency Mic", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = VsColors.TextPrimary)
                    Text(
                        text = if (audioRunning && audioSampleRateHz > 1000f) {
                            String.format(Locale.US, "%.0f Hz", audioSampleRateHz)
                        } else {
                            "STANDBY"
                        },
                        style = VsText.Chip.copy(color = if (audioRunning) VsColors.Cyan else VsColors.Amber)
                    )
                }
                Text(
                    if (audioRunning) "Mono PCM Float32 · Lock-Free SPSC Ring · Offline"
                    else "Stopped when outside RTA tab (0% background mic use)",
                    fontSize = 11.sp,
                    color = VsColors.TextSecondary
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = VsColors.BorderHairline)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) {
                    Text("CLOSE", color = VsColors.Cyan)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
fun ExportFormatDialog(
    instrumentLabel: String,
    onSelect: (ExportFormat) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VsColors.PanelSlate,
        title = {
            Text("Export $instrumentLabel", color = VsColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        },
        text = {
            Text(
                "Saves locally via Android Storage Access Framework. No storage or network permissions required.",
                color = VsColors.TextSecondary,
                fontSize = 13.sp
            )
        },
        confirmButton = {
            TextButton(onClick = { onSelect(ExportFormat.CSV) }) {
                Text("EXPORT CSV", color = VsColors.Cyan, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) {
                    Text("CANCEL", color = VsColors.TextMuted)
                }
                TextButton(onClick = { onSelect(ExportFormat.JSON) }) {
                    Text("EXPORT JSON", color = VsColors.Amber, fontWeight = FontWeight.Bold)
                }
            }
        }
    )
}
