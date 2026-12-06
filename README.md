# Searsher

Android camera color-tracking app for selecting and following multiple colors in a live camera preview.

## Build

GitHub Actions builds a debug APK on every push. The APK is uploaded as the `searsher-debug-apk` workflow artifact.

## Requirements

- Android 8.0+ (API 26+)
- Camera permission

## Features

- Front/rear camera selection
- CameraX physical-lens selection when exposed by the device
- Tap-to-pick multiple colors
- Live color-region tracking with overlay markers
