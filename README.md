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

1. **Install the app** from the [Releases page](https://github.com/Lotverp/Shake-Torch/releases) (or F-Droid once published).
2. **Tap the big round button** in the center to turn shake detection **ON**. The circle and ring light up in amber, and three small rays appear above the torch icon.
3. **Shake your phone twice quickly** to turn the flashlight on. Shake it twice again to turn it off—even if your phone is locked.
4. **Adjust the sensitivity slider** if it feels too easy or too hard to trigger:
   - Slide **left (`1 / 10`)** if you want to shake very hard.
   - Slide **right (`10 / 10`)** for a much lighter shake.
   - Watch the **Live Impulse** bar move as you shake so you can find the level that feels best for you.
5. **Toggle haptic feedback** (enabled by default) for distinct vibration pulses when the torch turns on or off.
6. **Toggle pocket detection** (enabled by default on devices with a proximity sensor) to ignore OFF→ON shake triggers while the proximity sensor is covered. You can still shake the torch OFF.
7. **To stop it**, either tap the round button in the app again, or pull down your notification bar and tap **Stop**.

> **Tip:** On Android 13+, allow the notification permission so the quiet **Stop** button is always easy to reach. The app does not ring or show ads.

---

## Features

- **Background shake detection** via a silent foreground service (`specialUse`) with a persistent **Stop** action in the notification.
- **No `CAMERA` permission required** — controls the LED flash directly through `CameraManager.setTorchMode()`.
- **Two-peak shake confirmation with hysteresis** to prevent accidental activations while walking.
- **Pocket detection** (enabled by default, hidden when no proximity sensor exists) using `TYPE_PROXIMITY` to block accidental OFF→ON triggers when covered while still allowing shaking the torch OFF.
- **Quick Settings Tile** to toggle shake detection directly from Android's Quick Settings shade without opening the app.
- **Optional Start on boot** toggle (off by default) to resume shake detection after a reboot if it was left enabled.
- **Haptic feedback** (enabled by default) — single pulse ON, double short pulse OFF, using proper usage attributes so vibrations work with the screen off.
- **Hardware-aware calibration** across 10 sensitivity levels, proportionally rescaled on narrower-range sensors (such as ±2g / ±4g accelerometers) so every notch remains distinct.
- **Live impulse meter** with monotonic peak hold and refresh-rate-independent decay (`0–50 m/s²` scale) while the app is open.
- **Torch state synchronization** using `CameraManager.TorchCallback`, keeping state accurate when toggled from Quick Settings or the camera app.
- **Separate `github` and `fdroid` flavors**:
  - `github` includes the GitHub Releases update checker (throttled to once every 24h) and `INTERNET` permission.
  - `fdroid` drops both the update checker and `INTERNET` permission completely (enforced with `tools:node="remove"`).
- **Minimal dark interface** in English with spring physics feedback and a radial dial reflecting the active sensitivity level.

---

## Technical Details

Shake Torch prefers hardware **wake-up** `Sensor.TYPE_LINEAR_ACCELERATION` (gravity removed) sampled at `SENSOR_DELAY_GAME` (~50 Hz), with automatic fallback to `Sensor.TYPE_ACCELEROMETER` using a per-axis high-pass gravity filter (`α = 0.8`, initialized on the first sample). On devices without a wake-up motion sensor, it acquires a `PARTIAL_WAKE_LOCK` only after sensor registration succeeds (released immediately on Stop) so shakes keep working with the screen off. Peak timing uses monotonic `event.timestamp` values with backward-jump protection.

A toggle triggers only after **2 distinct peaks** above the selected threshold (re-armed once magnitude drops below 50% of the threshold), separated by at least **110 ms**, within a **550 ms** window, followed by a **900 ms** cooldown.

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

When `maximumRange * 0.90 < 44.0 m/s²` (e.g. ±2g / ±4g accelerometers), thresholds are proportionally rescaled inside `[min(7.5, maxUsable * 0.45), maxUsable]`.

### Haptic Feedback

When **Haptic feedback** is enabled (`haptic_feedback`, default `true`), `ShakeService` uses `VibratorManager` on API 31+ (`VibrationAttributes.USAGE_HARDWARE_FEEDBACK` on API 33+, `AudioAttributes.USAGE_ASSISTANCE_SONIFICATION` on API 26–32):

- **Torch ON:** single pulse (`65 ms`, default amplitude)
- **Torch OFF:** double short pulse (`40 ms` on, `60 ms` pause, `40 ms` on)

---

## Permissions

| Permission | Flavor | Purpose |
| :--- | :---: | :--- |
| `FOREGROUND_SERVICE` | Both | Runs the shake detector reliably in the background. |
| `FOREGROUND_SERVICE_SPECIAL_USE` | Both | Required foreground service type on Android 14+ (API 34). |
| `POST_NOTIFICATIONS` | Both | Shows the silent ongoing notification with a **Stop** button on Android 13+. |
| `VIBRATE` | Both | Provides optional haptic feedback when the flashlight toggles on or off. |
| `WAKE_LOCK` | Both | Keeps shake detection responsive with screen off when no wake-up motion sensor exists. |
| `RECEIVE_BOOT_COMPLETED` | Both | Resumes shake detection after reboot when **Start on boot** is enabled and detection was left ON. |
| `INTERNET` | **`github` only** | Checks GitHub Releases for updates once every 24h (removed in `fdroid`). |

`CAMERA` is **not** requested or used.

---

## Requirements

- **Minimum Android version:** Android 7.0 (API 24)
- **Target Android version:** Android 14 (API 34)
- **Hardware:** Device with an LED flash and accelerometer (or linear acceleration sensor); proximity sensor optional for pocket detection

---

## Building from Source

```bash
git clone https://github.com/Lotverp/Shake-Torch.git
cd Shake-Torch/source-code

# Debug builds
./gradlew assembleFdroidDebug
./gradlew assembleGithubDebug

# Minified release builds (unsigned; sign before installing)
./gradlew assembleFdroidRelease
./gradlew assembleGithubRelease

# Unit tests
./gradlew testFdroidDebugUnitTest testGithubDebugUnitTest
```

### Build Toolchain

- **JDK:** 17 or 21
- **Gradle:** 8.13
- **Android Gradle Plugin:** 8.13.1
- **Compile / Target SDK:** 34
- **Min SDK:** 24

### Output Locations

- `source-code/app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk`
- `source-code/app/build/outputs/apk/fdroid/release/app-fdroid-release-unsigned.apk`
- `source-code/app/build/outputs/apk/github/debug/app-github-debug.apk`
- `source-code/app/build/outputs/apk/github/release/app-github-release-unsigned.apk`

---

## Project Structure

```text
source-code/app/src/
├── main/java/io/github/lotverp/shaketorch/
│   ├── MainActivity.java        # Single-screen UI, spring physics, live telemetry & settings
│   ├── ShakeService.java        # Foreground service, motion/proximity sensors, haptics, torch control
│   ├── ShakeTileService.java    # Quick Settings tile for toggling shake detection
│   ├── BootReceiver.java        # Optional boot receiver to resume shake detection
│   ├── TorchDialView.java       # Radial graduation dial indicating sensitivity level
│   └── ImpulseMeterView.java    # Real-time impulse bar with monotonic peak hold
├── github/java/io/github/lotverp/shaketorch/
│   └── UpdateChecker.java       # 24h-throttled GitHub Releases checker (pinned HTTPS host/path)
├── fdroid/java/io/github/lotverp/shaketorch/
│   └── UpdateChecker.java       # No-op stub (no INTERNET permission)
├── test/java/io/github/lotverp/shaketorch/
│   ├── ShakeServiceTest.java    # Proximity & threshold rescaling unit tests
│   └── BootReceiverTest.java    # Boot restart gating unit tests
└── testGithub/java/io/github/lotverp/shaketorch/
    └── UpdateCheckerTest.java   # Release URL & version comparison unit tests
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
