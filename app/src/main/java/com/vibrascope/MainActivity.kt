package com.vibrascope

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.vibrascope.data.AudioRepository
import com.vibrascope.data.CalibrationStore
import com.vibrascope.data.SensorRepository
import com.vibrascope.data.SharedPrefsStorage
import com.vibrascope.ui.VibraScopeRoot
import com.vibrascope.ui.theme.VibraScopeTheme

class MainActivity : ComponentActivity() {

    private lateinit var calibrationStore: CalibrationStore
    private lateinit var audioRepository: AudioRepository
    private lateinit var sensorRepository: SensorRepository

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        audioRepository.setMicPermission(granted)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(0xFF07090C.toInt()),
            navigationBarStyle = SystemBarStyle.dark(0xFF07090C.toInt())
        )

        calibrationStore = CalibrationStore(SharedPrefsStorage(this))
        audioRepository = AudioRepository(calibrationStore)
        sensorRepository = SensorRepository(this, calibrationStore)

        val micGranted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        audioRepository.setMicPermission(micGranted)

        setContent {
            VibraScopeTheme {
                VibraScopeRoot(
                    context = this,
                    audioRepo = audioRepository,
                    sensorRepo = sensorRepository,
                    onRequestMicPermission = {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                )
            }
        }
    }
}
