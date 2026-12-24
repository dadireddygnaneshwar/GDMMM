package com.vibrascope.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DataExporterTest {

    @Test
    fun formatSpectrumCsvContainsHeaderAndAccurateFrequencies() {
        val bins = floatArrayOf(-80f, -60f, -12.5f, -45f)
        val csv = DataExporter.formatSpectrumCsv(
            instrument = "vibro_rpm",
            sampleRateHz = 400f,
            fftSize = 8,
            magDb = bins,
            binCount = 4,
            valueUnit = "dB"
        )
        val lines = csv.trim().lines()
        assertTrue(lines.contains("# Instrument: vibro_rpm"))
        assertTrue(lines.contains("bin,frequency_hz,magnitude_dB"))
        assertEquals("2,100.000,-12.500", lines[lines.indexOf("2,100.000,-12.500")])
    }

    @Test
    fun formatSpectrumJsonProducesValidStructure() {
        val bins = floatArrayOf(-90f, -3.2f, -40f)
        val json = DataExporter.formatSpectrumJson(
            instrument = "acoustic_rta",
            sampleRateHz = 48000f,
            fftSize = 2048,
            magDb = bins,
            binCount = 3,
            peakHz = 23.438f,
            extraTelemetry = mapOf("splDb" to 72.5f)
        )
        assertTrue(json.contains("\"app\": \"VibraScope\""))
        assertTrue(json.contains("\"instrument\": \"acoustic_rta\""))
        assertTrue(json.contains("\"splDb\": 72.5000"))
        assertTrue(json.contains("\"db\": -3.200"))
    }

    @Test
    fun formatImpactCsvUsesPreTriggerNegativeTimeAxis() {
        val wave = floatArrayOf(1.0f, 1.1f, 6.5f, 1.2f, 1.0f)
        val csv = DataExporter.formatImpactCsv(
            windowMs = 2000f,
            peakG = 6.5f,
            durationMs = 24.5f,
            peakJerkGPerSec = 1800f,
            thresholdG = 3.0f,
            waveG = wave
        )
        val lines = csv.trim().lines()
        assertTrue(lines.contains("# PeakG: 6.500"))
        assertTrue(lines.contains("0,-500.00,1.0000"))
        assertTrue(lines.contains("4,1500.00,1.0000"))
    }

    @Test
    fun formatImpactJsonIncludesHistoryRecords() {
        val history = listOf(
            ImpactRecord(1, 1000L, 5.2f, 18.0f, 950f, 3.0f, 2000f)
        )
        val json = DataExporter.formatImpactJson(
            windowMs = 2000f,
            peakG = 5.2f,
            durationMs = 18.0f,
            peakJerkGPerSec = 950f,
            thresholdG = 3.0f,
            waveG = floatArrayOf(1f, 5.2f, 1f),
            history = history
        )
        assertTrue(json.contains("\"peakG\": 5.2000"))
        assertTrue(json.contains("\"id\": 1"))
        assertTrue(json.contains("\"jerk\": 950.0"))
    }

    @Test
    fun formatFluxCsvAndJsonContainTelemetry() {
        val trace = floatArrayOf(10f, 12.5f, 15f)
        val csv = DataExporter.formatFluxCsv(100f, 20f, 30f, 40f, 53.85f, 15f, 2.04f, trace)
        assertTrue(csv.contains("# Delta_uT: 15.00"))
        assertTrue(csv.contains("1,12.500"))

        val json = DataExporter.formatFluxJson(100f, 20f, 30f, 40f, 53.85f, 15f, 2.04f, trace)
        assertTrue(json.contains("\"instrument\": \"flux_scanner\""))
        assertTrue(json.contains("\"trace\": [10.000, 12.500, 15.000]"))
    }
}
