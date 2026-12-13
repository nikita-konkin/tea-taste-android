import json
from pathlib import Path
import tempfile
import unittest

from common import CACHE, PROMPT, ROOT, format_template, jobs, jsonl, model_configs, paths, read, write
from grammar_validator import validator
from score import counts, distance, exact, metrics, normalize, score, text_similarity

VOCAB = read(ROOT / "data/descriptors.json")
RUNTIME = CACHE / ("llama-" + read(ROOT / "models.json")["llamaCpp"]) / "llama.dll"


@unittest.skipUnless(RUNTIME.is_file() and (CACHE / model_configs()[1]["file"]).is_file(),
                     "Install the pinned llama.cpp and Qwen vocabulary to validate GBNF")
class GrammarTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.check = staticmethod(cls.enterClassContext(validator()))

    def accepts_paths(self, kind, field, terms):
        grammar = (ROOT / PROMPT[kind]["grammar"]).read_text(encoding="utf-8")
        fields = read(ROOT / "data/noteFields.json")
        form = dict.fromkeys(fields[kind])
        form["number"] = 1 if kind == "brewing" else 0
        form[field] = terms
        return self.check(grammar, json.dumps(form, ensure_ascii=False))

    def test_every_aroma_can_appear_in_a_dry_leaf_result(self):
        self.assertTrue(self.accepts_paths("dryLeaf", "aromas", paths(VOCAB["aromas"])))

    def test_every_aroma_can_appear_in_a_brewing_result(self):
        self.assertTrue(self.accepts_paths("brewing", "aromas", paths(VOCAB["aromas"])))

    def test_every_taste_can_appear_in_a_brewing_result(self):
        self.assertTrue(self.accepts_paths("brewing", "tastes", paths(VOCAB["tastes"])))

    def test_an_invented_aroma_under_a_known_parent_is_rejected(self):
        self.assertFalse(self.accepts_paths("dryLeaf", "aromas", ["Древесный → Дуб → Лунная стружка"]))

    def test_an_invented_taste_under_a_known_parent_is_rejected(self):
        self.assertFalse(self.accepts_paths("brewing", "tastes", ["Горький → Конфетная оболочка"]))

    def test_header_accepts_an_escaped_json_string(self):
        grammar = (ROOT / PROMPT["header"]["grammar"]).read_text(encoding="utf-8")
        form = dict.fromkeys(read(ROOT / "data/noteFields.json")["header"])
        form["nameRU"] = '龙\\山\n"пятый"'
        self.assertTrue(self.check(grammar, json.dumps(form, ensure_ascii=False)))

    def test_a_truncated_header_cannot_end(self):
        grammar = (ROOT / PROMPT["header"]["grammar"]).read_text(encoding="utf-8")
        self.assertFalse(self.check(grammar, '{"isTeaTasting": true'))


class TemplateTests(unittest.TestCase):
    def test_transcript_placeholders_and_braces_are_inserted_verbatim(self):
        self.assertEqual(format_template("[{number}] {transcript}", number=7,
                                         transcript=" {number}\n{слово} "), "[7]  {number}\n{слово} ")

    def test_header_uses_brewing_one_even_if_the_recording_order_differs(self):
        notes = [{"id": "x9", "kind": "brewing", "number": 4},
                 {"id": "odd", "kind": "brewing", "number": 1}]
        result = list(jobs(notes, {"x9": "лишнее", "odd": "вода"}))[-1]
        self.assertEqual(result[2].splitlines()[-1], "[Пролив 1] вода")

    def test_missing_header_notes_are_replaced_by_empty_strings(self):
        result = list(jobs([], {}))[-1]
        self.assertEqual(result[2].splitlines()[-2:], ["[О чае] ", "[Пролив 1] "])


class ScoreTests(unittest.TestCase):
    def test_spoken_and_written_decimals_and_units_normalize_identically(self):
        self.assertEqual(normalize("Ёлка: пять с половиной граммов, девяносто пять градусов."),
                         normalize("елка 5,50 г — 95°C"))

    def test_independent_adjacent_small_numbers_stay_separate(self):
        self.assertEqual(normalize("пять пятнадцать грамм"), ["5", "15", "грамм"])

    def test_edit_distance_combines_substitution_and_insertion(self):
        self.assertEqual(distance(["а", "б", "д"], ["а", "в", "г", "д"]), 2)

    def test_an_empty_reference_still_counts_insertions(self):
        self.assertEqual(distance([], "ба"), 2)

    def test_set_metrics_use_micro_counts_and_ignore_duplicate_paths(self):
        result = metrics(*counts(set(["а", "а", "б"]), set(["а", "д", "г"])))
        self.assertEqual((result["precision"], result["recall"], result["f1"]), (1/3, 1/2, 2/5))

    def test_equal_numeric_values_can_have_different_json_numeric_types(self):
        self.assertTrue(exact(95, 95.0))

    def test_a_boolean_does_not_count_as_the_number_one(self):
        self.assertFalse(exact(1, True))

    def test_an_empty_prediction_scores_zero_against_nonempty_text(self):
        self.assertEqual(text_similarity("Мёд, сухо.", None), 0)

    def test_a_missing_phone_note_counts_as_deletions(self):
        with tempfile.TemporaryDirectory() as temp:
            dataset = Path(temp)
            folder = dataset / "uneven"
            notes = [dict(id="x", kind="about", file="notes/x.wav"),
                     dict(id="weird-1", kind="brewing", file="notes/weird.wav", number=7)]
            write(folder / "meta.json", {"notes": notes})
            write(folder / "truth.json", dict(transcripts={"x": "слово", "weird-1": "чай готов"}, form={}))
            records = [dict(model="phone", rep=1, tasting="uneven", note="x", step="asr", text="слово")]
            summary = score(dataset, records)
        self.assertEqual(summary["groups"][0]["wer"], 2/3)

    def test_an_interrupted_phone_run_keeps_its_completed_rows(self):
        with tempfile.TemporaryDirectory() as temp:
            file = Path(temp) / "results.jsonl"
            file.write_text('{"type":"run-start"}\n{"tasting":"une', encoding="utf-8")
            rows = list(jsonl(file))
        self.assertEqual(rows, [{"type": "run-start"}])


if __name__ == "__main__":
    unittest.main()
