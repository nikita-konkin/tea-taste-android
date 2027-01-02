# TeaForm Benchmark

Stage 0 measures offline speech recognition and JSON extraction over a tasting session. The app processes a bundle made by the PC evaluation kit and writes JSONL that the kit can score. It supports arm64-v8a devices from Android 10 and targets Android 16.

## Build and install

In PowerShell from the repository root, use the installed JDK 21, Android SDK Platform 36, Build Tools 36.0.0, NDK 28.2.13676358 and CMake 3.22.1. The first build fetches the pinned Gradle, Maven and llama.cpp artifacts.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21'
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat assembleDebug test lint
$adb = "$env:ANDROID_HOME\platform-tools\adb.exe"
& $adb install -r .\benchapp\build\outputs\apk\debug\benchapp-debug.apk
```

## Run a bundle

1. Open **TeaForm Benchmark** once to create its external files directory. Enable USB debugging and select one device with adb. Use `adb -s <serial>` when several devices are connected.
2. Push the complete bundle. The expected manifest path ends in `files/bundle/bundle.json`. For a new bundle, use:

   ```powershell
   & $adb push 'N:\path\to\bench-bundle' /sdcard/Android/data/ru.teaform.bench/files/bundle
   ```

3. Tap **Reload bundle**, check the models and repetition count, then tap **Start**. Keep the app visible to keep the screen on. **Stop** takes effect at a safe boundary after any native load or decode already in progress.
4. After the summary appears, pull the results. If Android killed the app, reopen it before pulling so it can append any matching process exit record.

   ```powershell
   & $adb pull /sdcard/Android/data/ru.teaform.bench/files/results .\results
   ```

The run checks each GGUF's SHA-256 before timing its first load. A cold extraction is the first inference after loading a model. Every new note requires unloading the language model before ASR. The header can reuse the last load if the last note had an extraction. Prefix state persists across runs and `prefixCache` reports whether each extraction restored it. A cold load can therefore have a cache hit, and the filesystem can still have model pages cached.

The JSONL uses one-based repetitions and a null note ID for the header. ASR's `generateMs` includes WAV reading, VAD and recognition. Its output token count comes from sherpa-onnx. LLM `prefillMs` includes formatting, tokenization and prefix state I/O. `totalMs` covers model loading and inference through completion, before platform metric sampling, result-file sync and engine teardown. `vmHwmKb` is the process-wide high-water mark. Thermal headroom may be unavailable and the app reuses readings for up to 10 seconds. Android 11 and later supply historical process exit information when the OS recorded a matching exit. If ASR fails, its row carries the error and the paired extraction receives any transcript available, which is empty on a decode exception.

## Device plan

| Device | Run |
| --- | --- |
| 6 GB arm64 phone | Run the smaller GGUF candidate first. Check whether it completes repeated eight-brewing sessions, then compare larger candidates from the same bundle. |
| 8 GB arm64 mid-range phone | Compare the same candidates for per-note latency, memory, thermal headroom and extraction quality. |
| Arm64 flagship | Run the same bundle and repetitions to establish the faster-device baseline and check sustained temperature behavior. |

Use the same evaluation bundle, repetitions and comparable starting temperatures on all three phones. Keep device results in separate folders for scoring and comparison.

## Pinned native sources

- `:speech` uses sherpa-onnx **v2.0.4**. Its unchanged Kotlin API subset and the Android arm64 JNI and ONNX Runtime libraries are vendored. The AAR SHA-256 is `1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc` and the source archive SHA-256 is `f3688e5c97c6f2bf8cfd2bcfb4740005373a281054663162c52b026eebca2de1`. See [release](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4) and [vendored checksums](../speech/VENDOR.sha256).
- `:llm` builds llama.cpp **b13171** from its SHA-256-pinned archive in [CMakeLists.txt](../llm/src/main/cpp/CMakeLists.txt). The JNI library uses the model's GGUF chat template through llama.cpp's Jinja renderer and runs greedy GBNF-constrained generation on the CPU. [Release](https://github.com/ggml-org/llama.cpp/releases/tag/b13171)
- The version catalog pins AGP **9.5.3**, Kotlin **2.5.0** and Compose BOM **2026.06.01**. The Gradle wrapper pins **9.6.0**. Compose 1.11.4 supports compiling with the installed API 36 SDK.
