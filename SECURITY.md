# Security & Privacy Policy

**VibraScope** (created by **Dadireddy Gnaneshwar Reddy (GD)**) is designed as a strictly offline, zero-telemetry Android instrument.

## Privacy Guarantees

- **No `INTERNET` permission:** The app cannot transmit audio, sensor readings, diagnostics, or metadata off the device.
- **No analytics, ads, or crash reporters:** Zero third-party tracking SDKs.
- **Explicit local exports only:** CSV/JSON files are written only when you tap Export and choose a destination via Android's Storage Access Framework.
- **Local preferences only:** Calibration values (SPL offset, weighting, gravity removal, trigger threshold) stay inside private `SharedPreferences` with `android:allowBackup="false"`.
- **Foreground-only hardware access:** Microphone (`AAudio`) and sensors are stopped immediately in `ON_PAUSE` / `ON_STOP`.

## Reporting a Vulnerability

If you discover a security or memory-safety issue (for example, in the JNI bridge, C++20 DSP buffers, or export formatting):

1. Please **do not** open a public issue with exploit details.
2. Report it privately through [GitHub Security Advisories](https://github.com/dadireddygnaneshwar/GDMMM/security/advisories/new) on this repository.
3. Include affected version/commit, steps to reproduce, and any relevant device/log details.
