"""score_scan.py와 run_vision.py 단위 테스트.  실행: .venv/bin/python -m unittest discover -s extraction -t ."""
from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

from extraction.run_vision import assert_masked_image, load_output_schema, load_system_prompt
from extraction.score_scan import compute_needs_review_stats, score_pii_directory


class ScoreScanTest(unittest.TestCase):

    def test_pii_residual_and_pre_mask_found_on_two_reports(self):
        with tempfile.TemporaryDirectory() as tmp:
            scan_dir = Path(tmp)
            manifest = [
                {"id": "guide-001", "pii": {"NAME": ["강*지"]}},
                {"id": "lab-001", "pii": {"RECORD_NUMBER": ["SYN-50520"], "NAME": ["홍*동"]}},
            ]
            # 보고서 1: 칠하기 전 OCR에 보이고, 칠한 뒤에는 사라짐 (잘 가림)
            d1 = scan_dir / "guide-001"
            d1.mkdir()
            (d1 / "ocr.txt").write_text("강 * 지 님 (여, 만 56세)\n공복혈당 98", encoding="utf-8")
            (d1 / "masked-ocr.txt").write_text("님 (여, 만 56세)\n공복혈당 98", encoding="utf-8")
            (d1 / "meta.json").write_text(
                json.dumps({"id": "guide-001", "totalOcrMs": 420, "totalMaskedOcrMs": 410,
                            "totalMaskedBoxes": 3, "redactionCounts": {"NAME": 1}}),
                encoding="utf-8",
            )

            # 보고서 2: SYN-50520은 칠한 뒤에도 남음(잔존 1건), 홍*동은 OCR이 오인식(홍4동)해 전/후 모두 없음
            d2 = scan_dir / "lab-001"
            d2.mkdir()
            (d2 / "ocr.txt").write_text("등록번호: SYN-50520 이름: 홍4동", encoding="utf-8")
            (d2 / "masked-ocr.txt").write_text("등록번호: SYN - 50520 이름: 홍4동", encoding="utf-8")
            (d2 / "meta.json").write_text(
                json.dumps({"id": "lab-001", "totalOcrMs": 500, "totalMaskedOcrMs": 490,
                            "totalMaskedBoxes": 0, "redactionCounts": {}}),
                encoding="utf-8",
            )

            stats = score_pii_directory(manifest, scan_dir)
            self.assertEqual(stats["totalPii"], 3)
            # 강*지(공백 제거 일치) + SYN-50520 = 2/3
            self.assertEqual(stats["preMaskOcrFound"], 2)
            self.assertAlmostEqual(stats["preMaskOcrFoundRate"], round(2 / 3, 4))
            # SYN-50520만 masked-ocr.txt에 공백 제거 후 남음 = 1/3
            self.assertEqual(stats["maskedResidual"], 1)
            self.assertAlmostEqual(stats["maskedResidualRate"], round(1 / 3, 4))
            self.assertEqual(stats["residualReports"], [{"id": "lab-001", "types": ["RECORD_NUMBER"], "count": 1}])
            # PII 원문 값이 요약 JSON에 노출되지 않아야 한다
            dumped = json.dumps(stats, ensure_ascii=False)
            self.assertNotIn("강*지", dumped)
            self.assertNotIn("SYN-50520", dumped)
            self.assertNotIn("홍*동", dumped)

    def test_needs_review_rate_on_two_reports(self):
        # 보고서 1: 3개 추출, 1개 UNGROUNDED_VALUE
        # 보고서 2: 2개 추출, 1개 가능 범위 밖(needsReview), 1개 UNGROUNDED_VALUE
        # 총 뽑은 값 5개 중 OCR 대조에 걸린 값 3개 → 0.6
        first_passes = [
            [{"code": "HEIGHT", "value": "165"}, {"code": "WEIGHT", "value": "60"}, {"code": "AST", "value": "25"}],
            [{"code": "FASTING_GLUCOSE", "value": "1120"}, {"code": "ALT", "value": "31"}],
        ]
        replayed = [
            {
                "issues": [{"type": "UNGROUNDED_VALUE", "code": "AST", "detail": "25"}],
                "needsReview": [],
            },
            {
                "issues": [
                    {"type": "IMPLAUSIBLE", "code": "FASTING_GLUCOSE", "detail": "가능 범위 밖: 1120"},
                    {"type": "UNGROUNDED_VALUE", "code": "ALT", "detail": "31"},
                ],
                "needsReview": [{"code": "FASTING_GLUCOSE", "rawName": "공복혈당", "value": "1120", "reason": "범위 밖"}],
            },
        ]

        nr = compute_needs_review_stats(first_passes, replayed)
        self.assertEqual(nr["extractedTotal"], 5)
        self.assertEqual(nr["ocrCheckFlagged"], 3)
        self.assertEqual(nr["ungroundedValue"], 2)
        self.assertEqual(nr["outOfRangeNeedsReview"], 1)
        self.assertAlmostEqual(nr["rate"], 0.6)


class RunVisionGuardTest(unittest.TestCase):

    def test_rejects_unmasked_image_path(self):
        assert_masked_image(Path("/tmp/masked-p1.png"))
        with self.assertRaises(ValueError):
            assert_masked_image(Path("/tmp/guide-001-p1.png"))
        with self.assertRaises(ValueError):
            assert_masked_image(Path("/tmp/masked-p1.jpg"))

    def test_loads_prompt_and_schema_from_backend_sources(self):
        prompt = load_system_prompt()
        self.assertIn("FASTING_GLUCOSE", prompt)
        self.assertNotIn("{codeTable}", prompt)

        schema = load_output_schema()
        item_props = schema["properties"]["items"]["items"]["properties"]
        self.assertIn("FASTING_GLUCOSE", item_props["code"]["enum"])
        self.assertIn("OTHER", item_props["code"]["enum"])
        self.assertEqual(set(schema["properties"].keys()), {"examDate", "examType", "sex", "age", "items"})


if __name__ == "__main__":
    unittest.main()
