# SnapOCR

SnapOCR is an Android app that turns photos of printed text into selectable, copyable text. Point the camera at a page, capture a photo, and the app recognizes the text on-device using ML Kit text recognition.

## Features

- Live camera preview (CameraX) with a capture button and a flash/torch toggle
- On-device text recognition with Google ML Kit, so recognition does not need a server
- Tap recognized lines or blocks on the photo to select them, and switch between line and block selection
- Copy all recognized text, or copy only the lines and blocks you selected
- Reading-order sorting, including right-to-left text (Arabic and Persian ranges)
- The camera permission is requested the first time the app runs

## Requirements

- Android 7.0 (API 24) or later
- A device with a camera

## Build

```bash
./gradlew assembleDebug
```

## Install

Install the APK from the [latest release](https://github.com/rconpilot/SnapOCR/releases/latest) on your Android device, or build it from source as described above.

## Tech stack

- Kotlin (compileSdk 35, targetSdk 35, minSdk 24)
- CameraX for the camera preview and photo capture
- Google ML Kit Text Recognition (Latin script)
