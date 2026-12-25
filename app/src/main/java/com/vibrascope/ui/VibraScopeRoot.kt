package com.vibrascope.ui

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vibrascope.data.AudioRepository
import com.vibrascope.data.DataExporter
import com.vibrascope.data.ExportFormat
import com.vibrascope.data.InstrumentTab
import com.vibrascope.data.SensorRepository
import com.vibrascope.nativebridge.NativeDspBridge
import com.vibrascope.ui.components.ExportFormatDialog
import com.vibrascope.ui.components.InstrumentBottomRail
import com.vibrascope.ui.components.SensorInfoSheet
import com.vibrascope.ui.components.TopStatusStrip
import com.vibrascope.ui.components.WaterfallSurfaceState
import com.vibrascope.ui.screens.AcousticRtaScreen
import com.vibrascope.ui.screens.FluxScannerScreen
import com.vibrascope.ui.screens.ImpactTriggerScreen
import com.vibrascope.ui.screens.VibroRpmScreen
import com.vibrascope.ui.theme.VsColors
import java.nio.FloatBuffer
import java.util.Locale

private fun copyFromDirect(src: FloatBuffer, dst: FloatArray, count: Int = dst.size) {
    val n = count.coerceAtMost(dst.size).coerceAtMost(src.capacity())
    src.position(0)
    src.get(dst, 0, n)
}

@Composable
fun VibraScopeRoot(
    context: Context,
    audioRepo: AudioRepository,
    sensorRepo: SensorRepository,
    onRequestMicPermission: () -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val audioConfig by audioRepo.config.collectAsState()
    val sensorConfig by sensorRepo.config.collectAsState()
    val impactHistory by sensorRepo.impactRecords.collectAsState()

    var selectedTab by remember { mutableStateOf(InstrumentTab.VIBRO) }
    var isFrozen by remember { mutableStateOf(false) }
    var isResumed by remember { mutableStateOf(false) }
    var showSensorInfo by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var pendingExportContent by remember { mutableStateOf<String?>(null) }
    var frameTick by remember { mutableLongStateOf(0L) }

    // Preallocated zero-allocation backing arrays (reused across all frames).
    val vibroMagDb = remember { FloatArray(NativeDspBridge.VIBRO_MAX_BINS) { -100f } }
    val vibroWave = remember { FloatArray(NativeDspBridge.VIBRO_WAVE_SAMPLES) }
    val vibroTelemetry = remember { FloatArray(NativeDspBridge.VIBRO_TELEMETRY_SIZE) }
    val audioMagDb = remember { FloatArray(NativeDspBridge.AUDIO_MAX_BINS) { -100f } }
    val audioPeakHold = remember { FloatArray(NativeDspBridge.AUDIO_MAX_BINS) { -100f } }
    val audioOctave = remember { FloatArray(NativeDspBridge.AUDIO_OCTAVE_BANDS) { -100f } }
    val audioWave = remember { FloatArray(NativeDspBridge.AUDIO_WAVE_SAMPLES) }
    val audioTelemetry = remember { FloatArray(NativeDspBridge.AUDIO_TELEMETRY_SIZE) }
    val magTrace = remember { FloatArray(NativeDspBridge.MAG_TRACE_SIZE) }
    val magFftDb = remember { FloatArray(NativeDspBridge.MAG_FFT_BINS) { -80f } }
    val magTelemetry = remember { FloatArray(NativeDspBridge.MAG_TELEMETRY_SIZE) }
    val impactWave = remember { FloatArray(NativeDspBridge.IMPACT_OUT_SIZE) { 1f } }
    val impactTelemetry = remember { FloatArray(NativeDspBridge.IMPACT_TELEMETRY_SIZE) }

    // Single reusable Bitmap per waterfall instrument (zero per-frame bitmap allocations).
    val vibroWaterfall = remember { WaterfallSurfaceState(width = 256, height = 128) }
    val audioWaterfall = remember { WaterfallSurfaceState(width = 256, height = 128) }

    val writeExportUri: (android.net.Uri?) -> Unit = { uri ->
        val content = pendingExportContent
        pendingExportContent = null
        if (uri != null && content != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { os ->
                    os.write(content.toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                Toast.makeText(context, "Export saved locally", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, "Export failed: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val exportCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv"),
        onResult = writeExportUri
    )
    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
        onResult = writeExportUri
    )

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isResumed = true
                    sensorRepo.start()
                    if (selectedTab == InstrumentTab.ACOUSTIC && audioRepo.config.value.hasMicPermission) {
                        audioRepo.startInputIfPermitted()
                    }
                }
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP -> {
                    isResumed = false
                    audioRepo.stopAll()
                    sensorRepo.stop()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            audioRepo.stopAll()
            sensorRepo.stop()
            vibroWaterfall.bitmap.recycle()
            audioWaterfall.bitmap.recycle()
        }
    }

    LaunchedEffect(selectedTab, audioConfig.hasMicPermission, isResumed) {
        if (!isResumed) return@LaunchedEffect
        if (selectedTab == InstrumentTab.ACOUSTIC && audioConfig.hasMicPermission) {
            audioRepo.startInputIfPermitted()
        } else {
            audioRepo.stopAll()
        }
    }

    LaunchedEffect(isResumed, selectedTab, isFrozen) {
        var counter = 0L
        while (isResumed && !isFrozen) {
            withFrameNanos { frameNanos ->
                val nowMs = frameNanos / 1_000_000L
                when (selectedTab) {
                    InstrumentTab.VIBRO -> {
                        sensorRepo.computeVibroFrame()
                        copyFromDirect(sensorRepo.vibroTelemetryBuffer, vibroTelemetry)
                        val bins = vibroTelemetry[14].toInt().coerceIn(2, vibroMagDb.size)
                        copyFromDirect(sensorRepo.vibroMagDbBuffer, vibroMagDb, bins)
                        copyFromDirect(sensorRepo.vibroWaveBuffer, vibroWave)
                        if (sensorConfig.vibroWaterfall && (counter % 2L == 0L)) {
                            vibroWaterfall.pushRowLinear(vibroMagDb, bins, -80f, 15f)
                        }
                    }
                    InstrumentTab.ACOUSTIC -> {
                        audioRepo.computeFrame()
                        copyFromDirect(audioRepo.telemetryBuffer, audioTelemetry)
                        val bins = audioTelemetry[7].toInt().coerceIn(2, audioMagDb.size)
                        val sr = audioTelemetry[0].coerceAtLeast(8000f)
                        val fftSize = audioTelemetry[8].toInt().coerceAtLeast(256)
                        copyFromDirect(audioRepo.magDbBuffer, audioMagDb, bins)
                        copyFromDirect(audioRepo.peakHoldBuffer, audioPeakHold, bins)
                        copyFromDirect(audioRepo.octaveBuffer, audioOctave)
                        if (audioConfig.showScope) {
                            copyFromDirect(audioRepo.waveBuffer, audioWave)
                        }
                        if (audioConfig.showWaterfall && !audioConfig.showScope && (counter % 2L == 0L)) {
                            audioWaterfall.pushRowLog(
                                magDb = audioMagDb,
                                binCount = bins,
                                sampleRateHz = sr,
                                fftSize = fftSize,
                                minHz = 20f,
                                maxHz = 20000f,
                                minDb = -96f,
                                maxDb = 0f
                            )
                        }
                    }
                    InstrumentTab.FLUX -> {
                        sensorRepo.updateMagFrame(nowMs)
                        copyFromDirect(sensorRepo.magTelemetryBuffer, magTelemetry)
                        copyFromDirect(sensorRepo.magTraceBuffer, magTrace)
                        copyFromDirect(sensorRepo.magFftBuffer, magFftDb)
                    }
                    InstrumentTab.IMPACT -> {
                        sensorRepo.updateImpactFrame(nowMs)
                        copyFromDirect(sensorRepo.impactTelemetryBuffer, impactTelemetry)
                        copyFromDirect(sensorRepo.impactWaveBuffer, impactWave)
                    }
                }
                counter++
                frameTick = counter
            }
        }
    }

    val liveHzText = when (selectedTab) {
        InstrumentTab.VIBRO -> when {
            !sensorConfig.hasAccel -> "NO ACCELEROMETER"
            vibroTelemetry[0] > 0.5f -> String.format(Locale.US, "ACCEL %.1f Hz · %s", vibroTelemetry[0], sensorConfig.vibroAxis.label)
            else -> "ACCEL WAITING"
        }
        InstrumentTab.ACOUSTIC -> when {
            !audioConfig.hasMicPermission -> "MIC PERM NEEDED"
            audioTelemetry[10] > 0.5f && audioTelemetry[0] > 1000f -> String.format(
                Locale.US, "AAUDIO %.0f Hz · %s", audioTelemetry[0], if (audioConfig.rawMicPreset) "RAW" else "MIC"
            )
            audioConfig.isMicRunning -> "AAUDIO WARMING UP"
            else -> "AAUDIO STOPPED"
        }
        InstrumentTab.FLUX -> when {
            !sensorConfig.hasMag -> "NO MAGNETOMETER"
            magTelemetry[0] > 0.5f -> String.format(Locale.US, "MAG %.1f Hz · #%d", magTelemetry[0], magTelemetry[18].toLong())
            else -> "MAG WAITING"
        }
        InstrumentTab.IMPACT -> when {
            !sensorConfig.hasAccel -> "NO ACCELEROMETER"
            impactTelemetry[0] > 0.5f -> String.format(Locale.US, "ACCEL %.1f Hz · %.1fG TRIG", impactTelemetry[0], sensorConfig.impactThresholdG)
            else -> "ACCEL WAITING"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VsColors.OledBlack)
            .safeDrawingPadding()
    ) {
        TopStatusStrip(
            title = selectedTab.title,
            liveHzText = if (isFrozen) "$liveHzText · HELD" else liveHzText,
            isFrozen = isFrozen,
            onToggleFreeze = { isFrozen = !isFrozen },
            onExport = { showExportDialog = true },
            onShowSensorInfo = { showSensorInfo = true }
        )

        Box(modifier = Modifier.weight(1f)) {
            when (selectedTab) {
                InstrumentTab.VIBRO -> VibroRpmScreen(
                    config = sensorConfig,
                    magDb = vibroMagDb,
                    waveSamples = vibroWave,
                    telemetry = vibroTelemetry,
                    waterfallState = vibroWaterfall,
                    frameTick = frameTick,
                    onSelectAxis = { sensorRepo.setVibroAxis(it) },
                    onToggleGravityRemoval = { sensorRepo.setGravityRemoval(it) },
                    onSelectFftSize = { sensorRepo.setVibroFftSize(it) },
                    onSelectWindow = { sensorRepo.setVibroWindow(it) },
                    onSelectSmoothing = { sensorRepo.setVibroSmoothing(it) },
                    onSelectMinFreqHz = { sensorRepo.setVibroMinFreqHz(it) },
                    onToggleWaterfall = { sensorRepo.setVibroWaterfall(it) }
                )
                InstrumentTab.ACOUSTIC -> AcousticRtaScreen(
                    config = audioConfig,
                    magDb = audioMagDb,
                    peakHoldDb = audioPeakHold,
                    octaveDb = audioOctave,
                    waveSamples = audioWave,
                    telemetry = audioTelemetry,
                    waterfallState = audioWaterfall,
                    frameTick = frameTick,
                    onRequestMicPermission = onRequestMicPermission,
                    onSelectWeighting = { audioRepo.setWeightingMode(it) },
                    onSelectFftSize = { audioRepo.setFftSize(it) },
                    onSelectWindow = { audioRepo.setWindow(it) },
                    onSelectSmoothing = { audioRepo.setSmoothingMode(it) },
                    onSelectPeakHold = { audioRepo.setPeakHoldMode(it) },
                    onResetPeakHold = { audioRepo.resetPeakHold() },
                    onResetLeq = { audioRepo.resetLeq() },
                    onToggleOctaveBars = { audioRepo.setShowOctaveBars(it) },
                    onToggleWaterfall = { audioRepo.setShowWaterfall(it) },
                    onToggleScope = { audioRepo.setShowScope(it) },
                    onToggleRawMic = { audioRepo.setRawMicPreset(it) },
                    onSetSplOffset = { audioRepo.setSplOffsetDb(it) },
                    onSetGenMode = { audioRepo.setGeneratorMode(it) },
                    onSetGenFreq = { audioRepo.setGeneratorFreq(it) },
                    onSetGenSweepRange = { s, e, d -> audioRepo.setGeneratorSweepRange(s, e, d) },
                    onSetGenGain = { audioRepo.setGeneratorGain(it) }
                )
                InstrumentTab.FLUX -> FluxScannerScreen(
                    config = sensorConfig,
                    trace = magTrace,
                    magFftDb = magFftDb,
                    telemetry = magTelemetry,
                    frameTick = frameTick,
                    onTare = { sensorRepo.tareMagnetometer() },
                    onClearTare = { sensorRepo.clearMagnetometerTare() },
                    onResetPeakHold = { sensorRepo.resetMagPeakHold() },
                    onToggleSpectrum = { sensorRepo.setFluxShowSpectrum(it) },
                    onToggleGeiger = { sensorRepo.setFluxGeigerHaptics(it) }
                )
                InstrumentTab.IMPACT -> ImpactTriggerScreen(
                    config = sensorConfig,
                    waveG = impactWave,
                    telemetry = impactTelemetry,
                    history = impactHistory,
                    frameTick = frameTick,
                    onSetThresholdG = { sensorRepo.setImpactThresholdG(it) },
                    onToggleAutoRearm = { sensorRepo.setImpactAutoRearm(it) },
                    onToggleArm = { sensorRepo.setImpactArmed(it) },
                    onRearm = { sensorRepo.rearmImpact() },
                    onClearHistory = { sensorRepo.clearImpactHistory() }
                )
            }
        }

        InstrumentBottomRail(
            selectedTab = selectedTab,
            onSelectTab = {
                selectedTab = it
                isFrozen = false
            }
        )
    }

    if (showSensorInfo) {
        SensorInfoSheet(
            sensors = sensorRepo.getHardwareInfoList(),
            audioSampleRateHz = audioTelemetry[0],
            audioRunning = audioTelemetry[10] > 0.5f,
            onDismiss = { showSensorInfo = false }
        )
    }

    if (showExportDialog) {
        ExportFormatDialog(
            instrumentLabel = selectedTab.title,
            onSelect = { format ->
                showExportDialog = false
                val ts = System.currentTimeMillis()
                val fileName = "vibrascope_${selectedTab.shortLabel.lowercase(Locale.US)}_$ts.${format.extension}"
                val payload = when (selectedTab) {
                    InstrumentTab.VIBRO -> {
                        val fs = vibroTelemetry[0]
                        val fftSize = vibroTelemetry[15].toInt().coerceAtLeast(256)
                        val bins = vibroTelemetry[14].toInt().coerceIn(2, vibroMagDb.size)
                        if (format == ExportFormat.CSV) {
                            DataExporter.formatSpectrumCsv("vibro_rpm", fs, fftSize, vibroMagDb, bins, "dB")
                        } else {
                            DataExporter.formatSpectrumJson(
                                "vibro_rpm", fs, fftSize, vibroMagDb, bins, vibroTelemetry[1],
                                mapOf(
                                    "rpm" to vibroTelemetry[3],
                                    "rmsMps2" to vibroTelemetry[11],
                                    "rmsG" to vibroTelemetry[12],
                                    "velocityMmS" to vibroTelemetry[16],
                                    "isoZone" to vibroTelemetry[17],
                                    "crestFactor" to vibroTelemetry[18],
                                    "excessKurtosis" to vibroTelemetry[19],
                                    "peakToPeakG" to vibroTelemetry[20],
                                    "snrDb" to vibroTelemetry[21],
                                    "thdPercent" to vibroTelemetry[22]
                                )
                            )
                        }
                    }
                    InstrumentTab.ACOUSTIC -> {
                        val sr = audioTelemetry[0]
                        val fftSize = audioTelemetry[8].toInt().coerceAtLeast(256)
                        val bins = audioTelemetry[7].toInt().coerceIn(2, audioMagDb.size)
                        if (format == ExportFormat.CSV) {
                            DataExporter.formatSpectrumCsv("acoustic_rta", sr, fftSize, audioMagDb, bins, "dBFS")
                        } else {
                            DataExporter.formatSpectrumJson(
                                "acoustic_rta", sr, fftSize, audioMagDb, bins, audioTelemetry[5],
                                mapOf(
                                    "splDb" to audioTelemetry[2],
                                    "dbfs" to audioTelemetry[1],
                                    "dbaFast" to audioTelemetry[12],
                                    "dbcFast" to audioTelemetry[13],
                                    "dbzFast" to audioTelemetry[14],
                                    "slowSpl" to audioTelemetry[15],
                                    "leqSpl" to audioTelemetry[16],
                                    "crestFactorDb" to audioTelemetry[17],
                                    "thdPercent" to audioTelemetry[18],
                                    "snrDb" to audioTelemetry[19],
                                    "splOffsetDb" to audioConfig.splOffsetDb
                                )
                            )
                        }
                    }
                    InstrumentTab.FLUX -> {
                        if (format == ExportFormat.CSV) {
                            DataExporter.formatFluxCsv(
                                magTelemetry[0], magTelemetry[1], magTelemetry[2], magTelemetry[3],
                                magTelemetry[4], magTelemetry[5], magTelemetry[6], magTrace
                            )
                        } else {
                            DataExporter.formatFluxJson(
                                magTelemetry[0], magTelemetry[1], magTelemetry[2], magTelemetry[3],
                                magTelemetry[4], magTelemetry[5], magTelemetry[6], magTrace
                            )
                        }
                    }
                    InstrumentTab.IMPACT -> {
                        val trigNormX = impactTelemetry[11].coerceIn(0.01f, 0.99f)
                        val impGms = impactTelemetry[12]
                        val dVMps = impactTelemetry[13]
                        val sat = impactTelemetry[15] > 0.5f
                        if (format == ExportFormat.CSV) {
                            DataExporter.formatImpactCsv(
                                impactTelemetry[7], impactTelemetry[4], impactTelemetry[5],
                                impactTelemetry[6], impactTelemetry[3], impactWave,
                                trigNormX, impGms, dVMps, sat
                            )
                        } else {
                            DataExporter.formatImpactJson(
                                impactTelemetry[7], impactTelemetry[4], impactTelemetry[5],
                                impactTelemetry[6], impactTelemetry[3], impactWave, impactHistory,
                                trigNormX, impGms, dVMps, sat
                            )
                        }
                    }
                }
                pendingExportContent = payload
                if (format == ExportFormat.CSV) {
                    exportCsvLauncher.launch(fileName)
                } else {
                    exportJsonLauncher.launch(fileName)
                }
            },
            onDismiss = { showExportDialog = false }
        )
    }
}
