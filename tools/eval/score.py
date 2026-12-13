import argparse
from collections import Counter, defaultdict
import json
import math
from pathlib import Path
import re
from statistics import median
import unicodedata

from common import KINDS, ROOT, jsonl, read, tastings, write

CARDINALS = {}
for amount, words in (
    (0, "ноль нуль"), (1, "один одна одно"), (2, "два две"), (3, "три"), (4, "четыре"),
    (5, "пять"), (6, "шесть"), (7, "семь"), (8, "восемь"), (9, "девять"), (10, "десять"),
    (11, "одиннадцать"), (12, "двенадцать"), (13, "тринадцать"), (14, "четырнадцать"),
    (15, "пятнадцать"), (16, "шестнадцать"), (17, "семнадцать"), (18, "восемнадцать"),
    (19, "девятнадцать"), (20, "двадцать"), (30, "тридцать"), (40, "сорок"),
    (50, "пятьдесят"), (60, "шестьдесят"), (70, "семьдесят"), (80, "восемьдесят"),
    (90, "девяносто"), (100, "сто"), (200, "двести"), (300, "триста"), (400, "четыреста"),
    (500, "пятьсот"), (600, "шестьсот"), (700, "семьсот"), (800, "восемьсот"), (900, "девятьсот"),
):
    CARDINALS.update(dict.fromkeys(words.split(), amount))
SCALES = dict.fromkeys(("тысяча", "тысячи", "тысяч"), 1000) | dict.fromkeys(
    ("миллион", "миллиона", "миллионов"), 1000000)
UNITS = {word: unit for unit, forms in {
    "грамм": "г грамм грамма граммов", "миллилитр": "мл миллилитр миллилитра миллилитров",
    "градус": "град градус градуса градусов", "рубль": "р руб рубль рубля рублей",
    "секунда": "с сек секунда секунды секунд",
}.items() for word in forms.split()}
FRACTIONS = {"половиной": "5", "четвертью": "25"}
ENUMS = {"type", "country", "teaware", "brewingtype", "isTeaTasting"}
NUMBERS = {"number", "time", "rating", "weight", "volume", "temperature", "price"}
SETS = {"aromas", "tastes"}


def normalize(text):
    text = unicodedata.normalize("NFKC", text or "").casefold().replace("ё", "е")
    text = re.sub(r"(?<=\d)[\u00a0\u202f ](?=\d{3}(?!\d))", "", text)
    text = re.sub(r"(?<=\d)°\s*[cс]?(?![а-яa-z])", " градус ", text)
    text = re.sub(r"(?<=\d)₽", " рубль ", text)
    tokens = re.findall(r"\d+(?:[.,]\d+)?|[^\W\d_]+", text)
    result = []
    i = 0
    while i < len(tokens):
        token = tokens[i]
        is_number = token in CARDINALS or token in SCALES or token[0].isdecimal()
        if not is_number:
            result.append(token)
            i += 1
            continue
        if token[0].isdecimal():
            number = token.replace(",", ".")
            i += 1
        else:
            total = group = 0
            previous, scale = 1000, float("inf")
            while i < len(tokens):
                word = tokens[i]
                value = CARDINALS.get(word)
                multiplier = SCALES.get(word)
                if multiplier and multiplier < scale:
                    total += (group or 1) * multiplier
                    group, previous, scale = 0, 1000, multiplier
                elif value is not None and (previous == 1000 or
                        (previous >= 100 and 0 < value < 100) or (20 <= previous < 100 and 0 < value < 10)):
                    group += value
                    previous = value
                else:
                    break
                i += 1
            number = str(total + group)
        if i + 1 < len(tokens) and tokens[i] == "с" and tokens[i + 1] in FRACTIONS and "." not in number:
            number += "." + FRACTIONS[tokens[i + 1]]
            i += 2
        if "." in number:
            number = number.rstrip("0").rstrip(".")
        result.append(number)
        if i < len(tokens) and tokens[i] in UNITS and (tokens[i] not in {"с", "р"} or
                i == len(tokens) - 1):
            result.append(UNITS[tokens[i]])
            i += 1
    return result


def distance(left, right):
    if len(right) > len(left):
        left, right = right, left
    row = list(range(len(right) + 1))
    for i, a in enumerate(left, 1):
        follow = [i]
        for j, b in enumerate(right, 1):
            follow.append(min(row[j] + 1, follow[-1] + 1, row[j - 1] + (a != b)))
        row = follow
    return row[-1]


def ratio(numerator, denominator):
    return numerator / denominator if denominator else None


def text_similarity(truth, prediction):
    left, right = normalize(truth), normalize(prediction)
    length = max(len(left), len(right))
    return 1 - distance(left, right) / length if length else 1.0


def exact(truth, pred):
    if type(truth) in (float, int):
        return type(pred) in (float, int) and truth == pred
    return type(truth) is type(pred) and truth == pred


def counts(truth, pred):
    return len(truth & pred), len(pred - truth), len(truth - pred)


def metrics(tp, fp, fn):
    return dict(tp=tp, fp=fp, fn=fn, precision=ratio(tp, tp + fp),
                recall=ratio(tp, tp + fn), f1=ratio(2 * tp, 2 * tp + fp + fn))


def valid_shape(value, fields):
    if not isinstance(value, dict) or set(value) != set(fields):
        return False
    for name, item in value.items():
        if item is None:
            if name == "number":
                return False
        elif name in SETS:
            if not isinstance(item, list) or not all(isinstance(path, str) for path in item):
                return False
        elif name == "number":
            if type(item) is not int:
                return False
        elif name in NUMBERS:
            if type(item) not in (int, float) or (type(item) is float and not math.isfinite(item)):
                return False
        elif name == "isTeaTasting":
            if type(item) is not bool:
                return False
        elif not isinstance(item, str):
            return False
    return True


def truth_jobs(notes, form):
    brewings = {b["number"]: b for b in form.get("brewings", [])}
    for note in notes:
        if note["kind"] == "dryLeaf":
            yield "dryLeaf", note["id"], dict(number=0, aromas=form.get("dryAroma"),
                                              description=form.get("dryAromaDescription"))
        elif note["kind"] == "brewing":
            yield "brewing", note["id"], {"number": note["number"], **brewings.get(note["number"], {})}
    yield "header", None, form


def field_scores(cases):
    schema = read(ROOT / "data/noteFields.json")
    totals = defaultdict(Counter)
    rationales = Counter()
    for kind, truth, row in cases:
        try:
            pred = json.loads(row.get("text", "")) if not row.get("error") else None
        except (ValueError, TypeError):
            pred = None
        required = schema[kind]
        valid = valid_shape(pred, required)
        rationales["outputs"] += 1
        if not valid:
            pred = {}
            rationales["invalidOrMissing"] += 1
        for name in required:
            gold, actual = truth.get(name), pred.get(name)
            target = totals[f"{kind}.{name}"]
            if name in SETS:
                tp, fp, fn = counts(set(gold or ()), set(actual or ()))
                target.update(tp=tp, fp=fp, fn=fn)
            elif name in ENUMS or name in NUMBERS:
                hit = valid and exact(gold, actual)
                target.update(total=1, correct=hit, filled=int(gold is not None),
                              filledCorrect=int(gold is not None and hit))
            elif gold is not None or actual is not None or not valid:
                similarity = text_similarity(gold, actual) if valid else 0
                target.update(total=1, similarity=similarity)
    by_field = {}
    aggregate = defaultdict(Counter)
    for name, target in totals.items():
        key = name.split(".")[-1]
        if key in SETS:
            aggregate[key].update(target)
            by_field[name] = metrics(target["tp"], target["fp"], target["fn"])
        elif key in ENUMS or key in NUMBERS:
            aggregate["scalar"].update(target)
            by_field[name] = dict(target, exact=ratio(target["correct"], target["total"]),
                                  filledExact=ratio(target["filledCorrect"], target["filled"]))
        else:
            aggregate["text"].update(target)
            by_field[name] = dict(target, similarity=ratio(target["similarity"], target["total"]))
    scalar = aggregate["scalar"]
    return dict(outputs=rationales["outputs"], invalidOrMissing=rationales["invalidOrMissing"],
                exact=ratio(scalar["correct"], scalar["total"]),
                filledExact=ratio(scalar["filledCorrect"], scalar["filled"]),
                aromas=metrics(**{k: aggregate["aromas"][k] for k in ("tp", "fp", "fn")}),
                tastes=metrics(**{k: aggregate["tastes"][k] for k in ("tp", "fp", "fn")}),
                textSimilarity=ratio(aggregate["text"]["similarity"], aggregate["text"]["total"]),
                fields=by_field)


def score(dataset, records):
    units = {}
    statuses = set()
    for folder, notes in tastings(dataset):
        truth = read(folder / "truth.json")
        statuses.add(truth.get("labelStatus", "unreviewed"))
        for note in notes:
            units[(folder.name, "asr", note["id"])] = truth["transcripts"][note["id"]]
        for kind, id_, value in truth_jobs(notes, truth["form"]):
            units[(folder.name, kind, id_)] = value
    groups = defaultdict(dict)
    for row in records:
        kind = row.get("step")
        if kind not in (*KINDS, "asr"):
            continue
        key = (row["tasting"], kind, None if kind == "header" else row["note"])
        if key not in units:
            raise ValueError(f"Result references a note absent from truth: {key}")
        scope = "asr" if kind == "asr" else ("cold" if row.get("source") and row.get("cold") else "extract")
        device = row.get("device", "?")
        source = row.get("source", "audio" if device == "Windows PC" and scope == "asr" else "phone")
        group = (device, row["model"], scope, source)
        index = (row.get("runId"), row["rep"], key)
        if index in groups[group]:
            raise ValueError(f"Duplicate result row: {group} {index}")
        groups[group][index] = row
    summaries = []
    for (device, model, scope, source), rows in groups.items():
        reps = sorted({(run, rep) for run, rep, _ in rows}, key=str)
        steps = {"asr"} if scope == "asr" else ({"brewing"} if scope == "cold" else set(KINDS))
        missing = dict(text="", error="missing result")
        entries = [(kind, gold, rows.get((run, rep, key), missing)) for run, rep in reps
                   for key, gold in units.items() for kind in [key[1]] if kind in steps]
        base = dict(device=device, model=model, scope=scope, source=source, repeats=len(reps),
                    missing=sum(row is missing for _, _, row in entries),
                    errors=sum(bool(row.get("error")) for row in rows.values()))
        for cold, label in ((True, "cold"), (False, "warm")):
            times = [row["totalMs"] for row in rows.values() if row.get("cold") is cold
                     and isinstance(row.get("totalMs"), (int, float)) and not row.get("error")
                     and (row["step"] == "brewing" or scope == "asr")]
            base[label + "MedianMs"] = median(times) if times else None
        base["peakVmHwmKb"] = max((row["vmHwmKb"] for row in rows.values()
                                   if isinstance(row.get("vmHwmKb"), (int, float))), default=None)
        base["peakPssKb"] = max((row["pssKb"] for row in rows.values()
                                 if isinstance(row.get("pssKb"), (int, float))), default=None)
        go = ("thermalStatus", "thermalHeadroom", "batteryTempC", "availMemKb", "prefixCache")
        base["telemetry"] = {name: dict(Counter(str(row[name]) for row in rows.values()
                                                if row.get(name) is not None)) for name in go}
        if scope == "asr":
            word_edits = words = char_edits = chars = 0
            for _, gold, row in entries:
                left, right = normalize(gold), normalize(row.get("text", "") if not row.get("error") else "")
                word_edits += distance(left, right)
                words += len(left)
                left_chars, right_chars = "".join(left), "".join(right)
                char_edits += distance(left_chars, right_chars)
                chars += len(left_chars)
            base.update(wer=ratio(word_edits, words), cer=ratio(char_edits, chars),
                        wordEdits=word_edits, words=words, charEdits=char_edits, chars=chars)
        else:
            base.update(field_scores(entries))
        summaries.append(base)
    def event(row):
        return row.get("step", row.get("event", row.get("type")))

    lifecycle = [row for row in records if event(row) in ("run-start", "run-end", "previous-exit")]
    starts = {row.get("runId") for row in lifecycle if event(row) == "run-start"}
    endings = {row.get("runId") for row in lifecycle if event(row) == "run-end"}
    return dict(labelStatus=sorted(statuses), groups=summaries,
                incompleteRuns=sorted(starts - endings, key=str), runs=lifecycle,
                prefixes=[row for row in records if row.get("step") == "prefix-benchmark"])


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("dataset", type=Path)
    parser.add_argument("results", type=Path, nargs="+")
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    summary = score(args.dataset, [row for path in args.results for row in jsonl(path)])
    if args.output:
        write(args.output, summary)
    else:
        print(json.dumps(summary, ensure_ascii=False, indent=2))
