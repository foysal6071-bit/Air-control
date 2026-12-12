# AirControl release checklist

## Before publishing
- Test on real Android devices: first install, permission denial/retry, camera start/stop, open-palm movement, fist click, app switching, screen rotation, and service shutdown.
- Verify cursor directions and latency on the target device. Automated CI builds do not replace physical-device testing.
- Confirm the app's camera and Accessibility disclosures match the final implementation.
- Complete the Google Play Data safety form and Accessibility API declaration accurately.
- Provide at least two real-device screenshots and a 1024 × 500 feature graphic.
- Set the app category and content rating in Play Console.

## Publish the privacy policy
1. In GitHub, open repository Settings → Pages.
2. Set Build and deployment to Deploy from a branch.
3. Choose branch `main` and folder `/docs`, then Save.
4. After GitHub Pages finishes publishing, verify:
   `https://foysal6071-bit.github.io/Air-control/privacy-policy.html`
5. Add that verified URL to the Play Console Privacy policy field.

## Create and protect the Play upload key
Create the upload key on a trusted computer. Keep a secure offline backup; never commit the keystore or passwords to the repository.

```bash
keytool -genkeypair -v -keystore aircontrol-upload.jks -keyalg RSA -keysize 4096 -validity 10000 -alias aircontrol-upload
base64 -w 0 aircontrol-upload.jks > aircontrol-upload.base64
```

Add these repository Actions secrets under Settings → Secrets and variables → Actions:
- `ANDROID_KEYSTORE_BASE64`: the one-line contents of `aircontrol-upload.base64`
- `ANDROID_KEYSTORE_PASSWORD`: keystore password
- `ANDROID_KEY_ALIAS`: `aircontrol-upload` (or the alias you chose)
- `ANDROID_KEY_PASSWORD`: key password

Run the Android Build workflow again. When all four secrets are present, the release AAB is signed with this upload key. Without them, CI still builds an unsigned release candidate AAB; Google Play will not accept an unsigned bundle.

## Upload to Google Play
- Upload `app-release.aab` to an internal testing track first.
- Complete App access, Ads, Content rating, Target audience, Data safety, and Accessibility API declarations.
- Add the verified privacy policy URL and reviewer instructions from `play-store-listing.md`.
- Review Play Console's App Bundle Explorer for device compatibility and native library page-size warnings before production rollout.
