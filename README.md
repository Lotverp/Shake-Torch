<p align="center">
  <img src="assets/banner.jpg" alt="Shake Torch Banner" width="760" />
</p>

<p align="center">
  <strong>Turn your Android flashlight on or off with a quick shake—even with the screen off.</strong><br />
  Lightweight · Open source · No ads · No camera permission required
</p>

---

## Screenshots

<p align="center">
  <img src="assets/screenshot-off.png" alt="Shake Torch inactive state" width="260" />
  &nbsp;&nbsp;&nbsp;&nbsp;
  <img src="assets/screenshot-active.png" alt="Shake Torch active state" width="260" />
</p>

<p align="center">
  <sub>Left: Detector off (5 / 10) &nbsp;·&nbsp; Right: Detector active with lit torch rays &amp; haptic feedback on (5 / 10)</sub>
</p>

---

## Quick Start (How to Use)

1. **Install the app** from the [Releases page](https://github.com/Lotverp/Shake-Torch/releases).
2. **Tap the big round button** in the center to turn shake detection **ON**. The circle and ring light up in amber, and three small rays appear above the torch icon.
3. **Shake your phone twice quickly** to turn the flashlight on. Shake it twice again to turn it off—even if your phone is locked.
4. **Adjust the sensitivity slider** if it feels too easy or too hard to trigger:
   - Slide **left (`1 / 10`)** if you want to shake very hard (great for avoiding accidental triggers in your pocket).
   - Slide **right (`10 / 10`)** for a much lighter shake.
   - Watch the **Live Impulse** bar move as you shake so you can find the level that feels best for you.
5. **Toggle haptic feedback** (enabled by default) from the calibration card if you want distinct vibration pulses when the torch turns on or off—useful to catch accidental activations in your pocket.
6. **To stop it**, either tap the round button in the app again, or pull down your notification bar and tap **Stop**.

> **Tip:** On Android 13+, you can allow the notification permission so the quiet **Stop** button is always easy to reach. The app does not ring or show ads.

---

## Features

- **Background shake detection** via a silent foreground service (`specialUse`) with a persistent **Stop** action in the notification.
- **No `CAMERA` permission required** — controls the LED flash directly through `CameraManager.setTorchMode()`.
- **Two-peak shake confirmation** to prevent accidental activations in pockets or while walking.
- **Optional haptic feedback** — single crisp pulse when turning the torch ON, double short pulse when turning it OFF, toggleable directly from the calibration card (persisted across restarts).
- **Hardware-aware calibration** across 10 discrete sensitivity levels, proportionally rescaled automatically on narrower-range sensors (such as ±2g / ±4g accelerometers) so every notch remains distinct.
- **Live impulse meter** showing real-time acceleration against the active trigger threshold (`0–50 m/s²` scale) while the app is open.
- **Torch state synchronization** using `CameraManager.TorchCallback`, keeping state accurate when you also use Quick Settings or the camera app.
- **English-only UI** with clear, minimal labels.
- **Built-in update checker** that checks GitHub Releases on startup and notifies you in English when a new version is out.
- **Precision dark interface** with spring physics feedback and a radial dial reflecting the active sensitivity level.

---

## Technical Details

Shake Torch prefers hardware **wake-up** `Sensor.TYPE_LINEAR_ACCELERATION` (gravity removed) sampled at `SENSOR_DELAY_GAME` (~50 Hz), with automatic fallback to `Sensor.TYPE_ACCELEROMETER` using a per-axis high-pass gravity filter (`α = 0.8`, initialized on the first sample to avoid startup spikes). On devices without a wake-up motion sensor, it acquires a `PARTIAL_WAKE_LOCK` while the detector is active (released immediately on Stop) so shakes keep working reliably with the screen off. Peak timing uses monotonic `event.timestamp` values so batched sensor events retain accurate spacing.

A toggle triggers only after **2 distinct peaks** above the selected threshold, separated by at least **110 ms**, within a **550 ms** window, followed by a **900 ms** cooldown.

### Sensitivity Scale

| Level | Threshold (`m/s²`) | Typical Gesture |
| :---: | :---: | :--- |
| `1 / 10` | `44.0` | Very hard shake |
| `2 / 10` | `38.0` | Hard shake |
| `3 / 10` | `33.0` | Firm-hard shake |
| `4 / 10` | `28.0` | Firm shake |
| `5 / 10` *(default)* | `24.0` | Balanced |
| `6 / 10` | `20.0` | Moderate |
| `7 / 10` | `16.5` | Moderate-light |
| `8 / 10` | `13.5` | Light |
| `9 / 10` | `10.5` | Very light |
| `10 / 10` | `7.5` | Lightest |

When a device's sensor `maximumRange * 0.90` is lower than `44.0 m/s²` (e.g. entry-level ±2g / ±4g accelerometers), Shake Torch proportionally rescales the curve inside `[min(7.5, maxUsable * 0.45), maxUsable]` instead of hard-clamping multiple levels to the same ceiling. The UI displays the effective threshold once the service starts.

### Haptic Feedback

When **Haptic feedback** is enabled (`haptic_feedback` preference, default `true`), `ShakeService` uses `VibratorManager` on Android 12+ (API 31+) or `Vibrator` on earlier versions, with `VibrationEffect` on Android 8.0+ (API 26+):

- **Torch ON:** single pulse (`65 ms`, default amplitude)
- **Torch OFF:** double short pulse (`40 ms` on, `60 ms` pause, `40 ms` on)

---

## Permissions

Shake Torch requests only the minimum permissions required by Android:

| Permission | Purpose |
| :--- | :--- |
| `FOREGROUND_SERVICE` | Runs the shake detector reliably in the background. |
| `FOREGROUND_SERVICE_SPECIAL_USE` | Required foreground service type on Android 14+ (API 34). |
| `POST_NOTIFICATIONS` | Shows the silent ongoing notification with a **Stop** button on Android 13+. |
| `VIBRATE` | Provides optional haptic feedback when the flashlight toggles on or off. |
| `WAKE_LOCK` | Keeps shake detection responsive when the screen is off on devices without a wake-up motion sensor. |
| `INTERNET` | Checks GitHub Releases for new app versions on startup (no tracking, no analytics). |

`CAMERA` is **not** requested or used.

---

## Requirements

- **Minimum Android version:** Android 7.0 (API 24)
- **Target Android version:** Android 14 (API 34)
- **Hardware:** Device with an LED flash and accelerometer (or linear acceleration sensor)

---

## Building from Source

```bash
git clone https://github.com/Lotverp/Shake-Torch.git
cd Shake-Torch/source-code

# Build an installable debug APK
./gradlew assembleDebug

# Build a minified release APK (requires signing before install)
./gradlew assembleRelease
```

### Build Toolchain

- **JDK:** 17 or 21
- **Gradle:** 8.13
- **Android Gradle Plugin:** 8.13.1
- **Compile / Target SDK:** 34
- **Min SDK:** 24

### Output Locations

- Debug: `source-code/app/build/outputs/apk/debug/app-debug.apk`
- Release: `source-code/app/build/outputs/apk/release/app-release-unsigned.apk`

---

## Project Structure

```text
source-code/app/src/main/java/io/github/lotverp/shaketorch/
├── MainActivity.java        # Single-screen UI, spring physics, live telemetry, sensitivity & haptic settings
├── ShakeService.java        # Foreground service, wake-up/fallback shake detection, haptic feedback, torch control
├── TorchDialView.java       # Radial graduation dial indicating sensitivity level
├── ImpulseMeterView.java    # Real-time impulse bar with peak hold and threshold marker
└── UpdateChecker.java       # GitHub Releases update checker (dialog + one-time notification)
```

---

## Contributing

Bug reports, calibration feedback, and pull requests are welcome:

- Issues: [github.com/Lotverp/Shake-Torch/issues](https://github.com/Lotverp/Shake-Torch/issues)
- Pull Requests: [github.com/Lotverp/Shake-Torch/pulls](https://github.com/Lotverp/Shake-Torch/pulls)

---

## Support

If you find Shake Torch useful, you can support development here:

- [buymeacoffee.com/lotverp](https://buymeacoffee.com/lotverp)

---

## License

Released under the [MIT License](LICENSE).

