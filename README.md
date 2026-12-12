# AirControl

Native Android air-mouse app. Move an on-screen Windows-style cursor with an open hand and close a fist to click. Cursor sensitivity is adjustable in the app.

## Build

Open this repository in Android Studio or run the `Android Build` GitHub Actions workflow. The workflow downloads the MediaPipe Hand Landmarker model and builds a debug APK.

## Permissions

Camera, display over other apps, notifications, and Accessibility Service (for click gestures). Camera processing is local on-device; frames are not uploaded.
