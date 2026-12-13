"""Synthetic SMOKE fixtures. No private recordings or labels are used."""

import argparse
from math import gcd
import wave

from common import CACHE, ROOT, paths, read, write

SMOKE = {
    "smoke-red": {
        "notes": [
            ("about", None, "Так, красный чай, называется Золотой утёс, из Китая. Беру пять с половиной грамм, сто миллилитров воды, девяносто пять градусов. Посуда гайвань, завариваю проливами. Вода из фильтра. За всю пачку заплатил восемьсот рублей. В целом чай уютный, для вечера. Ой, надо закрыть окно."),
            ("dryLeaf", 0, "Так, сухой лист пахнет корицей и дубовой корой. Ещё чуть-чуть пахнет типографской краской."),
            ("brewing", 1, "Первый, э, десять секунд. Пахнет мёдом. Вкус слегка горький. Ставлю семь из десяти. Ой, чайник щёлкнул."),
            ("brewing", 2, "Секунд пятнадцать держал. Пахнет мятой, а вкус вяжущий. Ну, довольно сухо во рту."),
        ],
        "form": {
            "isTeaTasting": True, "nameRU": "Золотой утёс", "type": "Красный чай (红茶 - Hóng chá)",
            "country": "Китай", "weight": 5.5, "volume": 100, "temperature": 95, "price": 800,
            "water": "из фильтра", "teaware": "Гайвань", "brewingtype": "Проливы (по-китайски)",
            "description": "Уютный, для вечера.",
            "dryAroma": ["Пряный → Корица", "Древесный → Дуб → Дубовая кора"],
            "dryAromaDescription": "Корица, дубовая кора и чуть-чуть типографской краски.",
            "brewings": [
                {"number": 1, "description": "Пахнет мёдом, вкус слегка горький.", "time": 10,
                 "rating": 7, "aromas": ["Сладкий → Мёд"], "tastes": ["Горький → Лёгкая горечь"]},
                {"number": 2, "description": "Пахнет мятой, вяжущий, сухо во рту.", "time": 15,
                 "aromas": ["Травяной → Мята"], "tastes": ["Терпкий → Вяжущий"]},
            ],
        },
    },
    "smoke-oolong": {
        "notes": [
            ("dryLeaf", 0, "Эм, из пакета сухой лист пахнет жасмином. Вот, всё, пока больше ничего."),
            ("about", None, "Название Весенний туман. Это улун, из Китая. Положила четыре с четвертью грамма. Вода Шишкин лес. Кстати, завтра же автобус в семь. В целом чай лёгкий и нежный."),
            ("brewing", 1, "Держала, ну, секунд двадцать. Вода восемьдесят градусов. Пахнет розой, вкус с яблочной кислотой. Поставлю восемь."),
            ("brewing", 2, "Засекла двадцать пять секунд. В запахе ваниль, вкус сливочный. Слушай, чашку подвинь, пожалуйста."),
        ],
        "form": {
            "isTeaTasting": True, "nameRU": "Весенний туман", "type": "Улун (乌龙茶 - Wūlóng chá)",
            "country": "Китай", "weight": 4.25, "water": "Шишкин лес", "temperature": 80,
            "description": "Лёгкий и нежный.",
            "dryAroma": ["Цветочный → Жасмин"], "dryAromaDescription": "Пахнет жасмином.",
            "brewings": [
                {"number": 1, "description": "Пахнет розой, вкус с яблочной кислотой.", "time": 20,
                 "rating": 8, "aromas": ["Цветочный → Роза"], "tastes": ["Кислый → Яблочная кислота"]},
                {"number": 2, "description": "В запахе ваниль, вкус сливочный.", "time": 25,
                 "aromas": ["Сладкий → Ваниль"], "tastes": ["Кремовый → Сливочный"]},
            ],
        },
    },
}


def make_smoke(output):
    import numpy as np
    import sherpa_onnx as sherpa
    from scipy.signal import resample_poly

    descriptors = read(ROOT / "data/descriptors.json")
    vocabulary = {k: set(paths(descriptors[k])) for k in ("aromas", "tastes")}
    piper = CACHE / "vits-piper-ru_RU-dmitri-medium"
    vits = sherpa.OfflineTtsVitsModelConfig()
    vits.model = str(piper / "ru_RU-dmitri-medium.onnx")
    vits.tokens = str(piper / "tokens.txt")
    vits.data_dir = str(piper / "espeak-ng-data")
    vits.noise_scale = 0.5
    vits.noise_scale_w = 0.333
    config = sherpa.OfflineTtsConfig()
    config.model.vits = vits
    config.model.num_threads = 4
    tts = sherpa.OfflineTts(config)
    for name, fixture in SMOKE.items():
        folder = output / name
        form = fixture["form"]
        for entry in [{"aromas": form["dryAroma"]}, *form["brewings"]]:
            for kind, terms in vocabulary.items():
                unknown = set(entry.get(kind, [])) - terms
                if unknown:
                    raise ValueError(f"{name}: {unknown}")
        notes = []
        transcripts = {}
        for index, (kind, number, transcript) in enumerate(fixture["notes"], start=1):
            id_ = f"n{index}"
            file = f"notes/{id_}.wav"
            note = dict(id=id_, file=file, kind=kind)
            if number is not None:
                note["number"] = number
            notes.append(note)
            transcripts[id_] = transcript
            audio = tts.generate(transcript, sid=0, speed=1.0)
            divisor = gcd(16000, audio.sample_rate)
            samples = resample_poly(np.asarray(audio.samples, dtype=np.float32),
                                    16000 // divisor, audio.sample_rate // divisor)
            padded = np.pad(samples, (4000, 9600))
            path = folder / file
            path.parent.mkdir(parents=True, exist_ok=True)
            with wave.open(str(path), "wb") as wav:
                wav.setparams((1, 2, 16000, 0, "NONE", "not compressed"))
                wav.writeframes((np.clip(padded, -1, 1) * 32767).astype("<i2").tobytes())
        write(folder / "meta.json", {"notes": notes})
        write(folder / "truth.json", dict(version=1, labelStatus="SMOKE",
                                         transcripts=transcripts, form=form))
        print(f"SMOKE {name}: {len(notes)} notes", flush=True)


if __name__ == "__main__":
    from pathlib import Path

    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, default=CACHE / "evalset-smoke")
    make_smoke(parser.parse_args().output)
