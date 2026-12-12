# AirControl

AirControl is a native Android hands-free cursor controller. An open palm moves the on-screen cursor; transitioning from an open palm to a fist performs a tap at the cursor.

## Privacy
Hand landmarks are processed locally on the device. Camera frames are not uploaded. The Accessibility Service is used only to dispatch a tap gesture and does not retrieve window content. See [the privacy policy](docs/privacy-policy.html).

## Build
The project targets Android 16 (API 36). The GitHub Actions workflow builds a debug APK and a release Android App Bundle (AAB). The release AAB must be signed with the developer's own upload key before it can be uploaded to Google Play.

## Permissions
- Camera: on-device hand tracking.
- Display over other apps: floating cursor overlay.
- Accessibility Service: perform a tap after the fist gesture; it does not read screen content.
- Notifications: foreground tracking status on Android 13 and later.
