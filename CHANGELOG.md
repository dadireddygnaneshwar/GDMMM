# Changelog

All notable changes to **VibraScope** are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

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
