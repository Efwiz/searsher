# Searsher 2

Real-time hand, finger, phalanx and palm tracking for Android. Built with Kotlin, Jetpack Compose, CameraX and MediaPipe Tasks Vision.

## Live tracking

- Tracks up to two hands.
- MediaPipe Hand Landmarker returns 21 normalized 3D landmarks for each hand.
- Follows the wrist, palm base, thumb and the joints/tips of the index, middle, ring and pinky fingers.
- Draws the palm-base contour, finger segments (phalanges), joints and five fingertip markers.
- The palm fill is a lightweight polygon estimated from palm landmarks, not a pixel-accurate skin segmentation mask.
- Reports the detected handedness and confidence for each hand.
- All inference runs on-device. Camera frames are not uploaded or saved.

## Performance

- CameraX uses LIVE analysis with KEEP_ONLY_LATEST, so old frames are discarded rather than queued behind a slow inference.
- MediaPipe runs in LIVE_STREAM mode on a dedicated high-priority analyzer thread.
- GPU delegate is attempted first; if it cannot initialize, the engine retries on CPU.
- The speed-first defaults are one hand and 320×240 input. Settings allow two hands and 640×480 for larger/distant hands.
- The app requests 60 FPS when the selected camera advertises a compatible AE range. This is a request, not a guarantee. Measured tracking FPS and inference latency are displayed separately.
- A per-second diagnostic snapshot includes hand count, handedness, latency and the normalized x/y/z coordinates of all visible landmarks.

## Model

The build downloads the pinned Hand Landmarker task model into `app/src/main/assets/hand_landmarker.task` and verifies its SHA-256 before packaging. The model is not stored in Git.

Model mirror used by the build:
https://huggingface.co/litert-community/MediaPipe-HandLandmarker-Full/resolve/main/hand_landmarker.task

Pinned SHA-256:
`fbc2a30080c3c557093b5ddfc334698132eb341044ccee322ccf8bcf3607cde1`

The model and MediaPipe runtime are subject to their respective upstream licences. See the MediaPipe sample and model repository for licensing and attribution details.

## Requirements

- Android 9.0 (API 28) or newer. This minimum is required by the selected MediaPipe Tasks Vision release.
- Camera permission.
- GPU acceleration is optional; the CPU fallback remains available.

## Build

Open the project in Android Studio or use GitHub Actions:

    gradle clean assembleDebug
    gradle testDebugUnitTest

The Gradle preBuild task downloads and verifies the model automatically. The Actions workflow uploads `app-debug.apk` as the `searsher-debug-apk` artifact.

## Diagnostics

Open Settings → Diagnostics → Export diagnostic log. It shares a text log with device/app details, camera stream settings, measured FPS, inference latency, active delegate, detected hands and landmark coordinates. No camera photos or video frames are written to the log.
