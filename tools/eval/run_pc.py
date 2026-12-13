import argparse
from datetime import datetime
import json
from pathlib import Path

from common import CACHE, PROMPT, ROOT, jobs, jsonl, model_configs, read, tastings
from llm import server
from speech import transcribe

GRAMMARS = {kind: (ROOT / spec["grammar"]).read_text(encoding="utf-8")
            for kind, spec in PROMPT.items()}


def run_asr(dataset, output, reps):
    for rep in range(1, reps + 1):
        for folder, notes in tastings(dataset):
            for note in notes:
                base = dict(model="gigaam-v4-ctc-e2e-int8", rep=rep, tasting=folder.name,
                            note=note["id"], step="asr", source="audio")
                try:
                    result = transcribe(CACHE, folder / note["file"])
                except Exception as error:
                    result = dict(error=str(error), text="")
                output({**base, **result})
            print(f"ASR {rep} {folder.name}", flush=True)


def run_extraction(dataset, output, args):
    transcripts = {}
    if args.asr:
        for row in jsonl(args.asr):
            if row.get("step") == "asr" and not row.get("error"):
                transcripts.setdefault((row["rep"], row["tasting"]), {})[row["note"]] = row["text"]
    subsets = list(tastings(dataset))

    def candidates():
        for rep in range(1, args.reps + 1):
            for folder, notes in subsets:
                if args.asr:
                    text = transcripts.get((rep, folder.name), {})
                else:
                    text = read(folder / "truth.json")["transcripts"]
                for kind, id_, user in jobs(notes, text):
                    if args.command != "cold" or kind == "brewing":
                        yield rep, folder.name, kind, id_, user

    def extract(api, load, candidate, cold, model):
        rep, tasting, kind, id_, user = candidate
        try:
            result = api.extract(kind, user, GRAMMARS[kind], use_prefix=not cold)
        except Exception as error:
            result = dict(text="", error=str(error))
        result.update(model=model["id"], rep=rep, tasting=tasting, note=id_, step=kind,
                      cold=cold, loadMs=load, source="asr" if args.asr else "truth")
        if cold and "totalMs" in result:
            result["totalMs"] += load
        output(result)

    for model in model_configs():
        if args.model and model["id"] != args.model:
            continue
        if args.command == "cold":
            for candidate in candidates():
                with server(model, args.device) as (api, load):
                    extract(api, load, candidate, True, model)
                print(f"Cold {model['id']} {candidate[:4]}", flush=True)
        else:
            with server(model, args.device) as (api, load):
                counts = api.prepare_prefix()
                output(dict(step="prefix-benchmark", model=model["id"], loadMs=load,
                            **counts, measurements=api.measure_prefix(args.reps)))
                for candidate in candidates():
                    extract(api, 0, candidate, False, model)
                    print(f"Warm {model['id']} {candidate[:4]}", flush=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("command", choices=("asr", "extract", "cold"))
    parser.add_argument("dataset", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--asr", type=Path, help="Use transcripts from this ASR JSONL")
    parser.add_argument("--model", choices=[model["id"] for model in model_configs()])
    parser.add_argument("--device", default="Vulkan0", help="Use 'none' for CPU")
    parser.add_argument("--reps", type=int, default=3)
    args = parser.parse_args()
    if args.reps < 1 or not list(tastings(args.dataset)):
        parser.error("Provide at least one tasting and one repetition")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    run = datetime.now().astimezone().isoformat()
    with args.output.open("x", encoding="utf-8") as file:
        def output(row):
            file.write(json.dumps(dict(runId=run, device="Windows PC", **row),
                                  ensure_ascii=False) + "\n")
            file.flush()

        output(dict(step="run-start", mode=args.command))
        if args.command == "asr":
            run_asr(args.dataset, output, args.reps)
        else:
            run_extraction(args.dataset, output, args)
        output(dict(step="run-end"))


if __name__ == "__main__":
    main()
