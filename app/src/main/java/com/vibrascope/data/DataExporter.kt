package com.vibrascope.data

import java.util.Locale

/**
 * Pure-Kotlin formatter exporting frozen FFT spectra, impact waveforms, and session telemetry
 * to clean CSV or JSON documents suitable for Storage Access Framework export.
 */
object DataExporter {

    fun formatSpectrumCsv(
        instrument: String,
        sampleRateHz: Float,
        fftSize: Int,
        magDb: FloatArray,
        binCount: Int,
        valueUnit: String = "dB"
    ): String {
        val validBins = binCount.coerceAtMost(magDb.size)
        val binWidth = if (fftSize > 0) sampleRateHz / fftSize else 1f
        val sb = StringBuilder(validBins * 24 + 128)
        sb.append("# VibraScope Export\n")
        sb.append("# Instrument: ").append(instrument).append('\n')
        sb.append("# SampleRateHz: ").append(fmt(sampleRateHz, 2)).append('\n')
        sb.append("# FftSize: ").append(fftSize).append('\n')
        sb.append("bin,frequency_hz,magnitude_").append(valueUnit).append('\n')
        for (k in 0 until validBins) {
            sb.append(k)
                .append(',')
                .append(fmt(k * binWidth, 3))
                .append(',')
                .append(fmt(magDb[k], 3))
                .append('\n')
        }
        return sb.toString()
    }

    fun formatSpectrumJson(
        instrument: String,
        sampleRateHz: Float,
        fftSize: Int,
        magDb: FloatArray,
        binCount: Int,
        peakHz: Float,
        extraTelemetry: Map<String, Float> = emptyMap()
    ): String {
        val validBins = binCount.coerceAtMost(magDb.size)
        val binWidth = if (fftSize > 0) sampleRateHz / fftSize else 1f
        val sb = StringBuilder(validBins * 32 + 256)
        sb.append("{\n")
        sb.append("  \"app\": \"VibraScope\",\n")
        sb.append("  \"instrument\": \"").append(escapeJson(instrument)).append("\",\n")
        sb.append("  \"sampleRateHz\": ").append(fmt(sampleRateHz, 2)).append(",\n")
        sb.append("  \"fftSize\": ").append(fftSize).append(",\n")
        sb.append("  \"peakHz\": ").append(fmt(peakHz, 3)).append(",\n")
        sb.append("  \"telemetry\": {")
        extraTelemetry.entries.forEachIndexed { idx, (k, v) ->
            if (idx > 0) sb.append(", ")
            sb.append('"').append(escapeJson(k)).append("\": ").append(fmt(v, 4))
        }
        sb.append("},\n")
        sb.append("  \"bins\": [\n")
        for (k in 0 until validBins) {
            sb.append("    {\"hz\": ").append(fmt(k * binWidth, 3))
                .append(", \"db\": ").append(fmt(magDb[k], 3)).append('}')
            if (k + 1 < validBins) sb.append(',')
            sb.append('\n')
        }
        sb.append("  ]\n")
        sb.append("}\n")
        return sb.toString()
    }

    fun formatImpactCsv(
        windowMs: Float,
        peakG: Float,
        durationMs: Float,
        peakJerkGPerSec: Float,
        thresholdG: Float,
        waveG: FloatArray,
        triggerNormX: Float = 0.25f,
        impulseGms: Float = 0f,
        deltaVMps: Float = 0f,
        saturated: Boolean = false
    ): String {
        val n = waveG.size
        val sb = StringBuilder(n * 22 + 240)
        sb.append("# VibraScope Impact Capture\n")
        sb.append("# PeakG: ").append(fmt(peakG, 3)).append('\n')
        sb.append("# DurationMs: ").append(fmt(durationMs, 2)).append('\n')
        sb.append("# PeakJerkGPerSec: ").append(fmt(peakJerkGPerSec, 2)).append('\n')
        sb.append("# ImpulseGms: ").append(fmt(impulseGms, 2)).append('\n')
        sb.append("# DeltaVMps: ").append(fmt(deltaVMps, 3)).append('\n')
        sb.append("# Saturated: ").append(saturated).append('\n')
        sb.append("# ThresholdG: ").append(fmt(thresholdG, 2)).append('\n')
        sb.append("sample,time_ms,acceleration_g\n")
        val preMs = windowMs * triggerNormX.coerceIn(0f, 1f)
        for (i in 0 until n) {
            val tMs = if (n > 1) (i.toFloat() * windowMs / (n - 1)) - preMs else 0f
            sb.append(i)
                .append(',')
                .append(fmt(tMs, 2))
                .append(',')
                .append(fmt(waveG[i], 4))
                .append('\n')
        }
        return sb.toString()
    }

    fun formatImpactJson(
        windowMs: Float,
        peakG: Float,
        durationMs: Float,
        peakJerkGPerSec: Float,
        thresholdG: Float,
        waveG: FloatArray,
        history: List<ImpactRecord>,
        triggerNormX: Float = 0.25f,
        impulseGms: Float = 0f,
        deltaVMps: Float = 0f,
        saturated: Boolean = false
    ): String {
        val n = waveG.size
        val preMs = windowMs * triggerNormX.coerceIn(0f, 1f)
        val sb = StringBuilder(n * 28 + 460)
        sb.append("{\n")
        sb.append("  \"app\": \"VibraScope\",\n")
        sb.append("  \"instrument\": \"impact_trigger\",\n")
        sb.append("  \"windowMs\": ").append(fmt(windowMs, 2)).append(",\n")
        sb.append("  \"peakG\": ").append(fmt(peakG, 4)).append(",\n")
        sb.append("  \"durationMs\": ").append(fmt(durationMs, 2)).append(",\n")
        sb.append("  \"peakJerkGPerSec\": ").append(fmt(peakJerkGPerSec, 2)).append(",\n")
        sb.append("  \"impulseGms\": ").append(fmt(impulseGms, 2)).append(",\n")
        sb.append("  \"deltaVMps\": ").append(fmt(deltaVMps, 3)).append(",\n")
        sb.append("  \"saturated\": ").append(saturated).append(",\n")
        sb.append("  \"thresholdG\": ").append(fmt(thresholdG, 2)).append(",\n")
        sb.append("  \"history\": [\n")
        history.forEachIndexed { idx, rec ->
            sb.append("    {\"id\": ").append(rec.index)
                .append(", \"peakG\": ").append(fmt(rec.peakG, 3))
                .append(", \"durationMs\": ").append(fmt(rec.durationMs, 2))
                .append(", \"jerk\": ").append(fmt(rec.peakJerkGPerSec, 1))
                .append(", \"impulseGms\": ").append(fmt(rec.impulseGms, 2))
                .append(", \"deltaVMps\": ").append(fmt(rec.deltaVMps, 3))
                .append(", \"saturated\": ").append(rec.saturated).append('}')
            if (idx + 1 < history.size) sb.append(',')
            sb.append('\n')
        }
        sb.append("  ],\n")
        sb.append("  \"samples\": [\n")
        for (i in 0 until n) {
            val tMs = if (n > 1) (i.toFloat() * windowMs / (n - 1)) - preMs else 0f
            sb.append("    {\"tMs\": ").append(fmt(tMs, 2))
                .append(", \"g\": ").append(fmt(waveG[i], 4)).append('}')
            if (i + 1 < n) sb.append(',')
            sb.append('\n')
        }
        sb.append("  ]\n")
        sb.append("}\n")
        return sb.toString()
    }

    fun formatFluxCsv(
        sampleRateHz: Float,
        xUt: Float,
        yUt: Float,
        zUt: Float,
        totalUt: Float,
        deltaUt: Float,
        acVarianceUt: Float,
        traceUt: FloatArray
    ): String {
        val sb = StringBuilder(traceUt.size * 20 + 220)
        sb.append("# VibraScope Flux Scan\n")
        sb.append("# SampleRateHz: ").append(fmt(sampleRateHz, 2)).append('\n')
        sb.append("# XYZ_uT: ").append(fmt(xUt, 2)).append(',').append(fmt(yUt, 2)).append(',').append(fmt(zUt, 2)).append('\n')
        sb.append("# Total_uT: ").append(fmt(totalUt, 2)).append('\n')
        sb.append("# Delta_uT: ").append(fmt(deltaUt, 2)).append('\n')
        sb.append("# AcVariance_uT: ").append(fmt(acVarianceUt, 3)).append('\n')
        sb.append("sample,flux_ut\n")
        for (i in traceUt.indices) {
            sb.append(i).append(',').append(fmt(traceUt[i], 3)).append('\n')
        }
        return sb.toString()
    }

    fun formatFluxJson(
        sampleRateHz: Float,
        xUt: Float,
        yUt: Float,
        zUt: Float,
        totalUt: Float,
        deltaUt: Float,
        acVarianceUt: Float,
        traceUt: FloatArray
    ): String {
        val sb = StringBuilder(traceUt.size * 12 + 280)
        sb.append("{\n")
        sb.append("  \"app\": \"VibraScope\",\n")
        sb.append("  \"instrument\": \"flux_scanner\",\n")
        sb.append("  \"sampleRateHz\": ").append(fmt(sampleRateHz, 2)).append(",\n")
        sb.append("  \"xUt\": ").append(fmt(xUt, 2)).append(",\n")
        sb.append("  \"yUt\": ").append(fmt(yUt, 2)).append(",\n")
        sb.append("  \"zUt\": ").append(fmt(zUt, 2)).append(",\n")
        sb.append("  \"totalUt\": ").append(fmt(totalUt, 2)).append(",\n")
        sb.append("  \"deltaUt\": ").append(fmt(deltaUt, 2)).append(",\n")
        sb.append("  \"acVarianceUt\": ").append(fmt(acVarianceUt, 3)).append(",\n")
        sb.append("  \"trace\": [")
        for (i in traceUt.indices) {
            if (i > 0) sb.append(", ")
            sb.append(fmt(traceUt[i], 3))
        }
        sb.append("]\n}\n")
        return sb.toString()
    }

    private fun fmt(value: Float, decimals: Int): String =
        if (value.isFinite()) String.format(Locale.US, "%.${decimals}f", value) else "0.0"

    private fun escapeJson(text: String): String =
        text.replace("\\", "\\\\").replace("\"", "\\\"")
}
