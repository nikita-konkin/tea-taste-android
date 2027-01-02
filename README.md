# TeaForm for Android

A tea tasting journal that works without the Internet. Write down what you brewed, steep by steep, and the app keeps your notes in sync with [teaform.ru](https://teaform.ru).

**[Download the latest version](https://github.com/nikita-konkin/tea-taste-android/releases/latest)** for Android 8 and later.

| Journal | A single steep | Public tastings |
| --- | --- | --- |
| ![List of tastings with ratings and notes](docs/screenshots/journal.png) | ![A steep with its time, aromas and tastes](docs/screenshots/steep.png) | ![Tastings that other people published](docs/screenshots/explore.png) |

| Tea map | Where a tea comes from | How to brew it |
| --- | --- | --- |
| ![World map with 50 teas](docs/screenshots/map.png) | ![Da Hong Pao in the Wuyi Mountains](docs/screenshots/place.png) | ![Brewing advice for oolong](docs/screenshots/brewing.png) |

The tastings in the pictures are made-up examples.

## What it does

- **Tasting journal.** Record the tea, water, teaware and photos, then the time, rating, aromas and tastes of every steep. A built-in timer fills in the time.
- **Works offline.** Notes are saved on the phone first and sent when there is a connection. The app always shows whether it can reach the server.
- **Tea map.** 50 teas from China, Taiwan, Japan, India and other countries, placed where each one was created, with its story and sources.
- **Brewing advice.** Amount of leaf, water temperature and steeping times for seven types of tea, taken from Chinese sources and shown next to the original text.
- **Voice notes.** Speak while you taste. With a speech model installed, the phone turns speech into text and the app can suggest how to fill in the form.
- **Public tastings.** Read what others have published, or publish your own.
- **Three languages.** Russian, English and Chinese, with light and dark themes.

## Install

1. Open the [latest release](https://github.com/nikita-konkin/tea-taste-android/releases/latest) on your phone and download the `.apk` file.
2. Open the file. Android asks for permission to install apps from your browser; allow it.
3. Sign in with your teaform.ru account, or create one in the app.

A new version installs over the old one and keeps your notes.

Speech recognition works on the phone itself. It needs Android 10, a 64-bit ARM processor, about 6 GB of memory and a speech model, which you download in the settings. Without it you can still record a note and type its text yourself.

## Privacy

Tastings are stored on the phone and on teaform.ru, and only you see them until you publish them. The app uses the microphone only while you record. A recording that the phone cannot turn into text is uploaded to teaform.ru. If you ask the app to fill in the form for you, the text of your voice note goes through teaform.ru to DeepSeek. You can delete your account in the settings. Read the [privacy policy](https://teaform.ru/privacy).

## Related projects

- [tea-taste-frontend](https://github.com/nikita-konkin/tea-taste-frontend): the website
- [tea-taste-api](https://github.com/nikita-konkin/tea-taste-api): the server

## For developers

The app is written in Kotlin with Jetpack Compose. Tastings and unsent changes live in Room. WorkManager syncs them when a network is available and keeps drafts if sign-in expires. The encrypted login lives in Android's no-backup directory, with its key in Android Keystore.

| Module | Purpose |
| --- | --- |
| `:app` | The tasting app |
| `:speech` | Speech recognition on the phone |
| `:llm` | Language model on the phone, used by the benchmark |
| `:benchapp` | [Benchmark](benchapp/README.md) for speech and language models |

### Build

From this directory, use JDK 21, Android SDK Platform 37.0 and Build Tools 36.0.0:

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleRelease :app:test :app:lint
node tools/run-integration.cjs
```

The disposable integration database runs in Docker. For a manual emulator check, run `node tools/run-integration.cjs --device`, then open the debug build on `teaform_api36` and sign in with the disposable account printed in the terminal. Debug builds default to `http://10.0.2.2:3001/`. Press Enter in the harness when finished to read the saved tastings from `/sync/bootstrap` and stop the API and database.

### Update the tea map

The Map tab works offline from `app/src/main/assets/tea-map.json`, a copy of the map in `../tea-taste-frontend`. When the tea list, the texts, or the outline change on the site's `main` branch, run `node tools/export-tea-map.cjs` and release the app. The `check` and `lint` tasks fail while the copy differs from the site.

### Sign the release

Put the following settings in `.teaform/keystore.properties` in your home folder, outside the repository. Use an existing release key and forward slashes in Windows paths.

```properties
storeFile=C:/path/to/teaform-release.jks
storePassword=<store password>
keyAlias=<key alias>
keyPassword=<key password>
```

Alternatively, set `TEAFORM_KEYSTORE`, `TEAFORM_STORE_PASSWORD`, `TEAFORM_KEY_ALIAS`, and `TEAFORM_KEY_PASSWORD` in the build environment. The properties file takes precedence. Without signing settings, the build produces an unsigned APK.

Run `.\gradlew.bat :app:assembleRelease` for an APK or `.\gradlew.bat :app:bundleRelease` for a store bundle. Build outputs are under `app/build/outputs`. Use `-PteaformReleaseLocalApi=http://10.0.2.2:3001/` for an emulator-only release smoke test under the application ID `ru.teaform.app.smoke`. Omit this option for distribution. The release build uses R8 and resource shrinking.

For each release APK, run `zipalign -c -P 16 -v 4 <apk>`. Extract the native libraries and run `llvm-objdump -p <library.so>` on each one. Every `LOAD` segment must report alignment of at least `2**14`.

See the [release checklist](RELEASE-CHECKLIST.md) for the store steps.
