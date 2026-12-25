# VibraScope

[![CI](https://github.com/dadireddygnaneshwar/GDMMM/actions/workflows/ci.yml/badge.svg)](https://github.com/dadireddygnaneshwar/GDMMM/actions/workflows/ci.yml)
![Platform](https://img.shields.io/badge/Android-10%2B%20(API%2029%E2%80%9335)-00E5FF?style=flat-square&labelColor=11161D)
![Release APK](https://img.shields.io/badge/Release%20APK-1.98%20MiB-00E676?style=flat-square&labelColor=11161D)
![Offline](https://img.shields.io/badge/Network-100%25%20Offline-FFB300?style=flat-square&labelColor=11161D)
![License](https://img.shields.io/badge/License-BSD%203--Clause-8C99AA?style=flat-square&labelColor=11161D)

**Pocket Acoustic & Vibration Diagnostics Lab** — a 100% offline Android engineering instrument built with **Kotlin**, **Jetpack Compose (Material 3)**, and a self-contained **C++20 NDK DSP core** (`AAudio` + in-place Radix-2 Cooley-Tukey FFT).

Created by **Dadireddy Gnaneshwar Reddy (GD)** ([@dadireddygnaneshwar](https://github.com/dadireddygnaneshwar)).

Turns an Android device's accelerometer, gyroscope, magnetometer, and microphone into a real-time mechanical and acoustic diagnostics lab with **zero network permissions**, **zero third-party charting/DSP bloat**, and **zero heap allocations inside real-time audio, sensor, and Canvas draw loops**.

> **Downloads:** Permanently signed APKs (`VibraScope-v1.2.0-release.apk`, ~2.0 MB) and `SHA256SUMS.txt` are available on the [Releases page](https://github.com/dadireddygnaneshwar/GDMMM/releases/latest).
>
> **How to Use & Tutorials:** Read the full step-by-step engineering manual, real-world test tutorials, and troubleshooting FAQ in **[docs/GUIDE.md](docs/GUIDE.md)**.

---

## Highlights & Engineering Specs

| Metric | Value |
| --- | --- |
| **Platform** | Android 10+ (`minSdk = 29`, `targetSdk = 35`) |
| **Stack** | Kotlin 2.0 · Jetpack Compose (Material 3) · C++20 NDK / CMake 3.22+ |
| **Release APK Size** | **1.98 MiB** (`2,075,827` bytes unsigned / ~2.0 MB signed, R8 full mode, shrunk resources, `arm64-v8a` + `armeabi-v7a`) |
| **Native DSP Library** | `122 KB` (`arm64-v8a`) / `89 KB` (`armeabi-v7a`) uncompressed — zero external submodules |
| **Page Alignment** | 16 KB aligned (`zipalign -P 16 4`, Android 15/16 ready) |
| **Network Access** | **Strictly offline** — no `android.permission.INTERNET` |
| **Declared Permissions** | `RECORD_AUDIO`, `HIGH_SAMPLING_RATE_SENSORS`, `VIBRATE` |
| **Real-Time Memory** | Preallocated direct `ByteBuffer` IPC + reusable `Path` / `Paint` / `Bitmap` draw surfaces |
| **Background Battery** | All `AAudio` streams & `SensorManager` listeners stop immediately in `ON_PAUSE` / `ON_STOP` |

---

## Diagnostic Modules

1. **Vibro & RPM Lab**
   - Axis selector (`X`, `Y`, `Z`, `3D` magnitude) with toggleable gravity DC removal and **`MIN 5Hz` / `MIN 2Hz`** hand-wobble floor.
   - Live FFT spectrum (`256`–`2048` pts, Hann / Blackman-Harris / Flat-Top windows) with **parabolic sub-bin peak interpolation**, local-maximum skirt rejection, and numeric X/Y axis labels.
   - Real-time **RPM Tachometer** (`f₀ × 60`), `1×` / `2×` / `3×` harmonic markers, **ISO 20816-3 velocity (`mm/s`, Zone A–D)**, Crest Factor, Excess Kurtosis, `50/60 Hz` mains badge, and RMS acceleration (`m/s²` & `g`).
   - Toggleable live auto-ranged **`WAVE`** accelerometer oscilloscope and scrolling **Spectrogram Waterfall** (`Bitmap` ring buffer).

2. **Acoustic RTA & Sweep Lab**
   - Direct **`AAudio`** 48 kHz mono float32 low-latency input with **`MIC` (normal gain) / `RAW` (`UNPROCESSED`)** toggle and stream health monitoring.
   - Log-frequency FFT spectrum (`20 Hz`, `112`, `632`, `3.6k`, `20k Hz` exact gridline labels) with toggleable **1/3-octave ISO bar overlay** (30 bands), **Peak Hold** (Off / Decay / Infinite), auto-ranged **`SCOPE`**, and waterfall mode.
   - Live **SPL meter** (`dBA` / `dBC` / `dBZ` Fast, Slow, `Leq`) with user-calibratable offset (`EST` vs `CAL`), Musical Note + cents, unweighted **THD%**, and Crest Factor (dB).
   - Collapsible **Signal Generator** (`AAudio` output stream): pure **Sine** (`20 Hz – 20 kHz`), **Log Sweep**, and **Voss-McCartney Pink Noise** with smooth gain ramping and soft safety limiter (`-1.4 dBFS` cap).

3. **Flux & AC Scanner (Magnetometer)**
   - **Rotation-invariant signed scalar delta `Δ|B| = |B| − |B_tare|`** and **scalar fluctuation RMS**: rotating or tilting the phone in Earth's field stays near `0.0 µT` (no fake orientation anomalies!).
   - Untared ambient Earth field shown cleanly in normal cyan; anomalies trigger amber/red only when tared (`≥ 10 / 50 µT`). Includes live hardware `#events` counter, auto-ranged trace ignoring startup zeros, stationary `3DΔ` readout, and honest MEMS bandwidth note regarding 50 Hz AC mains.
   - True **3-axis vector PSD** (`TRACE`/`FFT` toggle, immune to rectification doubling) and optional **Geiger-click haptic feedback** (active when tared, both magnetic poles).

4. **Impact & Peak-G Trigger Scope**
   - Armable oscilloscope clamped strictly to real hardware `Sensor.maximumRange` (`1.5 G – 16 G`) with **Single-Shot Freeze** or **Auto-Rearm** modes.
   - **Live rolling ~2 s G-force preview** while `ARMED`, switching seamlessly to the captured **500 ms pre / 1500 ms post** shock waveform on trigger.
   - Computes **Peak G** (with **`CLIPPED!`** saturation detection), **Duration (ms)**, **Peak Jerk (`dG/dt`, G/s)**, **Impulse (`G·ms`)**, and **ΔV (`m/s`)**, with interactive `(t ms, G)` crosshair cursor, axis labels, and rolling log of the **last 10 captured impacts**.

### Shared Instrument Controls
- **Freeze / Hold** on every module + interactive touch-drag **measurement crosshair** on all spectra and scopes.
- **Hardware Sensor Diagnostics Info Sheet**: exact sensor names, vendors, max range, resolution, and live empirical sampling rate (Hz).
- **Zero-Permission Local Export**: one-tap `.csv` or `.json` export via Android Storage Access Framework (`ActivityResultContracts.CreateDocument`).

> Need step-by-step instructions? See **[docs/GUIDE.md](docs/GUIDE.md)** for full tutorials (measuring fan/motor RPM, calibrating SPL, testing speakers, finding magnets/studs, and capturing drop shocks).

---

## Architecture

```text
app/src/main/
├── cpp/
│   ├── CMakeLists.txt           # C++20, -O3, -Wall -Wextra -Werror, -fno-exceptions -fno-rtti
│   ├── ring_buffer.hpp          # Lock-free cache-line-aligned SPSC atomic ring buffer
│   ├── fft_engine.{hpp,cpp}     # Radix-2 FFT, window LUTs, parabolic peak, harmonics, Biquad, A-weighting
│   ├── audio_engine.{hpp,cpp}   # Direct AAudio capture & signal generator, 1/3-octave RTA, peak hold
│   ├── sensor_dsp.{hpp,cpp}     # Empirical Hz tracking, gravity filter, mag tare/AC, impact trigger buffer
│   └── jni_bridge.cpp           # Zero-copy NewDirectByteBuffer bridge to Kotlin
└── java/com/vibrascope/
    ├── MainActivity.kt
    ├── nativebridge/NativeDspBridge.kt
    ├── data/                    # Models, CalibrationStore, DataExporter, Audio/Sensor repositories
    └── ui/                      # OLED theme, zero-alloc Canvas widgets, 4 diagnostic screens, VibraScopeRoot
tests/native/
└── test_dsp.cpp                 # Standalone host C++20 DSP verification suite
```

---

## Building & Verification

### Prerequisites
- JDK 17 or 21
- Android SDK (`platforms;android-35`, `build-tools;35.0.0`)
- Android NDK `27.2.12479018` & CMake `3.22.1`
- `local.properties` containing `sdk.dir=/path/to/android-sdk`

The repository ships with RAM-safe defaults in `gradle.properties` (`-Xmx2048m`, `org.gradle.parallel=false`, `org.gradle.workers.max=2`, `org.gradle.caching=true`, `kotlin.daemon.jvmargs=-Xmx1024m`).

### 1. Native C++20 DSP Unit Tests (Host)
```bash
g++ -std=c++20 -O3 -Wall -Wextra -Werror \
  -Iapp/src/main/cpp \
  tests/native/test_dsp.cpp \
  app/src/main/cpp/fft_engine.cpp \
  app/src/main/cpp/sensor_dsp.cpp \
  -o tests/native/test_dsp -lm && ./tests/native/test_dsp
```
Verified accuracy on synthetic `123.4 Hz + 246.8 Hz` input:
- **Hann:** `123.4252 Hz` (error `0.0252 Hz`)
- **Blackman-Harris:** `123.4051 Hz` (error `0.0051 Hz`)
- **Flat-Top:** `123.5114 Hz` (error `0.1114 Hz`, amplitude `-1.94 dB` vs `-1.938 dB` theoretical)
- **A-weighting:** `31.5 Hz = -39.54 dB`, `1 kHz = 0.00 dB`, `4 kHz = +0.93 dB`

### 2. JVM Unit Tests
```bash
./gradlew testDebugUnitTest --no-daemon
```

### 3. Debug APK (`arm64-v8a`) & Device Install
```bash
CMAKE_BUILD_PARALLEL_LEVEL=2 ./gradlew assembleDebug --no-daemon
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### 4. Release APK (R8 Full Mode, `arm64-v8a` + `armeabi-v7a`)
```bash
CMAKE_BUILD_PARALLEL_LEVEL=2 ./gradlew assembleRelease --no-daemon
```
Output: `app/build/outputs/apk/release/app-release-unsigned.apk` (sign with `apksigner` and your keystore before installing on a device).

### 5. Verify No `INTERNET` Permission
```bash
$ANDROID_HOME/build-tools/35.0.0/aapt2 dump permissions \
  app/build/outputs/apk/release/app-release-unsigned.apk
```

---

## Documentation

- [Changelog](CHANGELOG.md)
- [Contributing Guide](CONTRIBUTING.md)
- [Security & Privacy Policy](SECURITY.md)

## Creator & License

Created by **Dadireddy Gnaneshwar Reddy (GD)** ([@dadireddygnaneshwar](https://github.com/dadireddygnaneshwar)).

Licensed under the [BSD 3-Clause License](LICENSE). Copyright (c) 2026, Dadireddy Gnaneshwar Reddy (GD).