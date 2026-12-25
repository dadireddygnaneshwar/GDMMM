# Changelog

All notable changes to **VibraScope** are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.2.0] - 2026-12-25

Real-device physics accuracy & honest telemetry overhaul (especially **Flux & AC Scanner**) by **Dadireddy Gnaneshwar Reddy (GD)**.

### Fixed & Improved
- **Rotation-Invariant Flux Scanner (`sensor_dsp`, `FluxScannerScreen`, `SensorRepository`):**
  - Replaced 3D vector subtraction anomaly readout with **rotation-invariant signed scalar delta `Δ|B| = |B| − |B_tare|`** so tilting or rotating the phone in Earth's constant ~42–50 µT field stays near `0.0 µT` instead of triggering fake 40–90 µT red alerts.
  - Replaced vector fluctuation RMS with **rotation-invariant scalar fluctuation RMS (`|B|`)** so tilting no longer fakes `STRONG AC` alerts.
  - Fixed untared Earth ambient field coloring (normal cyan instead of amber alert at `25 µT`); anomalies trigger amber/red only on **`|Δ|B|| >= 10 / 50 µT` when tared**.
  - Kept true **3-axis vector PSD** for stationary AC frequency detection (immune to rectification doubling) and exposed stationary `3DΔ` alongside `BASE`, `PK|Δ|`, and live hardware event counter (`#events`).
  - Auto-ranged rolling flux trace using **only valid live samples** (ignoring startup zeros), centered symmetrically (`±span`) when tared, and fixed Geiger haptics to pulse only when **tared** using `|scalarDelta|` (both magnetic poles).
  - Updated MEMS magnetometer bandwidth note to honestly explain that `< 102 Hz` phone sensors reliably detect magnets, steel, speakers, motors, and DC fields (while 50 Hz AC mains is attenuated/aliased).
- **Real Numeric Axis Labels on All Instruments (`InstrumentWidgets`, all 4 screens):**
  - Added reusable zero-allocation `YAxisColumn` / `XAxisLabelsRow` ticks outside `Canvas` `onDraw`, including exact log-spaced gridline labels (`20 Hz`, `112`, `632`, `3.6k`, `20k Hz`) on Acoustic RTA.
- **Acoustic RTA Mic Preset & Auto-Gain Scope (`audio_engine`, `AudioRepository`, `AcousticRtaScreen`):**
  - Defaulted `AAudio` input preset to **`VOICE_RECOGNITION`** (normal gain, `GENERIC` fallback) with a live **`MIC` / `RAW`** (`UNPROCESSED`) toggle chip because `UNPROCESSED` is heavily attenuated/muted on many phones.
  - Added `AAudioStream_getState` health check in `computeAudioFrame()` to catch silent OS stream disconnects.
  - Added discrete auto-ranging (`±0.05` to `±1.00`) to the PCM time-domain waveform oscilloscope so quiet speech and tones are clearly visible.
- **Impact Trigger Live Rolling Preview (`sensor_dsp`, `ImpactTriggerScreen`):**
  - Streams a real **live rolling ~2 s G-force preview** while `ARMED` (before any shock hits), showing exact `-2.0s / -1.0s / NOW` and `0..maxG` axes, live hardware `#events`, and switching cleanly to `CAPTURED SHOCK (-preMs / TRIG 0 / +postMs)` once frozen.
- **Vibro RPM Hand-Wobble Rejection & Live Waveform (`fft_engine`, `sensor_dsp`, `VibroRpmScreen`):**
  - Fixed `findPeakParabolic()` to require a **true local maximum** inside `[minBin, maxBin]` so sub-cutoff skirts (like hand wobble) never report false edge-bin RPM peaks.
  - Added **`MIN 5Hz` / `MIN 2Hz`** search floor toggle (default `5 Hz` = 300 RPM) and a live auto-ranged **`WAVE`** accelerometer oscilloscope toggle.

## [1.1.1] - 2026-12-25

Forensic accuracy & zero-fake-readings audit across native C++20 DSP and Compose UI by **Dadireddy Gnaneshwar Reddy (GD)**.

### Fixed
- **Rectification-Free 3-Axis Magnetometer PSD (`sensor_dsp.cpp`):** Replaced scalar magnitude FFT with true rotation-invariant 3-axis vector PSD (`|FFT(dx)|² + |FFT(dy)|² + |FFT(dz)|²`) and true vector AC RMS, eliminating full-wave rectification frequency doubling when tared at zero.
- **Immediate Tare Reset (`sensor_dsp.cpp`):** Reset ring buffer and peak delta hold atomically inside `onMagSample()` at the exact tare instant so pre-tare Earth field never leaks into peak readings.
- **Exact Audio Crest Factor & Unweighted THD (`audio_engine.cpp`):** Scanned `blockPeak` across the exact same `n`-sample window as `blockRmsZ` (fixing mismatch at `4096`/`8192` FFT sizes), and ran `analyzeHarmonics()` on the unweighted `raw_mag_db_` spectrum so A/C display weighting never distorts THD% or SNR.
- **Zero Fake Placeholder Readings (Native & UI):**
  - Removed fake `100 Hz` accel rate init, fake `1.0 G` live init, fake `48000 Hz` mic fallback in `SensorInfoSheet`, and hardcoded `48 µT` Earth baseline in `FluxScannerScreen`.
  - Every screen displays `---` / `WAIT` / `NO ACCEL` / `NO MAG` / `STANDBY` until real hardware samples arrive, and explicitly lists absent sensors as `Not present on device`.
  - Added persisted `isSplCalibrated` tracking (`EST` uncalibrated vs `CAL` calibrated badge).
- **Hardware-Accurate Impact Trigger (`SensorRepository.kt`, `ImpactTriggerScreen.kt`):** Clamped threshold slider to the device's real `Sensor.maximumRange` in G so users cannot set an unreachable threshold on 8 G phones.
- **Undiluted Warmup RMS & AC Velocity (`sensor_dsp.cpp`):** Computed Vibro RMS strictly over real received samples (no zero-padding dilution) and stripped block DC mean before ISO 20816-3 velocity integration even in `RAW DC` mode.

## [1.1.0] - 2026-12-24

Real-world metrology & diagnostic accuracy upgrade across every module by **Dadireddy Gnaneshwar Reddy (GD)**.

### Added & Fixed
- **FFT & Acoustic Metrology (`fft_engine`, `audio_engine`):**
  - Exact **Equivalent Noise Bandwidth (`ENBW`)** computation and Parseval correction for 1/3-octave broadband energy summation across Hann (`1.501`), Blackman-Harris (`2.006`), and Flat-Top (`3.774`) windows.
  - Continuous-stream **DC-blocking + IEC 61672 A-weighting & C-weighting** filters (eliminates per-frame filter reset ring-down at low frequencies).
  - Parallel **`dBA` / `dBC` / `dBZ`** Fast (`125 ms`), Slow (`1000 ms`), and continuous energy-averaged **`Leq`** SPL readouts with reset.
  - **THD (%)**, **Noise Floor**, **Peak SNR (dB)**, **Crest Factor (dB)**, **Musical Note + cents** readout (`MusicalNoteHelper`), and spectral smoothing (`RAW`/`MED`/`SLOW`).
  - Selectable RTA FFT size (`1024`–`8192`), window, **Time-Domain Waveform Scope** toggle, tone presets (`100`, `440`, `1k`, `10k`), and log sweep range/duration controls.
- **Vibration Diagnostics (`sensor_dsp`, `VibroRpmScreen`):**
  - **Outlier-resistant trimmed-mean `RateEstimator`** (16-sample ring dropping min/max outliers) so scheduler hiccups never warp FFT bins.
  - Real per-device **3D Magnitude gravity removal** (`grav_mag_` low-pass estimator instead of subtracting hardcoded `9.80665`).
  - **ISO 20816-3 RMS Vibration Velocity (`mm/s`)** via Parseval frequency-domain integration (`V(f) = A(f)/(2πf)`) with Zone A/B/C/D severity badge.
  - Time-domain **Crest Factor**, **Excess Kurtosis** (bearing impulse indicator), **Peak-to-Peak (`g`)**, **SNR guard** (10 dB minimum before fault flags), and **50/60 Hz mains-hum badge**.
- **Magnetometer / Flux Scanner (`sensor_dsp`, `FluxScannerScreen`):**
  - Real **256-pt magnetic FFT** view (`TRACE`/`FFT` toggle), dominant AC frequency readout, **Peak Delta `µT` Hold** + reset, magnetic **Inclination (°)**, and **50/60 Hz Nyquist aliasing status**.
- **Impact Trigger Scope (`sensor_dsp`, `ImpactTriggerScreen`):**
  - Exact dynamic **`triggerMarkerNormX`** from the real trigger timestamp (fixes hardcoded `0.25f`).
  - Trapezoidal **Impulse (`G·ms`)**, **Delta-V (`m/s`)**, effective **Capture Rate (`Hz`)**, and **Sensor Saturation (`CLIPPED!`)** detection against real `Sensor.maximumRange`.

## [1.0.0] - 2026-12-24

Initial public release of **VibraScope** by **Dadireddy Gnaneshwar Reddy (GD)**.

### Added
- **Native C++20 DSP Core (`app/src/main/cpp/`):**
  - Lock-free cache-line-aligned SPSC atomic ring buffer (`ring_buffer.hpp`).
  - Self-contained in-place Radix-2 Cooley-Tukey FFT (`256`–`8192` pts) with Hann, Blackman-Harris, and Flat-Top window LUTs.
  - Parabolic sub-bin frequency interpolation (5-point quadratic regression for Flat-Top) and `2×`/`3×`/`4×` harmonic fault detection.
  - 2nd-order Biquad filters and bilinear-transformed IEC 61672 A-weighting cascade.
  - Direct `AAudio` 48 kHz mono float32 low-latency capture & signal generator (Sine, Log Sweep, Voss-McCartney Pink Noise with soft limiter).
  - Empirical `event.timestamp` sample rate tracking, gravity removal, magnetometer tare + AC variance, and 500 ms pre / 1500 ms post circular impact trigger buffer.
  - Zero-copy `NewDirectByteBuffer` JNI bridge (`NativeDspBridge`).
- **Four Diagnostic Modules (Jetpack Compose, Material 3, OLED HUD):**
  - **Vibro & RPM Lab:** axis selector, gravity DC removal, RPM tachometer, harmonic markers, RMS acceleration, and reusable ring-row spectrogram waterfall.
  - **Acoustic RTA & Sweep Lab:** log-frequency RTA (`20 Hz – 20 kHz`), 30-band ISO 1/3-octave overlay, Peak Hold (Off / Decay / Infinite), calibratable SPL meter (A/Z-weighted), waterfall, and collapsible signal generator.
  - **Flux & AC Scanner:** 3-axis `µT` readout, tare/zero baseline, AC variance indicator, rolling oscilloscope trace, and optional Geiger-click haptic feedback.
  - **Impact & Peak-G Trigger Scope:** configurable threshold (`1.5 G – 16 G`), Single-Shot / Auto-Rearm modes, Peak G / Duration / Peak Jerk telemetry, crosshair cursor, and last-10 capture history.
- **Shared Utilities & Safety:**
  - Freeze/Hold & touch-drag measurement crosshair on every instrument.
  - Hardware Sensor Diagnostics info sheet with live measured Hz.
  - Local `.csv` / `.json` export via Android Storage Access Framework (`CreateDocument`).
  - Strictly offline manifest (`RECORD_AUDIO`, `HIGH_SAMPLING_RATE_SENSORS`, `VIBRATE` only — no `INTERNET`).
  - Automatic shutdown of `AAudio` streams and `SensorManager` listeners on `ON_PAUSE` / `ON_STOP`.
- **Verification & CI:**
  - Standalone host C++20 DSP unit tests (`tests/native/test_dsp.cpp`).
  - JVM unit tests (`DataExporterTest`, `CalibrationStoreTest`).
  - GitHub Actions CI workflow (`.github/workflows/ci.yml`).
  - R8 full-mode shrunk release build (`1.81 MiB`, `arm64-v8a` + `armeabi-v7a`).
