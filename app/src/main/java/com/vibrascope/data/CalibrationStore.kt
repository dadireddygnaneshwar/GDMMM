package com.vibrascope.data

import android.content.Context

interface KeyValueStorage {
    fun getFloat(key: String, defaultValue: Float): Float
    fun putFloat(key: String, value: Float)
    fun getBoolean(key: String, defaultValue: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
    fun getInt(key: String, defaultValue: Int): Int
    fun putInt(key: String, value: Int)
}

class SharedPrefsStorage(context: Context) : KeyValueStorage {
    private val prefs = context.applicationContext.getSharedPreferences(
        "vibrascope_calibration",
        Context.MODE_PRIVATE
    )

    override fun getFloat(key: String, defaultValue: Float): Float = prefs.getFloat(key, defaultValue)
    override fun putFloat(key: String, value: Float) {
        prefs.edit().putFloat(key, value).apply()
    }

    override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
        prefs.getBoolean(key, defaultValue)

    override fun putBoolean(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
    }

    override fun getInt(key: String, defaultValue: Int): Int = prefs.getInt(key, defaultValue)
    override fun putInt(key: String, value: Int) {
        prefs.edit().putInt(key, value).apply()
    }
}

class CalibrationStore(private val storage: KeyValueStorage) {
    var splOffsetDb: Float
        get() = storage.getFloat(KEY_SPL_OFFSET_DB, DEFAULT_SPL_OFFSET_DB).coerceIn(40f, 150f)
        set(value) {
            storage.putFloat(KEY_SPL_OFFSET_DB, value.coerceIn(40f, 150f))
            storage.putBoolean(KEY_SPL_CALIBRATED, true)
        }

    var isSplCalibrated: Boolean
        get() = storage.getBoolean(KEY_SPL_CALIBRATED, false)
        set(value) = storage.putBoolean(KEY_SPL_CALIBRATED, value)

    var weightingMode: WeightingMode
        get() = WeightingMode.fromNative(storage.getInt(KEY_WEIGHTING_MODE, WeightingMode.A.nativeId))
        set(value) = storage.putInt(KEY_WEIGHTING_MODE, value.nativeId)

    var gravityRemovalEnabled: Boolean
        get() = storage.getBoolean(KEY_GRAVITY_REMOVAL, true)
        set(value) = storage.putBoolean(KEY_GRAVITY_REMOVAL, value)

    var impactThresholdG: Float
        get() = storage.getFloat(KEY_IMPACT_THRESHOLD_G, DEFAULT_IMPACT_THRESHOLD_G).coerceIn(1.5f, 16f)
        set(value) = storage.putFloat(KEY_IMPACT_THRESHOLD_G, value.coerceIn(1.5f, 16f))

    companion object {
        const val KEY_SPL_OFFSET_DB = "spl_offset_db"
        const val KEY_SPL_CALIBRATED = "spl_calibrated"
        const val KEY_WEIGHTING_MODE = "weighting_mode"
        const val KEY_GRAVITY_REMOVAL = "gravity_removal"
        const val KEY_IMPACT_THRESHOLD_G = "impact_threshold_g"

        const val DEFAULT_SPL_OFFSET_DB = 94.0f
        const val DEFAULT_IMPACT_THRESHOLD_G = 3.0f
    }
}
