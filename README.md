# Searsher

An Android live camera tracker built with Kotlin, Jetpack Compose, CameraX and a native C++17 processing core.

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
- C++17 owns the hot frame-processing path; Kotlin remains responsible for UI, camera lifecycle and settings.
- OpenGL ES 3.1 compute shaders evaluate region signatures on the GPU. Devices without a compatible context automatically fall back to the native C++ CPU matcher.
- GPU compute compares a compact 6×6 patch signature and returns only target coordinates, not a processed video frame.
- Processing resolution can be downscaled independently from the CameraX stream, including 320×240, 160×120 and 80×60 from a 640×480 input.
- The GPU mode is optional and can be disabled in settings; Android's normal thermal and scheduler policies remain in force.
- The analyzer runs on a dedicated high-priority thread. Android camera limits and system thermal protection remain enabled.
- The camera stream defaults to 640×480; additional YUV input sizes and the experimental 60 FPS camera request are available in settings.
- Motion assistance predicts target movement and widens color tolerance for classic single-color targets.


## Tracking stability and diagnostics

- Patch reacquisition stays local and widens gradually; selected regions are never searched across the entire screen.
- Candidate scoring combines patch appearance and movement from the predicted location, rejecting weak matches instead of jumping to a random similar texture.
- Small patch regions remain proportional on low processing resolutions.
- The diagnostic export includes device/app details, camera stream settings, FPS, processing time, backend, target coordinates/confidence and caught errors.
- Diagnostic logs do not include or store camera images or video. Use Settings → Diagnostics → Export diagnostic log to share a text report.
