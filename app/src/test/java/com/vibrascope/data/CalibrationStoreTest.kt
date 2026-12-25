package com.vibrascope.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationStoreTest {

    private class InMemoryStorage : KeyValueStorage {
        private val floats = mutableMapOf<String, Float>()
        private val bools = mutableMapOf<String, Boolean>()
        private val ints = mutableMapOf<String, Int>()

        override fun getFloat(key: String, defaultValue: Float): Float = floats[key] ?: defaultValue
        override fun putFloat(key: String, value: Float) { floats[key] = value }
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = bools[key] ?: defaultValue
        override fun putBoolean(key: String, value: Boolean) { bools[key] = value }
        override fun getInt(key: String, defaultValue: Int): Int = ints[key] ?: defaultValue
        override fun putInt(key: String, value: Int) { ints[key] = value }
    }

    @Test
    fun defaultsAndClampingWorkAsExpected() {
        val store = CalibrationStore(InMemoryStorage())
        assertEquals(94.0f, store.splOffsetDb, 0.001f)
        assertFalse(store.isSplCalibrated)
        assertEquals(WeightingMode.A, store.weightingMode)
        assertTrue(store.gravityRemovalEnabled)
        assertEquals(3.0f, store.impactThresholdG, 0.001f)

        store.splOffsetDb = 200f
        assertEquals(150f, store.splOffsetDb, 0.001f)
        assertTrue(store.isSplCalibrated)
        store.splOffsetDb = 10f
        assertEquals(40f, store.splOffsetDb, 0.001f)

        store.impactThresholdG = 25f
        assertEquals(16f, store.impactThresholdG, 0.001f)
        store.impactThresholdG = 0.5f
        assertEquals(1.5f, store.impactThresholdG, 0.001f)

        store.weightingMode = WeightingMode.C
        assertEquals(WeightingMode.C, store.weightingMode)
        store.weightingMode = WeightingMode.Z
        assertEquals(WeightingMode.Z, store.weightingMode)
        store.gravityRemovalEnabled = false
        assertFalse(store.gravityRemovalEnabled)
    }

    @Test
    fun impactHistoryTrackerDeduplicatesAndCapsAtMax() {
        val tracker = ImpactHistoryTracker(maxItems = 10)
        assertTrue(tracker.recordIfNew(1, 100L, 4.0f, 15f, 800f, 3f, 2000f, 52.0f, 0.51f, false))
        assertFalse(tracker.recordIfNew(1, 105L, 4.0f, 15f, 800f, 3f, 2000f, 52.0f, 0.51f, false))

        for (seq in 2..14) {
            assertTrue(tracker.recordIfNew(seq, seq * 100L, 3f + seq * 0.5f, 20f, 1000f, 3f, 2000f))
        }
        val list = tracker.snapshot()
        assertEquals(10, list.size)
        assertEquals(14, list.first().index)
        assertEquals(5, list.last().index)

        tracker.clear()
        assertTrue(tracker.snapshot().isEmpty())
    }

    @Test
    fun musicalNoteHelperConvertsReferencePitchesAccurately() {
        assertEquals("A4 +0c", MusicalNoteHelper.formatPitch(440.0f))
        assertEquals("C4 +0c", MusicalNoteHelper.formatPitch(261.6256f))
        assertEquals("A3 +0c", MusicalNoteHelper.formatPitch(220.0f))
        assertEquals("---", MusicalNoteHelper.formatPitch(5.0f))
    }
}
