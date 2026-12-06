# Searsher

A native Android live camera color tracker built with Kotlin, Jetpack Compose, Material 3 and CameraX.

## What it does

- Live preview from the front or rear camera.
- Lists the available CameraX physical lenses. On multi-camera phones, this can include the ultra-wide module and telephoto modules.
- Tap a point to keep the classic single-color pipette tracker.
- Drag a rectangle around an object or face to track the selected visual patch as a whole; the live box follows the selected region.
- Tracks up to 12 targets at once.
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


## High-performance tracking

- Maximum quality starts with full sampling of the selected YUV camera stream.
- An adaptive sampling step increases or decreases detail according to measured analysis time, aiming for an approximately 30 FPS processing budget.
- Region tracking stores a compact 6×6 color/texture signature and searches for that whole patch, instead of following only one sampled color point.
- Region matching skips HSV conversion and connected-component segmentation when all active targets are selected regions.
- The analyzer runs on a dedicated high-priority thread. Android camera limits and system thermal protection remain enabled.
- The camera stream defaults to 640×480; additional YUV resolutions and the experimental 60 FPS camera request are available in settings.
- Motion assistance predicts target movement and widens color tolerance for classic single-color targets.
