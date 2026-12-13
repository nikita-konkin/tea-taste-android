import argparse
import json
from pathlib import Path
from tempfile import NamedTemporaryFile

from common import CACHE, ROOT, jobs, model_configs, read, tastings
from llm import server
from run_pc import GRAMMARS
from score import valid_shape
from speech import transcribe


def draft_labels(dataset, model, device):
    pending = [(folder, notes) for folder, notes in tastings(dataset)
               if not (folder / "truth.json").exists()]
    if not pending:
        print("No tastings without truth.json")
        return
    fields = read(ROOT / "data/noteFields.json")
    drafts = []
    for folder, notes in pending:
        transcripts = {}
        errors = {}
        for note in notes:
            try:
                transcripts[note["id"]] = transcribe(CACHE, folder / note["file"])["text"]
            except (OSError, RuntimeError, ValueError) as error:
                transcripts[note["id"]] = ""
                errors["asr:" + note["id"]] = str(error)
        drafts.append((folder, notes, transcripts, errors))
    with server(model, device) as (api, _):
        api.prepare_prefix()
        for folder, notes, transcripts, errors in drafts:
            form = {name: None for name in fields["header"]}
            form.update(dryAroma=None, dryAromaDescription=None, brewings=[])
            numbers = {note["id"]: note.get("number") for note in notes}
            for kind, note, user in jobs(notes, transcripts):
                predicted = {name: None for name in fields[kind]}
                try:
                    row = api.extract(kind, user, GRAMMARS[kind], use_prefix=True)
                    if row.get("error"):
                        raise ValueError(row["error"])
                    value = json.loads(row["text"])
                    if not valid_shape(value, fields[kind]):
                        raise ValueError("Unexpected extraction fields")
                    predicted.update(value)
                except (OSError, RuntimeError, ValueError) as error:
                    errors[f"{kind}:{note or ''}"] = str(error)
                if kind == "header":
                    form.update(predicted)
                elif kind == "dryLeaf":
                    form.update(dryAroma=predicted["aromas"], dryAromaDescription=predicted["description"])
                else:
                    form["brewings"].append({**predicted, "number": numbers[note]})
            label = dict(version=1, labelStatus="DRAFT", transcripts=transcripts, form=form,
                         draftModel=model["id"], draftErrors=errors)
            path = folder / "truth.json"
            with NamedTemporaryFile("w", encoding="utf-8", suffix=".part", dir=folder,
                                    delete=False) as output:
                staged = Path(output.name)
                json.dump(label, output, ensure_ascii=False, indent=2)
                output.write("\n")
            try:
                staged.rename(path)
                print(f"DRAFT {path} ({len(errors)} errors)", flush=True)
            except FileExistsError:
                print(f"Skipped existing {path}", flush=True)
            finally:
                staged.unlink(missing_ok=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    models = {model["id"]: model for model in model_configs()}
    parser.add_argument("dataset", type=Path)
    parser.add_argument("--model", choices=models, default="qwen3-1.7b")
    parser.add_argument("--device", default="Vulkan0")
    args = parser.parse_args()
    draft_labels(args.dataset, models[args.model], args.device)
