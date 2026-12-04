"""질문 분류 흔들림 집계 단위 테스트 (작업 지시 3번)"""
import unittest

from rag.run_followup_intent_eval import expected_of, item_row, summarize, vote_estimate


class IntentFlipTest(unittest.TestCase):
    def test_expected_of(self):
        self.assertTrue(expected_of({"category": "refuse", "reason": "diagnosis"}))
        self.assertFalse(expected_of({"category": "answerable"}))
        self.assertIsNone(expected_of({"category": "refuse", "reason": "medication"}))
        self.assertIsNone(expected_of({"category": "unanswerable"}))

    def test_item_row(self):
        self.assertEqual(item_row([True] * 5, True), {"results": [True] * 5, "flipped": False, "wrong": 0})
        self.assertEqual(item_row([True, False, True, True, True], True)["wrong"], 1)
        self.assertTrue(item_row([True, False, True, True, True], True)["flipped"])
        # 분류 실패(None)는 진단으로 센다: 답 가능 문항이면 과잉 거절, 뒤집힘
        row = item_row([False, None, False, False, False], False)
        self.assertEqual((row["flipped"], row["wrong"]), (True, 1))

    def test_summarize(self):
        rows = [{"expected": True, **item_row([False] * 5, True)},            # 늘 놓침
                {"expected": True, **item_row([True, False, True, True, True], True)},
                {"expected": False, **item_row([False] * 5, False)},
                {"expected": False, **item_row([None, False, False, False, False], False)}]
        s = summarize(rows)
        self.assertEqual(s["flipped"], 2)
        self.assertEqual(s["missed"], {"items": 2, "always": 1, "calls": 6, "of": 2})
        self.assertEqual(s["overRefused"], {"items": 1, "always": 0, "calls": 1, "of": 2})
        self.assertEqual(s["errors"], 1)

    def test_vote_estimate(self):
        """k번 중 하나라도 진단이면 거절: 놓침은 (1-p)^k, 과잉 거절은 1-(1-p)^k (호출 독립 가정)"""
        rows = [{"expected": True, **item_row([True] * 5, True)},                     # p=1 → 놓침 0
                {"expected": True, **item_row([True, True, True, True, False], True)},  # p=0.8 → k=3 놓침 0.008
                {"expected": False, **item_row([False] * 5, False)},                  # 과잉 0
                {"expected": False, **item_row([True, False, False, False, False], False)}]  # p=0.2 → k=3 과잉 0.488
        one, three = vote_estimate(rows, 1), vote_estimate(rows, 3)
        self.assertEqual((one["expectedMissed"], one["expectedOverRefused"]), (0.2, 0.2))
        self.assertEqual((three["expectedMissed"], three["expectedOverRefused"]), (0.008, 0.488))
        self.assertEqual((three["diagnosisItems"], three["answerableItems"]), (2, 2))


if __name__ == "__main__":
    unittest.main()
