# TeaForm Phase 0 PC kit

Run these PowerShell commands from `N:\tea\tea-taste-android\tools\eval`. The Python entry points expect 3.12 on Windows. Node and Git are used to refresh the API exports. The benchmark uses a private llama.cpp HTTP server bound to loopback, started and stopped by the runner. Audio, transcripts, labels and runtime files stay local.

## Install

~~~powershell
$base = Join-Path $env:LOCALAPPDATA 'teaform-bench'
$env:PIP_CACHE_DIR = Join-Path $base 'pip-cache'
C:\Python\Python312\python.exe -m venv .venv
$py = '.\.venv\Scripts\python.exe'
& $py -m pip install -r requirements.txt
& $py -X utf8 install_assets.py
& $py -X utf8 install_assets.py --verify-only
node export_data.cjs
& $py generate.py
& $py -X utf8 -m unittest -v
~~~

`models.json` pins the models and release archives. The installer verifies bytes and SHA-256 before promoting a download, and can resume a partial file. Allow about 9 GB on C: for one bundle, the downloads and runtime files. The default LLM device is Vulkan0 on the RTX 5080. Pass `--device none` for CPU on a machine without sufficient free Vulkan memory. Only one benchmark LLM runs at a time. The installer and runner use the specified downloads on C:.

GigaAM uses the third-party CTC E2E int8 export with its indexed token file and sherpa-onnx's native 64-mel frontend. The export model card and upstream checkpoint declare MIT. The manifest identifies the Silero, Piper and Qwen sources and licenses. The Piper release archive is used only to generate synthetic audio. [GigaAM export](https://huggingface.co/ai-babai/gigaam-v4-onnx), [llama.cpp b8225](https://github.com/ggml-org/llama.cpp/releases/tag/b8225), [Dmitri voice card](https://huggingface.co/rhasspy/piper-voices/blob/main/ru/ru_RU/dmitri/medium/MODEL_CARD)

The data exporter resolves API `main` to one commit and reads files via `git show`. The site's descriptor translations are joined with the hierarchy from the two seeders, including additions declared in the seed callbacks. The exporter evaluates only those seed declarations and additions. The extraction export contains the complete rendered server prompt and its schema. The form metadata export preserves the origin and JavaScript helper definitions as reference data. Regenerate the phone prompt, grammars and field descriptions after an API export.

## Prepare the data

To exercise the kit with synthetic notes:

~~~powershell
& $py -X utf8 smoke.py
$set = Join-Path $base 'evalset-smoke'
~~~

For actual evaluation, use 20–30 of your own tastings, saved under a separate local directory such as `$baseevalset-real`. Aim for a full session of about eight brewings per tasting and a variety of teas, numbers and recording conditions. Keep all recordings, draft labels, corrected labels and raw result files in private local storage. Keep them and the models out of Git. For each tasting:

1. Export each note as 16 kHz mono 16-bit PCM WAV. Record an optional about note, an optional dry-leaf note and numbered brewing notes. Preserve the recording order.
2. Create one directory per tasting. Put `meta.json` in it, for example `{"notes":[{"id":"n1","file":"notes/n1.wav","kind":"about"},{"id":"n2","file":"notes/n2.wav","kind":"dryLeaf","number":0},{"id":"n3","file":"notes/n3.wav","kind":"brewing","number":1}]}`. Use forward slashes and unique note IDs and brewing numbers. Omit `number` on the about note.
3. Run `& $py -X utf8 draft_labels.py $set` for a local draft, or write the label directly. The command skips tastings that already have `truth.json`. It writes ASR transcripts and merges per-note extraction into the form. Blank or failed steps appear in `draftErrors`.
4. Listen to every note and correct `transcripts`, keyed by note ID. Include hesitations and off-topic speech in the transcript. Use `form` for what should enter the diary. Use JSON numbers for quantities, exact site labels for known enums, canonical descriptor paths including spaces around the arrow, and null or omitted fields for unavailable values. Leave off-topic recording details in the transcript. Set `labelStatus` to `REVIEWED` after verifying both transcript and form. Treat draft scores as provisional.

The label envelope is `{"version":1,"labelStatus":"REVIEWED","transcripts":{"n1":"…"},"form":{"nameRU":"…","dryAroma":["…"],"dryAromaDescription":"…","brewings":[{"number":1,"time":10,"aromas":[],"tastes":[]}]}}`. `form` follows the raw server schema in `data/extractForm.json`. `SMOKE` is reserved for synthetic fixtures. The scorer displays the label statuses present in a run.

### Note fields

| Kind | Required JSON keys, in grammar order | Form mapping |
| --- | --- | --- |
| dryLeaf | number, description, aromas | `number` is 0. Apply aromas to `form.dryAroma` and description to `form.dryAromaDescription`. The site-style `form.brewings` starts at 1. |
| brewing | number, description, time, rating, aromas, tastes | Apply to the brewing identified by the note's positive number. `time` is seconds. Score the returned number against metadata. |
| header | isTeaTasting, topic, nameRU, type, country, shop, weight, volume, temperature, price, water, teaware, brewingtype, description | Apply directly to the form. Extract from about and brewing 1, with an empty string for either missing transcript. Weight is grams, volume is mL per brewing, temperature is °C, and price is rubles for the purchase. |

Arrays accept null or a list of valid path strings. A category, category plus subcategory, or full leaf path is valid if present in the site hierarchy. The prompt asks for the most specific path, keeps unfamiliar notes in description, and discourages the site's catch-all category. For each kind all keys must appear. With the exception of the structural brewing number, fields can be null when no information is available. Header strings preserve the server's open-value fallback for locally unknown values, with exact matching for the canonical enums in scoring.

## Run and read the PC results

Choose fresh JSONL output filenames each time. These commands run three repetitions by default.

~~~powershell
& $py -X utf8 run_pc.py asr $set "$base\asr.jsonl"
& $py -X utf8 run_pc.py extract $set "$base\from-truth.jsonl"
& $py -X utf8 run_pc.py extract $set "$base\from-asr.jsonl" --asr "$base\asr.jsonl"
& $py -X utf8 run_pc.py cold $set "$base\cold.jsonl" --asr "$base\asr.jsonl"
& $py -X utf8 score.py $set "$base\asr.jsonl" "$base\from-truth.jsonl" "$base\from-asr.jsonl" "$base\cold.jsonl" --output "$base\summary.json"
~~~

`asr` loads and releases GigaAM and VAD for each note. `extract` runs one resident LLM at a time. Each measured extraction restores the disk prefix before decoding. The fixed prefix is discovered with two different user messages through the GGUF's own chat template. Its cache identity includes the exact token IDs, model hash, template, runtime, device and context settings. Greedy decoding uses a separate GBNF grammar for each note kind. The raw output is scored. `cold` starts a fresh model process per brewing, computes its prompt from scratch and includes startup in the latency. Windows may retain model pages between launches. PC timings cover prefix handling and generation and, for cold trials, process/model startup. They omit ASR and chat formatting/tokenization. Prefix restore and recompute timings are measured independently with an already loaded LLM. Windows can cache repeated reads of the saved state.

- WER and CER are micro-averaged Levenshtein edits divided by reference words and characters respectively. Normalize NFKC, case, `ё → е` and punctuation. Canonicalize decimal comma, trailing fractional zeros, common unit inflections and selected abbreviations. Russian cardinal sequences and «с половиной»/«с четвертью» are turned into digits. This deliberately limited normalizer leaves ordinals and other unsupported inflections as words. CER removes word boundaries after normalization. Insertions from an empty reference still count towards the corpus numerator.
- Scalar exactness covers enums, booleans and numbers, including whether unlabelled values stayed empty. `filledExact` reports exactness over reference fields with values. JSON integers and decimals compare by numerical value. Aroma and taste metrics are micro precision, recall and F1 over exact path sets. Text similarity is `1 − word edits / max(reference words, output words)` for each text field with a value on either side. It measures wording overlap. Undefined denominators display as null.
- A missing or failed ASR output is scored as empty. Malformed, truncated and missing extraction results are counted explicitly. Repetitions contribute separate cases. The phone summary also preserves lifecycle rows, lists starts without ends, and aggregates memory, thermal and cache fields from the logged steps. Read interrupted runs against their run-start and previous-exit records.

## Transfer a bundle and score a phone run

Build to a fresh destination. The builder validates PCM headers, verifies the bundled model and token file hashes, and copies only the declared audio and note metadata. `truth.json` stays on the PC. Push the bundle contents to the benchmark app's external files directory after installing the APK.

~~~powershell
$bundle = Join-Path $base 'bundle-real'
$phone = '/sdcard/Android/data/ru.teaform.bench/files'
& $py -X utf8 build_bundle.py $set $bundle
adb devices
adb shell mkdir -p "$phone/bundle"
adb push "$bundle/." "$phone/bundle/"
~~~

Launch the benchmark app and run the full session. Repeat on a 6 GB phone, an 8 GB mid-range phone and a flagship if available. Use adb `-s SERIAL` when more than one device is attached. Pull each device's JSONL results into a different local directory and score with the same PC labels:

~~~powershell
adb pull "$phone/results/" "$base\phone-6gb"
$runs = (Get-ChildItem "$base\phone-6gb" -Filter *.jsonl -Recurse).FullName
& $py -X utf8 score.py $set $runs --output "$base\score-phone-6gb.json"
~~~

The report at `results/smoke-2026-12-12.md` is an execution check on synthetic speech. Use corrected real labels and phone results for the Phase 0 model decision.
