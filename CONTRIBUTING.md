# Contributing to VibraScope

Thank you for your interest in contributing to **VibraScope**, created by **Dadireddy Gnaneshwar Reddy (GD)**.

## Core Engineering Rules

Please keep these invariants intact in every pull request:

1. **Strictly Offline:** Do **not** add `android.permission.INTERNET`, analytics SDKs, cloud dependencies, or network code.
2. **Zero-Allocation Real-Time Loops:** Do not allocate heap memory (`new`, `malloc`, Kotlin `List`, `FloatArray`, `Path`, `Paint`, `Bitmap`) inside audio callbacks, sensor callbacks, or Compose `Canvas` `onDraw` blocks. Preallocate and reuse buffers.
3. **Zero Warnings in Native C++20:** All native code must compile cleanly with `-std=c++20 -O3 -Wall -Wextra -Werror`.
4. **Minimal APK Footprint:** Avoid heavy third-party charting, DSP, or icon libraries (such as `material-icons-extended`). Keep the release APK well under 8 MB.
5. **Lifecycle Safety:** Stop `AAudio` streams and unregister `SensorManager` listeners in `ON_PAUSE` / `ON_STOP`.

## Local Verification Checklist

Before opening a pull request, run:

```bash
# 1. Native C++20 DSP host tests
g++ -std=c++20 -O3 -Wall -Wextra -Werror \
  -Iapp/src/main/cpp \
  tests/native/test_dsp.cpp \
  app/src/main/cpp/fft_engine.cpp \
  app/src/main/cpp/sensor_dsp.cpp \
  -o tests/native/test_dsp -lm && ./tests/native/test_dsp

# 2. JVM unit tests
./gradlew testDebugUnitTest --no-daemon

# 3. Debug APK build (arm64-v8a)
CMAKE_BUILD_PARALLEL_LEVEL=2 ./gradlew assembleDebug --no-daemon
```

## Pull Request Process

- Fork the repository and create a feature branch from `main`.
- Keep changes focused and small; include tests for any DSP, exporter, or state logic changes.
- Verify no build artifacts, `local.properties`, APKs, or keystores are staged.
- Note whether you tested on a physical Android device (and include model/Android version if relevant).
