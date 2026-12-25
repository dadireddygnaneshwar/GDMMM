# VibraScope — User Guide, Tutorials & How It Works

**Creator:** Dadireddy Gnaneshwar Reddy (GD) ([@dadireddygnaneshwar](https://github.com/dadireddygnaneshwar))  
**Applies to:** VibraScope `v1.2.0`+ (100% offline Android instrument)

---

## 1. How VibraScope Works (Zero Fake Readings)

VibraScope does **not** simulate, smooth over, or invent numbers. Every readout is computed directly from your phone's physical hardware sensors inside a self-contained **C++20 DSP engine** (`libvibrascope_dsp.so`):

- **Zero-copy pipeline:** Hardware sensor events (`SensorManager.SENSOR_DELAY_FASTEST`) and direct **`AAudio`** 48 kHz float32 microphone samples flow into lock-free ring buffers and native direct `ByteBuffer` memory. Compose draws directly from that memory with zero per-frame allocations.
- **Empirical sample rate:** Rather than assuming `100 Hz` or `400 Hz`, VibraScope measures your phone's real hardware sampling rate from `event.timestamp` nanoseconds (trimmed-mean estimator that rejects OS scheduler spikes). That keeps every FFT frequency bin and RPM reading mathematically accurate across different phones.
- **Honest waiting states:** Before real samples arrive—or if a sensor does not exist on your phone—screens display `---`, `WAIT`, `NO ACCEL`, `NO MAG`, or `STANDBY` instead of placeholder numbers.
- **100% offline & zero background drain:** There is no `INTERNET` permission. All microphone streams and sensor listeners shut down automatically when the app pauses or goes into the background (`ON_PAUSE` / `ON_STOP`).

---

## 2. Quick-Start Checklist (First Run)

1. Install the signed **`VibraScope-v1.2.0-release.apk`** from the [Releases page](https://github.com/dadireddygnaneshwar/GDMMM/releases/latest).
2. Tap **`INFO`** (top bar) to see your phone's **real detected hardware**:
   - Exact accelerometer chip name, vendor, max range (e.g., `±8 G` or `±16 G`), and live measured Hz.
   - Exact gyroscope and magnetometer chip names and live measured Hz.
   - Live `AAudio` microphone sample rate (when on the **Acoustic** tab).
3. On the **Acoustic** tab, tap **`GRANT`** when prompted for microphone permission.

---

## 3. Module 1 — Vibro & RPM Lab (Vibration Analyzer)

### What It Measures
Uses your phone's accelerometer (`TYPE_ACCELEROMETER_UNCALIBRATED` if available, else `TYPE_ACCELEROMETER`) to run a real-time FFT and mechanical diagnostics:

- **Primary RPM Tachometer (`f₀ × 60`):** Finds the strongest **true local maximum** above the search floor (`MIN 5Hz` = 300 RPM default, or `MIN 2Hz` = 120 RPM) with at least **10 dB SNR** above the noise floor, then uses parabolic sub-bin interpolation for accurate frequency & RPM.
- **Harmonic Fault Flags:** Compares `2×`, `3×`, and `4×` harmonics relative to `f₀`:
  - `UNBALANCE (1x)` — Dominant vibration at shaft speed (`f₀`).
  - `MISALIGN (2x)` — Strong `2×` harmonic.
  - `BEARING / 3x–4x` — Elevated higher-order harmonics.
- **ISO 20816-3 Velocity (`mm/s` RMS):** Integrates acceleration into velocity in the frequency domain (`V(f) = A(f) / (2πf)`) with ENBW window correction and displays Zone **A / B / C / D**.
- **Crest Factor & Excess Kurtosis:** Pure sine wave = Crest `1.41`, Kurtosis `-1.50`. Sharp metallic impacts/bearing knocks drive Crest `> 3.5` and Kurtosis `> +3.0`.
- **50/60 Hz Mains Badge:** Highlights when `f₀` sits directly on AC mains frequency (common on transformers, AC fans, and compressors).

### Tutorial: Measure a Motor, Fan, Pump, or Appliance
1. Place the phone **firmly against the vibrating casing** (flat side, rubber case removed if possible for high frequencies). Do **not** hold it loosely in mid-air or hand tremor will dominate.
2. Pick the axis pointing into the vibration:
   - **`Z`** for flat horizontal resting on top of a motor or washing machine.
   - **`X`** / **`Y`** for side-wall mounting.
   - **`3D`** if you want total magnitude regardless of phone orientation.
3. Keep **`-1g DC`** **ON** (removes gravity) and **`MIN 5Hz`** **ON** (prevents slow wobble from turning into fake RPM). Only tap **`MIN 2Hz`** if measuring very slow machinery (`120–300 RPM`).
4. Watch the spectrum (`0` to `Fs/2 Hz`):
   - Tap **`WAVE`** to inspect the live auto-ranged time-domain acceleration waveform (`m/s²`).
   - Tap **`WTRFL`** to see the scrolling spectrogram waterfall (bright horizontal lines reveal steady speeds; diagonal lines reveal spin-up / spin-down).
5. Drag your finger across the FFT graph to lock the **measurement crosshair** and read exact `(Hz, RPM, dB)`.
6. Tap **`HOLD`** to freeze the frame, then **`EXP`** to export `.csv` or `.json`.

### Choosing FFT Size & Window
- **FFT Size (`256`–`2048`):** Larger `N` gives sharper RPM resolution (e.g., at 400 Hz, `N=1024` = `0.39 Hz` bins ≈ `23 RPM` before interpolation) at the cost of slower response.
- **Window:** **`HANN`** (best general balance), **`BH`** (Blackman-Harris, lowest sidelobe leakage for weak harmonics next to a big peak), **`FLAT`** (Flat-Top, most accurate peak dB amplitude).

---

## 4. Module 2 — Acoustic RTA & Sweep Lab

### What It Measures
Captures live microphone audio via **`AAudio`** (48 kHz mono float32, low latency) through continuous IEC 61672 filtering:

- **SPL Meter (`dBA` / `dBC` / `dBZ`):** Parallel Fast (`125 ms`), Slow (`1000 ms`), and continuous energy-averaged **`Leq`** readouts. Tap **`RST Leq`** to start a fresh timed average.
- **Log-Frequency RTA (`20 Hz – 20 kHz`):** Gridline X-axis labels match exact logarithmic spacing (`20 Hz`, `112`, `632`, `3.6k`, `20k Hz`). Toggle **`1/3 OCT`** for 30 ISO standard energy-summed bands.
- **Peak, Musical Note, THD & Crest:** Reports exact parabolic peak frequency, nearest musical pitch + cents (e.g., `A4 +2¢`), unweighted **THD%**, and **Crest Factor (dB)**.

### Important: `MIC` vs `RAW` Preset
- **`MIC` (default — `VOICE_RECOGNITION` with `GENERIC` fallback):** Normal usable gain on almost all Android phones. Use this for everyday voice, room acoustics, instruments, and rattles.
- **`RAW` (`UNPROCESSED`):** Requests bypassed Android DSP/AGC/HPF for measurement comparison. **Note:** On many phones, `UNPROCESSED` is 20–35 dB quieter or partially muted by vendor firmware—if `RAW` looks flat, tap back to **`MIC`**.

### Tutorial 1: Calibrate SPL (Remove `EST` Badge)
By default, SPL shows **`EST`** because phone microphones vary wildly in sensitivity.
1. Play a steady tone (e.g., pink noise or 1 kHz sine) near both your phone mic and a trusted reference SPL meter.
2. Tap **`CAL`**.
3. Drag the offset slider until VibraScope matches your reference meter reading, then tap **`SAVE`**.
4. The offset is saved offline and the header updates from **`EST`** to **`CAL`**.

### Tutorial 2: Test a Speaker, Headphones, or Enclosure Rattle
1. Tap **`OPEN`** on the **SIGNAL GENERATOR** bar at the bottom.
2. Turn your phone/speaker volume down first to protect ears and tweeters.
3. Choose:
   - **`SINE`** — Pick `100`, `440`, `1k`, `10k`, or slide across `20 Hz – 20 kHz` to find buzzes, rattles, or cabinet resonances.
   - **`SWEEP`** — Logarithmic sweep (`20–20k` or `20–500 Hz`, `2s` / `4s` / `8s`) paired with **`WTRFL`** and Peak Hold **`INF`** to trace frequency response curves.
   - **`PINK`** — Equal-energy-per-octave pink noise (ideal for room EQ checks with **`1/3 OCT`** enabled).
4. Adjust **OUTPUT GAIN** (a built-in soft limiter caps output at `-1.4 dBFS` to prevent digital clipping).
5. Tap **`SCOPE`** to view the auto-ranged PCM waveform (`±0.05` to `±1.00` scale depending on loudness).

---

## 5. Module 3 — Flux & AC Scanner (Magnetometer)

### Why Old Magnetometer Apps Feel Fake — And How VibraScope `v1.2.0` Fixes It
Earth's magnetic field is always around **25–65 µT** (typically **~40–45 µT in India**). Two classic bugs make magnetometer apps look completely fake on real phones:
1. **3D vector tare bug:** Subtracting `(x − tareX, y − tareY, z − tareZ)` causes simply **tilting or turning the phone** in empty air to produce fake `40–90 µT` red "ANOMALY" spikes!
2. **Untared alert bug:** Coloring raw Earth field amber at `25 µT` makes an empty room look like a hazard.

VibraScope `v1.2.0` fixes both with real physics:
- **Untared mode:** Displays **`AMBIENT EARTH FLUX |B|`** in **normal cyan** with an auto-ranged trace ignoring startup zeros. Seeing `38–48 µT` in an open room is **completely normal**!
- **Tared mode (`TARE`):** Uses **rotation-invariant signed scalar delta `Δ|B| = |B| − |B_tare|`** and **scalar fluctuation RMS**:
  - Rotating the phone 90° or 180° in Earth's field stays near **`0.0 µT`**.
  - Bringing a real magnet, speaker, motor, or ferromagnetic steel object closer drives **real positive (`+`) or negative (`−`) `Δ|B|`**.
  - Anomaly color thresholds only fire when tared: **`< 10 µT` green (NORMAL)**, **`10–50 µT` amber (ANOMALY)**, **`≥ 50 µT` red (STRONG)**.
- **Live event counter (`#events`):** Increments on every real hardware sample received from your magnetometer chip.
- **3D Vector Delta (`3DΔ`):** Still shown in the small subtitle strictly for **stationary** bench tests where the phone does not rotate.

### Tutorial: Find Magnets, Speakers, Steel Studs, or Motor Fields
1. Move away from laptops, earbuds, chargers, and magnetic phone cases.
2. Hold the phone in open air and tap **`TARE`**. Readout drops to **`+0.0 µT` (NORMAL, green)**.
3. *(Optional)* Tap **`TICK`** to enable Geiger-click haptic feedback (pulses faster and stronger as `|Δ|B||` rises above `5 µT`—works for both N and S poles, and stays quiet until tared).
4. Sweep slowly near a speaker, screw, nail, wall stud, laptop hinge, or DC motor:
   - Watch the **symmetric auto-ranged delta trace** (`±span µT`) and **`PK|Δ|`** hold value.
   - Drag your finger along the trace to inspect exact `(seconds ago, ±µT)`.
5. Notice that **tilting the phone in open air stays near `0 µT`**!
6. To inspect low-frequency AC oscillations (e.g., spinning motor/fan nearby), **place the phone completely still** and tap **`FFT`** (uses true 3-axis vector PSD, immune to rectification frequency doubling).

### Honest Hardware Limitation: 50/60 Hz AC Mains Wall Wires
Read the bandwidth line below the RMS bar:
- Most Android phones sample their MEMS magnetometer at **`50–100 Hz`** with an internal hardware low-pass filter (`~10–25 Hz`).
- By the Nyquist theorem, a `50–100 Hz` sensor **cannot directly resolve 50 Hz AC mains wiring** (it attenuates or aliases to DC / low frequency).
- Phone magnetometers are **genuinely great** at detecting **permanent magnets, neodymium magnets, speakers, DC currents, steel/iron studs, rebar, nails, and strong transformers/motors**—not reliably detecting low-current AC cables buried behind thick masonry.

---

## 6. Module 4 — Impact & Peak-G Trigger Scope

### How It Works
Monitors total acceleration magnitude (`G = |a| / 9.80665`) continuously in a circular **2048-sample hardware ring buffer** (~**500 ms pre-trigger** + **1500 ms post-trigger** at 400 Hz):
- **While `ARMED` (before any shock):** Displays a **live rolling ~2 s G-force preview** in green (`-2.0s`, `-1.0s`, `NOW`) hovering around **`1.0 G`** at rest, with the dashed red trigger line at your chosen threshold and live hardware `#events` counter.
- **When acceleration crosses your threshold:** Captures the pre-trigger lead-in and post-trigger ring-down, computes real physics, locks the curve in cyan **`CAPTURED SHOCK`**, and logs it to **`RECENT CAPTURES (up to 10)`**:
  - **Peak G** (with **`CLIPPED!`** warning if the shock hits your hardware sensor's `maximumRange`!).
  - **DUR (ms):** Total duration above the threshold band / pulse envelope.
  - **JERK (G/s):** Peak rate of acceleration change (`dG/dt`).
  - **IMP (`G·ms`) & ΔV (`m/s`):** Trapezoidal impulse integral above `1 G` and resulting velocity change.

### Tutorial: Measure Tap Force, Drop Shock, or Machine Startup Jolt
1. Check your phone's real hardware limit in the header (e.g., `MAX 16.0 G` or `MAX 8.0 G`). The slider is clamped strictly below that limit so every threshold is physically reachable.
2. Set **`TRIG`** (e.g., **`3.0 G`** for firm desk taps, **`6.0–12.0 G`** for cushioned drop tests or heavy slams).
3. Choose mode:
   - **`SINGLE`** — Freezes on the first shock so you can study and export it; tap **`RE-ARM`** when ready for the next test.
   - **`AUTO`** — Automatically logs each impact into the 10-item history and re-arms.
4. Watch the live green preview line move as you gently move the phone, then deliver the tap/impact.
5. Drag your finger across the frozen shock curve to read exact **`(t ms, G)`** relative to **`TRIG 0`**.
6. Tap **`EXP`** to export the full 1024-point shock waveform and history as `.csv` or `.json`.

---

## 7. Shared Controls & Data Export

- **`HOLD` / `HELD`** (top bar): Freezes the active instrument's graph and readouts for inspection without stopping background logging rules on other tabs.
- **`EXP`** (top bar): Opens Android's Storage Access Framework (`CreateDocument`) to save clean **`.csv`** or **`.json`** directly to Downloads, Drive, or any local folder—zero legacy storage permissions required.
- **`INFO`** (top bar): Shows exact hardware sensor metadata, max range, resolution, and real live empirical Hz.

---

## 8. Troubleshooting FAQ

| Symptom | Why It Happens & What To Do |
| --- | --- |
| Readings show `---` or `WAIT` | No real hardware samples have arrived yet (or the phone lacks that sensor). Tap **`INFO`** to verify hardware presence and live Hz. |
| Flux shows `~42 µT` in an empty room | That is **Earth's real magnetic field** (normal ~25–65 µT). Tap **`TARE`** to zero it out and measure local delta `Δ|B|`. |
| Tilting phone near `0 µT` barely moves Flux | That is **intended (`v1.2.0`)**! Rotation-invariant scalar delta ignores Earth-field rotation so only real magnetic objects trigger alerts. |
| Flux does not detect 50 Hz wall wiring | Check the bandwidth note: `< 102 Hz` phone MEMS magnetometers physically filter/alias 50 Hz AC mains. Test with a fridge magnet, speaker, or steel object instead. |
| Acoustic RTA looks quiet or flat | Switch **`RAW`** back to **`MIC`** (normal gain), and verify mic permission is granted. Enable **`SCOPE`** for auto-scaled waveform view. |
| Impact says **`CLIPPED!`** | Real shock exceeded your phone accelerometer chip's physical `maximumRange` (e.g., `8 G` or `16 G`). True peak was higher than the clipped reading. |
| Android says *"App not installed as package appears to be invalid"* | Only install the **signed** APK (`VibraScope-vX.Y.Z-release.apk`) from GitHub Releases—never unsigned artifacts. If updating from an older differently signed build, uninstall the old app first. |

---

*Built with care for honest, offline, zero-bloat engineering diagnostics by **Dadireddy Gnaneshwar Reddy (GD)**.*
