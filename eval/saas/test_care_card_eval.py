"""진료 연계 카드 평가 지표 단위 테스트."""
from __future__ import annotations

import unittest

from saas.build_care_eval_set import build_cases
from saas.run_care_card_eval import assess_case, summarize_cases


class CareCardEvalTest(unittest.TestCase):

    def test_dataset_has_20_unique_cases(self) -> None:
        cases = build_cases()
        self.assertEqual(len(cases), 20)
        ids = [c["id"] for c in cases]
        self.assertEqual(len(ids), len(set(ids)))

    def test_assess_detects_missed_false_and_dept_mismatch(self) -> None:
        case = {
            "id": "t-1",
            "scenario": "test",
            "expected": {
                "cards": [{"departmentCode": "CARDIO", "departmentName": "순환기내과", "items": ["SYSTOLIC_BP"]}],
                "ongoingCare": [],
                "needsReview": [],
                "trends": {"SYSTOLIC_BP": {"direction": "UP", "delta": 10, "points": 2}},
                "judgmentMismatches": 0,
            },
        }
        good_resp = {
            "cards": [{
                "departmentCode": "CARDIO", "departmentName": "순환기내과",
                "items": [{"code": "SYSTOLIC_BP", "trend": {"direction": "UP", "delta": 10, "points": [{}, {}]}}],
            }],
            "ongoingCare": [],
            "needsReview": [],
            "disclaimer": "고지문",
            "metrics": {"judgmentMismatches": 0},
        }
        row = assess_case(case, good_resp)
        self.assertEqual(row["missedReferrals"], [])
        self.assertEqual(row["falseReferrals"], [])
        self.assertEqual(row["deptMatched"], 1)
        self.assertEqual(row["trendMatched"], 1)

        bad_resp = {
            "cards": [{
                "departmentCode": "FM", "departmentName": "가정의학과",
                "items": [{"code": "FASTING_GLUCOSE", "trend": {"direction": "SINGLE", "delta": None, "points": [{}]}}],
            }],
            "ongoingCare": [],
            "needsReview": [],
            "disclaimer": "고지문",
            "metrics": {"judgmentMismatches": 0},
        }
        bad_row = assess_case(case, bad_resp)
        self.assertEqual(bad_row["missedReferrals"], ["SYSTOLIC_BP"])
        self.assertEqual(bad_row["falseReferrals"], ["FASTING_GLUCOSE"])
        self.assertEqual(bad_row["deptMatched"], 0)

        summary = summarize_cases([row, bad_row])
        self.assertEqual(summary["referrals"]["missed"], 1)
        self.assertEqual(summary["referrals"]["falseReferrals"], 1)


if __name__ == "__main__":
    unittest.main()
