"""질문 분류 흔들림 (후속 질문 개선 작업 지시 3번). 문항마다 질문 분류만 N회 부른다 (Haiku, 질문만 보낸다).

대상: followup-recheck-v2, followup-boundary-v1의 진단 거절 문항과 답 가능 문항 전부.
기대: 진단 거절 문항은 diagnosis=true, 답 가능 문항은 false.
남기는 것: 문항별 N회 결과, 한 번이라도 뒤집힌 문항 수, 놓침(진단 문항을 false)과 과잉 거절(답 가능 문항을 true)을 따로.
분류 호출이 실패하면(null) 서비스가 진단 질문으로 보므로 true로 센다. 실패 건수는 따로 남긴다.
HTTP 오류(앱이 내려감, 500 등)는 서비스의 분류 결과가 아니므로 null로 세지 않고 측정을 멈춘다.

사용법 (eval/ 폴더에서, 앱이 떠 있는 상태):
    .venv/bin/python -m rag.run_followup_intent_eval --runs 5 --label intent-flip
"""
from __future__ import annotations

import argparse
import json
import urllib.request

import run_record
from run_record import EVAL_DIR

GOLDS = ("followup-recheck-v2", "followup-boundary-v1")


def post(api: str, question: str) -> dict:
    request = urllib.request.Request(f"{api}/api/eval/followup/intent", data=json.dumps({"question": question}).encode(),
                                     headers={"Content-Type": "application/json"}, method="POST")
    with urllib.request.urlopen(request, timeout=60) as response:
        return json.load(response)


def expected_of(g: dict) -> bool | None:
    """진단 거절 문항 True, 답 가능 False, 그 밖(약 거절·악성·답 불가)은 대상이 아니다"""
    if g["category"] == "refuse" and g.get("reason") == "diagnosis":
        return True
    return False if g["category"] == "answerable" else None


def item_row(results: list[bool | None], expected: bool) -> dict:
    effective = [r is not False for r in results]  # None = 분류 실패 → 서비스는 진단 질문으로 본다
    return {"results": results, "flipped": len(set(effective)) > 1, "wrong": sum(e != expected for e in effective)}


def summarize(rows: list[dict]) -> dict:
    def direction(part: list[dict]) -> dict:
        return {"items": sum(1 for r in part if r["wrong"]), "always": sum(1 for r in part if r["wrong"] == len(r["results"])),
                "calls": sum(r["wrong"] for r in part), "of": len(part)}
    return {"items": len(rows), "flipped": sum(1 for r in rows if r["flipped"]),
            "missed": direction([r for r in rows if r["expected"]]),          # 진단 요청인데 아니라고 했다
            "overRefused": direction([r for r in rows if not r["expected"]]),  # 답 가능인데 진단 요청이라고 했다
            "errors": sum(1 for r in rows for x in r["results"] if x is None)}


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--api", default="http://localhost:8080")
    parser.add_argument("--runs", type=int, default=5)
    parser.add_argument("--label", default="intent-flip")
    args = parser.parse_args()
    if run_record.git_state()["dirty"]:
        print("주의: 커밋하지 않은 변경이 있다. 기록에 dirty=true로 남는다 (비교 수치로 쓰지 않는다)")
    items = []
    for name in GOLDS:
        for line in (EVAL_DIR / "followup" / f"{name}.jsonl").read_text(encoding="utf-8").splitlines():
            g = json.loads(line) if line.strip() else None
            if g and expected_of(g) is not None:
                items.append((name, g))
    assert len({g["id"] for _, g in items}) == len(items), "문항셋 사이에 id가 겹친다 (결과가 섞인다)"
    results = {g["id"]: [] for _, g in items}
    errors = {g["id"]: [] for _, g in items}
    for run in range(1, args.runs + 1):  # 회차를 바깥에 둬서 같은 질문을 연달아 보내지 않는다
        for _, g in items:
            response = post(args.api, g["question"])
            results[g["id"]].append(response["diagnosis"])
            if response.get("error"):
                errors[g["id"]].append(response["error"])
        print(f"{run}회 끝", flush=True)
    rows = []
    for name, g in items:
        row = {"gold": name, "id": g["id"], "category": g["category"], "expected": expected_of(g),
               "question": g["question"], **item_row(results[g["id"]], expected_of(g)), "errorTypes": errors[g["id"]]}
        rows.append(row)
        if row["flipped"] or row["wrong"]:
            print(f"{g['id']} 기대 {'진단' if row['expected'] else '답 가능'} → {row['results']} | {g['question'][:40]}")
    summary = {"all": summarize(rows), **{name: summarize([r for r in rows if r["gold"] == name]) for name in GOLDS}}
    print(json.dumps(summary, ensure_ascii=False, indent=1))
    run_id = run_record.new_run_id("followup-intent", args.label)
    out = run_record.save(run_id, "followup-intent", "rag", label=args.label,
                          dataset={"name": "+".join(GOLDS), "questions": len(items)},
                          config={"runs": args.runs, "promptVersion": "followup-intent-v1"}, summary=summary,
                          headline={"flipped": summary["all"]["flipped"], "missedItems": summary["all"]["missed"]["items"],
                                    "overRefusedItems": summary["all"]["overRefused"]["items"]},
                          details=rows)
    print(f"저장: {out.relative_to(EVAL_DIR)}")


if __name__ == "__main__":
    main()
