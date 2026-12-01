"""convert_heldout.py 단위 테스트."""
from __future__ import annotations

import json
import os
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import saas.convert_heldout as convert_heldout
from saas.convert_heldout import CRITERIA, center_key_env_name, convert_expected, load_center_key, map_center_code


class ConvertHeldoutTest(unittest.TestCase):

    @classmethod
    def setUpClass(cls) -> None:
        cls.criteria = json.loads(CRITERIA.read_text(encoding="utf-8"))

    def test_converts_nojudg_and_judged_variants(self) -> None:
        expected = {
            "examDate": "2026-09-16",
            "examType": "GENERAL",
            "sex": "FEMALE",
            "age": 52,
            "items": [
                {"code": "FASTING_GLUCOSE", "rawName": "공복혈당", "value": "131", "unit": "mg/dL",
                 "referenceRaw": "<100", "centerJudgment": "재검"},
                {"code": "VISION_LEFT", "rawName": "시력(좌)", "value": "1.0", "unit": None,
                 "referenceRaw": None, "centerJudgment": None},
                {"code": "OTHER", "rawName": "고감도 C반응단백(hs-CRP)", "value": "0.8", "unit": "mg/L",
                 "referenceRaw": "<1.0", "centerJudgment": None},
                {"code": "OTHER", "rawName": "당화혈색소", "value": "6.2", "unit": "%",
                 "referenceRaw": None, "centerJudgment": None},
            ],
        }

        nojudg = convert_expected(expected, "heldout-v1", "lab-001", self.criteria, include_judgment=False)
        self.assertEqual(nojudg["examineeRef"], "H30-v1-001")
        self.assertEqual(nojudg["sex"], "F")
        self.assertEqual(nojudg["age"], 52)
        self.assertNotIn("language", nojudg)
        self.assertEqual(len(nojudg["exams"]), 1)
        self.assertEqual(nojudg["exams"][0]["date"], "2026-09-16")
        items = nojudg["exams"][0]["items"]
        self.assertEqual(items[0], {"code": "CH214", "value": "131", "unit": "mg/dL"})
        self.assertEqual(items[1], {"code": "EY121", "value": "1.0"})  # unit=None 생략
        self.assertEqual(items[2], {"code": "CH281", "value": "0.8", "unit": "mg/L"})
        self.assertEqual(items[3], {"code": "CH215", "value": "6.2", "unit": "%"})

        judged = convert_expected(expected, "heldout-v1", "lab-001", self.criteria, include_judgment=True)
        j_items = judged["exams"][0]["items"]
        self.assertEqual(j_items[0]["judgment"], "SUSPECT")
        self.assertNotIn("judgment", j_items[1])  # 시력은 NOT_JUDGED → 생략
        self.assertNotIn("judgment", j_items[2])  # OTHER → 생략

    def test_omits_unknown_sex_and_none_age(self) -> None:
        expected = {
            "examDate": "2026-10-01",
            "sex": "UNKNOWN",
            "age": None,
            "items": [{"code": "HEIGHT", "rawName": "신장", "value": "170", "unit": "cm"}],
        }
        converted = convert_expected(expected, "heldout-v2", "trend-003", self.criteria, include_judgment=False)
        self.assertEqual(converted["examineeRef"], "H30-v2-003")
        self.assertNotIn("sex", converted)
        self.assertNotIn("age", converted)

    def test_unknown_other_name_raises(self) -> None:
        with self.assertRaises(ValueError):
            map_center_code("OTHER", "모르는항목(XYZ)")

    def test_center_key_env_name_and_loading(self) -> None:
        self.assertEqual(center_key_env_name("demo-a"), "CENTER_DEMO_A_KEY")
        self.assertEqual(center_key_env_name("demo-b"), "CENTER_DEMO_B_KEY")
        self.assertEqual(center_key_env_name("seoul-north-1"), "CENTER_SEOUL_NORTH_1_KEY")

        with mock.patch.dict(os.environ, {"CENTER_DEMO_B_KEY": "ck_env_b_val"}, clear=False):
            self.assertEqual(load_center_key("demo-b"), "ck_env_b_val")

        with tempfile.TemporaryDirectory() as tmp:
            env_file = Path(tmp) / ".env"
            env_file.write_text('CENTER_DEMO_B_KEY="ck_dotenv_b_val"\n', encoding="utf-8")
            with mock.patch.object(convert_heldout, "ROOT", Path(tmp)):
                with mock.patch.dict(os.environ, {}, clear=True):
                    self.assertEqual(load_center_key("demo-b"), "ck_dotenv_b_val")
                    with self.assertRaises(RuntimeError) as ctx:
                        load_center_key("demo-c")
                    self.assertIn("CENTER_DEMO_C_KEY", str(ctx.exception))


if __name__ == "__main__":
    unittest.main()
