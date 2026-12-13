import hashlib
import json
import os
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parent
CACHE = Path(os.environ.get("LOCALAPPDATA", Path.home() / "AppData/Local")) / "teaform-bench"
KINDS = ("dryLeaf", "brewing", "header")
ASR = dict(kind="nemo_ctc", model="asr/model.int8.onnx", tokens="asr/tokens.txt",
           sampleRate=16000, featureDim=64, decodingMethod="greedy_search", numThreads=4,
           provider="cpu")
VAD = dict(model="vad/silero_vad.onnx", threshold=0.5, minSilenceDuration=0.5,
           minSpeechDuration=0.25, maxSpeechDuration=28.0)
SYSTEM = "prompt/system.txt"
PROMPT = {kind: dict(template=f"prompt/{kind}.txt", grammar=f"prompt/{kind}.gbnf")
          for kind in KINDS}
MAX_TOKENS = dict(dryLeaf=192, brewing=320, header=384)
SEP = " → "
PLACEHOLDER = re.compile(r"{(transcript|number|about|firstBrewing)}")


def read(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def jsonl(path):
    with path.open(encoding="utf-8-sig") as lines:
        for line in lines:
            if line.strip():
                try:
                    yield json.loads(line)
                except json.JSONDecodeError:
                    # Android can exit while writing its last row.
                    if line.endswith("\n"):
                        raise


def write(path, obj):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(obj, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def sha256(path):
    with path.open("rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()


def model_configs():
    files = read(ROOT / "models.json")["files"]
    return [dict(id=file["id"], file=file["path"], sha256=file["sha256"], contextSize=4096,
                 threads=4, maxTokens=MAX_TOKENS)
            for file in files if "id" in file]


def paths(tree):
    result = []
    for row in tree:
        category = row["category"]
        result.append(category)
        for sub in row["subcategories"]:
            prefix = category + SEP + sub["name"]
            result.append(prefix)
            result.extend(prefix + SEP + leaf for leaf in sub["descriptors"])
    return sorted(set(result))


def format_template(template, **values):
    return PLACEHOLDER.sub(lambda match: str(values[match[1]]), template)


def tastings(root):
    for meta in sorted(root.glob("*/meta.json")):
        if meta.parent.name.startswith("."):
            continue
        notes = read(meta)["notes"]
        seen_ids, seen_brews, seen_single = set(), set(), set()
        for note in notes:
            kind = note["kind"]
            number = note.get("number")
            file = Path(note["file"])
            if (not note["id"].strip() or note["id"] in seen_ids or file.is_absolute()
                    or file.drive or "\\" in note["file"] or ".." in file.parts
                    or file.suffix.lower() != ".wav"):
                raise ValueError(f"{meta}: invalid or duplicate note: {note}")
            if kind == "brewing":
                if type(number) is not int or number < 1 or number in seen_brews:
                    raise ValueError(f"{meta}: invalid or duplicate brewing: {note}")
                seen_brews.add(number)
            elif (kind not in ("about", "dryLeaf") or kind in seen_single
                  or (kind == "about" and "number" in note)
                  or (kind == "dryLeaf" and (type(number) is not int or number != 0))):
                raise ValueError(f"{meta}: invalid or duplicate note kind: {note}")
            else:
                seen_single.add(kind)
            seen_ids.add(note["id"])
        yield meta.parent, notes


def jobs(notes, transcripts):
    about = first = ""
    for note in notes:
        kind, id_ = note["kind"], note["id"]
        transcript = transcripts.get(id_, "")
        if kind == "about":
            about = transcript
            continue
        if kind == "brewing" and note["number"] == 1:
            first = transcript
        template = (ROOT / PROMPT[kind]["template"]).read_text(encoding="utf-8")
        yield kind, id_, format_template(template, transcript=transcript, number=note["number"])
    template = (ROOT / PROMPT["header"]["template"]).read_text(encoding="utf-8")
    yield "header", None, format_template(template, about=about, firstBrewing=first)
