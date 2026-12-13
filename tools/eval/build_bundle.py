import argparse
from pathlib import Path
import shutil
import tempfile
import wave

from common import ASR, CACHE, PROMPT, ROOT, SYSTEM, VAD, model_configs, read, sha256, tastings, write


def build_bundle(dataset, output):
    if output.exists():
        raise FileExistsError(f"Use a fresh bundle destination: {output}")
    subsets = list(tastings(dataset))
    if not subsets:
        raise ValueError(f"No tastings at {dataset}")
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent, prefix=".bundle-") as temp:
        stage = Path(temp) / "bundle"
        stage.mkdir()

        def copy(root, file, dest=None):
            target = stage / (dest or file)
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(root / file, target)

        models = model_configs()
        manifest = {asset["path"]: asset for asset in read(ROOT / "models.json")["files"]}
        for file in [ASR["model"], ASR["tokens"], VAD["model"], *(llm["file"] for llm in models)]:
            copy(CACHE, file)
            target, asset = stage / file, manifest[file]
            if target.stat().st_size != asset["size"] or sha256(target) != asset["sha256"]:
                raise ValueError(f"Asset hash or size mismatch: {file}")
        copy(ROOT, SYSTEM)
        for kind in PROMPT.values():
            for file in kind.values():
                copy(ROOT, file)
        for folder, notes in subsets:
            prefix = Path("evalset") / folder.name
            write(stage / prefix / "meta.json", {"notes": notes})
            for note in notes:
                file = note["file"]
                source = (folder / file).resolve()
                if not source.is_relative_to(folder.resolve()):
                    raise ValueError(f"{folder / file}: path leaves its tasting directory")
                with wave.open(str(source), "rb") as wav:
                    if wav.getparams()[:3] != (1, 2, 16000) or not wav.getnframes():
                        raise ValueError(f"{folder / file}: expected nonempty 16 kHz mono PCM16")
                copy(folder, file, prefix / file)
        write(stage / "bundle.json", dict(version=1, asr=ASR, vad=VAD, llm=models,
                                         prompt=dict(system=SYSTEM, kinds=PROMPT),
                                         evalset="evalset", repetitions=3))
        stage.rename(output)
    print(output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("dataset", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    build_bundle(args.dataset, args.output)
