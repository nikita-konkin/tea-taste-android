# TeaForm Android — Release & Store Checklist (Phase 5)

## 1. Signing Configuration

Release signing reads `keystore.properties` (gitignored) at the repository root, or environment variables (`TEAFORM_KEYSTORE`, `TEAFORM_STORE_PASSWORD`, `TEAFORM_KEY_ALIAS`, `TEAFORM_KEY_PASSWORD`):

```properties
storeFile=/path/to/teaform-release.jks
storePassword=<store password>
keyAlias=teaform
keyPassword=<key password>
```

> Keep `keystore.properties` and `.jks` out of Git. If building on macOS, copy your release `.jks` into `~/.teaform/teaform-release.jks` and update `storeFile` (or export the four `TEAFORM_*` environment variables).

## 2. Build Release APK & Play Store AAB

```bash
./gradlew :app:test :app:lint :app:assembleRelease :app:bundleRelease
```

Outputs:
* APK (direct / RuStore): `app/build/outputs/apk/release/app-release.apk`
* AAB (Google Play): `app/build/outputs/bundle/release/app-release.aab`

## 3. 16 KB Page-Size & Signature Verification

Required for Google Play targeting Android 15+ (`targetSdk 37`):

```bash
zipalign -c -P 16 -v 4 app/build/outputs/apk/release/app-release.apk
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

Every native `.so` inside `lib/arm64-v8a/` (`libonnxruntime.so`, `libsherpa-onnx-jni.so`) must report `LOAD` segment alignment `>= 2**14` (`16384`) under `llvm-objdump -p`.

## 4. Google Play Data Safety & RuStore Disclosures

* **Privacy policy URL**: `https://teaform.ru/privacy` (linked in Sign in, Registration, and Settings).
* **Account deletion**: Available both in-app (**Settings → Delete account**) and on the web (`https://teaform.ru/account-delete`).
* **Permissions declared**:
  * `INTERNET`, `ACCESS_NETWORK_STATE`: two-way sync, Explore feed, suggestions, optional server AI filling.
  * `RECORD_AUDIO`, `FOREGROUND_SERVICE_MICROPHONE`: optional voice tasting notes (audio stays in app-private storage excluded from backup unless user uses server fallback).
  * `POST_NOTIFICATIONS`: runtime-requested on Android 13+ only when needed.
  * **No broad media/storage permissions**: uses AndroidX `PickVisualMedia` + `FileProvider`.
* **Data sent off device**:
  * Synced tasting notes & uploaded photos → `teaform.ru`.
  * Optional AI form filling → transcript text sent to `teaform.ru` (`POST /extract`) and DeepSeek; not stored on the server.
  * Problem reports → opened in user's email client (`mailto:`) with app version, Android version, and device model only.

## 5. Closed Beta Rollout

1. Create a reviewer test account on `teaform.ru` and supply credentials in Google Play Console → App access.
2. Upload `app-release.aab` to the Google Play Closed Testing track (12 testers opted in for 14 consecutive days for personal developer accounts).
3. Upload signed `app-release.apk` to RuStore with microphone permission rationale.
4. Set `MIN_APP_VERSION` on `tea-taste-api` only when an API change requires older app installs to update (`HTTP 426`).
