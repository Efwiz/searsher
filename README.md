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
