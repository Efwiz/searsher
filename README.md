# Searsher

A native Android live camera color tracker built with Kotlin, Jetpack Compose, Material 3 and CameraX.

## What it does

- Live preview from the front or rear camera.
- Lists the available CameraX physical lenses. On multi-camera phones, this can include the ultra-wide module and telephoto modules.
- Tap any point in the preview to sample a small patch of pixels with the pipette.
- Tracks up to eight sampled colors at once and draws a live bounding box around matching regions.
- Performs frame sampling and tracking locally on the phone. No video is uploaded or saved.

## Device support

- Android 8.0 (API 26) and newer.
- Camera permission required.
- Physical lens availability depends on what the device firmware exposes through Camera2/CameraX. If a physical lens cannot be opened, the app falls back to the main camera.

## Build

Open the project in Android Studio or use the included GitHub Actions workflow.

The workflow runs:

\`\`\`bash
gradle clean assembleDebug
gradle testDebugUnitTest
\`\`\`

It uploads \`app-debug.apk\` as the \`searsher-debug-apk\` artifact.


## Experimental high-frame-rate tracking

- Experimental 60 FPS capture profile requests a 60 FPS Camera2 AE range when the camera exposes one.
- Overlay updates are scheduled at up to 60 Hz in this mode.
- Analyzer resolution can be selected from YUV sizes reported by Camera2. The default is 640×480 for lower processing cost.
- Motion assistance predicts target movement and temporarily widens color tolerance when a tracked region moves quickly.
- Optional negative AE exposure compensation can reduce blur on devices that support it, at the cost of a darker preview.
- The analysis-time metric is measured locally. 5 ms is an optimization goal, not a guaranteed camera-to-display latency.
