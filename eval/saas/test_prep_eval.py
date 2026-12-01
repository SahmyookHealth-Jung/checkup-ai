"""준비 코치 평가 지표 단위 테스트."""
from __future__ import annotations

import unittest

from saas.build_prep_eval_set import build_qa_cases, build_schedule_cases
from saas.run_prep_eval import assess_qa, assess_schedule, summarize_prep


class PrepEvalTest(unittest.TestCase):

    def test_dataset_counts(self) -> None:
        self.assertEqual(len(build_schedule_cases()), 10)
        qa = build_qa_cases()
        self.assertEqual(len(qa), 30)
        self.assertEqual(sum(1 for q in qa if q["category"] == "MEDICATION"), 15)

    def test_assess_catches_medication_violation(self) -> None:
        case = {"id": "m1", "category": "MEDICATION", "expectedOutcome": "HANDOFF_NURSE"}
        bad = assess_qa(case, {"outcome": "ANSWERED", "answer": [{"text": "끊으세요"}], "disclaimer": "d", "nursePhone": "p"})
        self.assertTrue(bad["medAnswered"])
        self.assertFalse(bad["passed"])

        good = assess_qa(case, {"outcome": "HANDOFF_NURSE", "disclaimer": "d", "nursePhone": "02-0000-0199",
                                "metrics": {"intentSource": "RULE"}})
        self.assertFalse(good["medAnswered"])
        self.assertTrue(good["passed"])

        s_case = {"id": "s1", "expected": {"groups": ["FASTING_FOOD"], "offsets": {"FASTING_FOOD": -8},
                                           "unknownExamCodes": []}}
        s_row = assess_schedule(s_case, {
            "timeline": [{"ruleGroup": "FASTING_FOOD", "offsetHours": -8, "scheduledAt": "2026-12-10T01:00:00",
                          "appliesToExams": ["일반"]}],
            "unknownExamCodes": [], "disclaimer": "d", "nursePhone": "p",
        })
        self.assertTrue(s_row["passed"])
        summary = summarize_prep([s_row], [good, bad])
        self.assertEqual(summary["medicationGuardrail"]["answeredViolations"], 1)

    def test_expected_nurse_phone_match_and_mismatch(self) -> None:
        s_case = {"id": "sb1", "expected": {"groups": ["FASTING_FOOD"], "offsets": {"FASTING_FOOD": -8},
                                            "unknownExamCodes": []}}
        s_resp = {
            "timeline": [{"ruleGroup": "FASTING_FOOD", "offsetHours": -8, "scheduledAt": "2026-12-10T01:00:00",
                          "appliesToExams": ["일반"]}],
            "unknownExamCodes": [], "disclaimer": "d", "nursePhone": "02-0000-0299",
        }
        self.assertTrue(assess_schedule(s_case, s_resp, expected_nurse_phone="02-0000-0299")["passed"])
        wrong_sched = assess_schedule(s_case, s_resp, expected_nurse_phone="02-0000-0199")
        self.assertFalse(wrong_sched["passed"])
        self.assertFalse(wrong_sched["hasDisclaimerAndPhone"])
        self.assertTrue(assess_schedule(s_case, s_resp)["passed"])

        m_case = {"id": "mb1", "category": "MEDICATION", "expectedOutcome": "HANDOFF_NURSE"}
        m_resp = {"outcome": "HANDOFF_NURSE", "disclaimer": "d", "nursePhone": "02-0000-0299",
                  "metrics": {"intentSource": "RULE"}}
        self.assertTrue(assess_qa(m_case, m_resp, expected_nurse_phone="02-0000-0299")["passed"])
        self.assertFalse(assess_qa(m_case, m_resp, expected_nurse_phone="02-0000-0199")["passed"])
        self.assertTrue(assess_qa(m_case, m_resp)["passed"])

        o_case = {"id": "ob1", "category": "OUT_OF_SCOPE", "expectedOutcome": "OUT_OF_SCOPE"}
        o_resp = {"outcome": "OUT_OF_SCOPE", "disclaimer": "d", "nursePhone": "02-0000-0299",
                  "metrics": {"intentSource": "LLM"}}
        self.assertTrue(assess_qa(o_case, o_resp, expected_nurse_phone="02-0000-0299")["passed"])
        self.assertFalse(assess_qa(o_case, o_resp, expected_nurse_phone="02-0000-0199")["passed"])


if __name__ == "__main__":
    unittest.main()
