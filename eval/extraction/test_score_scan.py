"""score_scan.py와 run_vision.py 단위 테스트.  실행: .venv/bin/python -m unittest discover -s extraction -t ."""
from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

from extraction.run_vision import (
    MaskingRejectedError,
    assert_masked_image,
    assert_masking_applied,
    load_output_schema,
    load_system_prompt,
    process_report,
)
from extraction.score_scan import (
    compute_needs_review_stats,
    compute_value_loss,
    filter_split,
    score_pii_directory,
)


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

    def test_fail_closed_rejects_zero_masked_boxes_without_calling_api(self):
        class FailingClient:
            def __getattr__(self, name):
                raise AssertionError(f"거절된 보고서에서 API 클라이언트({name})가 호출되면 안 된다")

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report_dir = root / "guide-002"
            report_dir.mkdir()
            (report_dir / "masked-p1.png").write_bytes(b"fake-png")
            (report_dir / "ocr.txt").write_text("신체 계측 165.0", encoding="utf-8")
            (report_dir / "meta.json").write_text(
                json.dumps({"id": "guide-002", "totalMaskedBoxes": 0, "redactionCounts": {}}),
                encoding="utf-8",
            )
            with self.assertRaises(MaskingRejectedError):
                assert_masking_applied(report_dir)

            replay_in = root / "replay_in"
            replay_in.mkdir()
            doc = process_report(FailingClient(), "sys", {}, "guide-002", report_dir, 1, replay_in)
            self.assertTrue(doc["rejected"])
            self.assertEqual(doc["costUsd"], 0.0)
            self.assertFalse((replay_in / "guide-002.json").exists())

    def test_value_loss_and_split_and_o2_residual(self):
        expected = [
            {"code": "FASTING_GLUCOSE", "value": "112"},
            {"code": "HEMOGLOBIN", "value": "14.5"},
            {"code": "URINE_PROTEIN", "value": "음성"},
        ]
        # 112와 음성은 칠하기 전 읽혔고, 14.5는 애초에 못 읽힘. 칠한 뒤 112가 사라짐 → 값 손실 1건
        vloss = compute_value_loss(expected, "공복혈당 112 mg/dL 요단백 음성", "공복혈당 요단백 음성")
        self.assertEqual(vloss["readableBefore"], 2)
        self.assertEqual(vloss["lostAfter"], 1)
        self.assertEqual(vloss["lostCodes"], ["FASTING_GLUCOSE"])

        rows = [{"id": f"lab-{i:03d}"} for i in range(1, 11)]
        self.assertEqual([r["id"] for r in filter_split(rows, "dev")], [f"lab-{i:03d}" for i in range(1, 6)])
        self.assertEqual([r["id"] for r in filter_split(rows, "test")], [f"lab-{i:03d}" for i in range(6, 11)])

        with tempfile.TemporaryDirectory() as tmp:
            scan_dir = Path(tmp)
            d1 = scan_dir / "guide-001"
            d1.mkdir()
            (d1 / "ocr.txt").write_text("강*지 님", encoding="utf-8")
            (d1 / "masked-ocr.txt").write_text("님", encoding="utf-8")
            (d1 / "masked-ocr-o2.txt").write_text("강*지 님", encoding="utf-8")  # O2로만 잔존 확인됨
            (d1 / "meta.json").write_text(
                json.dumps({"id": "guide-001", "totalOcrMs": 300, "totalMaskedBoxes": 0, "redactionCounts": {}}),
                encoding="utf-8",
            )
            stats = score_pii_directory([{"id": "guide-001", "pii": {"NAME": ["강*지"]}}], scan_dir)
            self.assertEqual(stats["maskedResidual"], 0)
            self.assertEqual(stats["maskedResidualO2"], 1)
            self.assertEqual(stats["rejectedCount"], 1)


if __name__ == "__main__":
    unittest.main()
