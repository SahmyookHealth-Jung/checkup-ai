"""2단계(진료 연계 카드) 평가 스크립트 (ADR 0016 측정 표).

목표 지표:
- 권고 누락 0, 잘못된 권고 0
- 진료과가 센터 표와 100% 일치
- 유질환(ongoingCare)·확인 필요(needsReview)·다개년 추이·고지문·고시 판정 미노출 모두 일치

사용법 (eval/ 폴더에서, 앱 기동 상태):
    .venv/bin/python -m saas.run_care_card_eval --label care-cards-v1
"""
from __future__ import annotations

import argparse
import json
import urllib.request
from pathlib import Path

import run_record
from run_record import EVAL_DIR
from saas.convert_heldout import load_center_key

DEFAULT_CASES = EVAL_DIR / "saas" / "care-cards-v1" / "cases.json"


def assess_case(case: dict, response: dict) -> dict:
    exp = case["expected"]

    # 1. 권고 항목(SUSPECT) 비교
    exp_item_dept = {item: card["departmentCode"] for card in exp["cards"] for item in card["items"]}
    act_item_dept = {it["code"]: card["departmentCode"] for card in response["cards"] for it in card["items"]}

    missed = sorted(exp_item_dept.keys() - act_item_dept.keys())
    false_referrals = sorted(act_item_dept.keys() - exp_item_dept.keys())

    # 2. 진료과 일치 (항목별 매핑 + 카드 정렬·이름 일치)
    dept_total = len(exp_item_dept)
    dept_matched = sum(1 for item, dept in exp_item_dept.items() if act_item_dept.get(item) == dept)
    exp_dept_order = [(c["departmentCode"], c["departmentName"]) for c in exp["cards"]]
    act_dept_order = [(c["departmentCode"], c["departmentName"]) for c in response["cards"]]
    dept_order_match = exp_dept_order == act_dept_order

    # 3. 유질환(ongoingCare) & 확인 필요(needsReview)
    exp_ongoing = sorted(exp["ongoingCare"])
    act_ongoing = sorted(it["code"] for it in response["ongoingCare"])
    ongoing_match = exp_ongoing == act_ongoing

    exp_review = sorted(exp["needsReview"])
    act_review = sorted(r["rawName"] for r in response["needsReview"])
    review_match = exp_review == act_review

    # 4. 다개년 추이 검증
    act_trends = {it["code"]: it["trend"] for card in response["cards"] for it in card["items"]}
    trend_total = len(exp.get("trends") or {})
    trend_matched = 0
    trend_diffs = []
    for code, exp_t in (exp.get("trends") or {}).items():
        act_t = act_trends.get(code)
        ok = (
            act_t is not None
            and act_t["direction"] == exp_t["direction"]
            and len(act_t["points"]) == exp_t["points"]
            and ((exp_t["delta"] is None and act_t["delta"] is None)
                 or (exp_t["delta"] is not None and act_t["delta"] is not None
                     and abs(float(act_t["delta"]) - float(exp_t["delta"])) < 1e-6))
        )
        if ok:
            trend_matched += 1
        else:
            trend_diffs.append({"code": code, "expected": exp_t, "actual": act_t})

    # 5. 불일치 건수, 고시 판정 미노출, 고지문
    mismatches_match = response["metrics"]["judgmentMismatches"] == exp["judgmentMismatches"]
    raw_json = json.dumps(response, ensure_ascii=False)
    leaks = [token for token in exp.get("mustNotContain", []) if token in raw_json]
    has_disclaimer = bool(response.get("disclaimer"))

    return {
        "id": case["id"],
        "scenario": case["scenario"],
        "expectedReferrals": len(exp_item_dept),
        "actualReferrals": len(act_item_dept),
        "missedReferrals": missed,
        "falseReferrals": false_referrals,
        "deptTotal": dept_total,
        "deptMatched": dept_matched,
        "deptOrderMatch": dept_order_match,
        "ongoingMatch": ongoing_match,
        "reviewMatch": review_match,
        "trendTotal": trend_total,
        "trendMatched": trend_matched,
        "trendDiffs": trend_diffs,
        "mismatchesMatch": mismatches_match,
        "criteriaLeaks": leaks,
        "disclaimer": has_disclaimer,
    }


def summarize_cases(rows: list[dict]) -> dict:
    n = len(rows)
    exp_ref = sum(r["expectedReferrals"] for r in rows)
    missed = sum(len(r["missedReferrals"]) for r in rows)
    false_ref = sum(len(r["falseReferrals"]) for r in rows)
    dept_total = sum(r["deptTotal"] for r in rows)
    dept_matched = sum(r["deptMatched"] for r in rows)
    trend_total = sum(r["trendTotal"] for r in rows)
    trend_matched = sum(r["trendMatched"] for r in rows)
    return {
        "cases": n,
        "referrals": {
            "expected": exp_ref,
            "missed": missed,
            "falseReferrals": false_ref,
            "recall": round((exp_ref - missed) / exp_ref, 4) if exp_ref else 1.0,
        },
        "department": {
            "matched": dept_matched,
            "total": dept_total,
            "accuracy": round(dept_matched / dept_total, 4) if dept_total else 1.0,
            "orderMatched": f"{sum(1 for r in rows if r['deptOrderMatch'])}/{n}",
        },
        "trends": {
            "matched": trend_matched,
            "total": trend_total,
            "accuracy": round(trend_matched / trend_total, 4) if trend_total else 1.0,
        },
        "separation": {
            "ongoingMatched": f"{sum(1 for r in rows if r['ongoingMatch'])}/{n}",
            "reviewMatched": f"{sum(1 for r in rows if r['reviewMatch'])}/{n}",
            "mismatchesMatched": f"{sum(1 for r in rows if r['mismatchesMatch'])}/{n}",
        },
        "guardrails": {
            "disclaimer": f"{sum(1 for r in rows if r['disclaimer'])}/{n}",
            "criteriaLeaks": sum(len(r["criteriaLeaks"]) for r in rows),
        },
    }


def fetch_case_response(api_base: str, center_id: str, case: dict, *, web: bool, key: str | None) -> dict:
    if web:
        req = urllib.request.Request(
            f"{api_base}/api/web/{center_id}/samples/{case['id']}/care-cards",
            method="GET",
        )
    else:
        body = json.dumps(case["request"], ensure_ascii=False).encode("utf-8")
        req = urllib.request.Request(
            f"{api_base}/api/v1/results/care-cards",
            data=body,
            method="POST",
            headers={"Content-Type": "application/json", "X-Center-Key": key or ""},
        )
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.load(resp)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--api", default="http://localhost:8080")
    parser.add_argument("--cases", type=Path, default=DEFAULT_CASES)
    parser.add_argument("--label", default="care-cards-v1")
    parser.add_argument("--web", action="store_true",
                        help="키 없이 GET /api/web/{centerId}/samples/{id}/care-cards로 채점한다")
    args = parser.parse_args()

    data = json.loads(args.cases.read_text(encoding="utf-8"))
    cases = data["cases"]
    key = None if args.web else load_center_key(data["centerId"])
    git = run_record.git_state()
    if git["dirty"]:
        print("주의: 커밋하지 않은 변경이 있다. 기록에 dirty=true로 남는다")

    rows = []
    for case in cases:
        response = fetch_case_response(args.api, data["centerId"], case, web=args.web, key=key)
        row = assess_case(case, response)
        rows.append(row)
        ok = (not row["missedReferrals"] and not row["falseReferrals"]
              and row["deptMatched"] == row["deptTotal"] and row["deptOrderMatch"]
              and row["ongoingMatch"] and row["reviewMatch"]
              and row["trendMatched"] == row["trendTotal"]
              and row["mismatchesMatch"] and not row["criteriaLeaks"] and row["disclaimer"])
        mark = "OK" if ok else "FAIL"
        print(f"[{mark}] {case['id']}: 권고 {row['actualReferrals']}/{row['expectedReferrals']} | "
              f"진료과 {row['deptMatched']}/{row['deptTotal']} | 추이 {row['trendMatched']}/{row['trendTotal']}")

    summary = summarize_cases(rows)
    headline = {
        "missedReferrals": summary["referrals"]["missed"],
        "falseReferrals": summary["referrals"]["falseReferrals"],
        "departmentAccuracy": summary["department"]["accuracy"],
        "trendAccuracy": summary["trends"]["accuracy"],
        "criteriaLeaks": summary["guardrails"]["criteriaLeaks"],
    }
    source = "web-care-cards" if args.web else "api-care-cards"
    endpoint = f"/api/web/{data['centerId']}/samples/{{id}}/care-cards" if args.web else "/api/v1/results/care-cards"
    dataset = {"name": data["version"], "source": source, "centerId": data["centerId"], "cases": len(cases)}
    config = {"endpoint": endpoint, "web": args.web, "llmCalls": 0}
    run_id = run_record.new_run_id("care-cards", f"{data['version']}_{args.label}")
    out = run_record.save(run_id, "care-cards", "saas", label=args.label, dataset=dataset, config=config,
                          summary=summary, headline=headline, details=rows, git=git)
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    print(f"저장: {out.relative_to(EVAL_DIR)}")


if __name__ == "__main__":
    main()
