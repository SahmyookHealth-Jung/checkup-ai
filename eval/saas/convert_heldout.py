"""heldout 30개의 생성기 정답(expected.json)을 가상 센터 A 결과 API 형식으로 변환한다 (ADR 0016 결정 13, 지시서 002 5절).

사용법 (eval/ 폴더에서):
    .venv/bin/python -m saas.convert_heldout
    .venv/bin/python -m saas.convert_heldout --verify-check   # 앱 기동 상태에서 60개 전부 /api/v1/results/check 확인
"""
from __future__ import annotations

import argparse
import json
import os
import re
import urllib.request
from pathlib import Path

from rag.explanation_metrics import judge
from run_record import EVAL_DIR, ROOT

DATA = ROOT / "data" / "synthetic" / "extraction"
CRITERIA = ROOT / "backend" / "report" / "src" / "main" / "resources" / "criteria" / "general-screening-2026-6.json"
DEFAULT_OUT = EVAL_DIR / "saas" / "heldout30-api-v1"
DATASETS = ("heldout-v1", "heldout-v2", "heldout-v3")

# V6__virtual_center_a.sql의 승인된 표준 항목 코드표 (표준 23개)
STANDARD_TO_CENTER_CODE: dict[str, str] = {
    "HEIGHT": "BM101",
    "WEIGHT": "BM102",
    "WAIST_CIRCUMFERENCE": "BM103",
    "BMI": "BM104",
    "SYSTOLIC_BP": "BP111",
    "DIASTOLIC_BP": "BP112",
    "VISION_LEFT": "EY121",
    "VISION_RIGHT": "EY122",
    "HEARING_LEFT": "EA131",
    "HEARING_RIGHT": "EA132",
    "URINE_PROTEIN": "UR402",
    "HEMOGLOBIN": "HE305",
    "FASTING_GLUCOSE": "CH214",
    "TOTAL_CHOLESTEROL": "CH231",
    "HDL_CHOLESTEROL": "CH232",
    "TRIGLYCERIDES": "CH233",
    "LDL_CHOLESTEROL": "CH234",
    "SERUM_CREATININE": "CH251",
    "EGFR": "CH252",
    "AST": "CH261",
    "ALT": "CH262",
    "GAMMA_GTP": "CH263",
    "CHEST_XRAY": "RA501",
}

# V6__virtual_center_a.sql의 OTHER 7개 항목 (괄호 부분을 뗀 rawName → 센터 코드)
OTHER_NAME_TO_CENTER_CODE: dict[str, str] = {
    "알부민": "CH241",
    "총빌리루빈": "CH242",
    "요산": "CH271",
    "고감도 C반응단백": "CH281",
    "당화혈색소": "CH215",
    "암태아성항원": "TM701",
    "갑상선자극호르몬": "EN801",
}

SEX_MAP = {"FEMALE": "F", "MALE": "M"}
CENTER_JUDGMENTS = {"NORMAL_A", "NORMAL_B", "SUSPECT"}
PARENS = re.compile(r"\s*\([^)]*\)\s*")


def make_examinee_ref(dataset: str, doc_id: str) -> str:
    """heldout-v1 + lab-001 → H30-v1-001"""
    ds_match = re.search(r"(v\d+)$", dataset)
    num_match = re.search(r"(\d+)$", doc_id)
    if not ds_match or not num_match:
        raise ValueError(f"examineeRef를 만들 수 없는 이름: dataset={dataset}, id={doc_id}")
    return f"H30-{ds_match.group(1)}-{num_match.group(1)}"


def map_center_code(code: str, raw_name: str | None) -> str:
    if code != "OTHER":
        if code not in STANDARD_TO_CENTER_CODE:
            raise ValueError(f"센터 A 코드표에 없는 표준 항목: {code}")
        return STANDARD_TO_CENTER_CODE[code]
    if not raw_name:
        raise ValueError("OTHER 항목의 rawName이 비어 있다")
    base_name = PARENS.sub("", raw_name).strip()
    if base_name not in OTHER_NAME_TO_CENTER_CODE:
        raise ValueError(f"센터 A OTHER 표에 없는 항목명: rawName={raw_name!r} (정리: {base_name!r})")
    return OTHER_NAME_TO_CENTER_CODE[base_name]


def convert_expected(expected: dict, dataset: str, doc_id: str, criteria: dict, *, include_judgment: bool) -> dict:
    payload: dict = {"examineeRef": make_examinee_ref(dataset, doc_id)}
    sex = SEX_MAP.get(expected.get("sex") or "")
    if sex is not None:
        payload["sex"] = sex
    if expected.get("age") is not None:
        payload["age"] = expected["age"]

    items: list[dict] = []
    for item in expected["items"]:
        entry: dict = {
            "code": map_center_code(item["code"], item.get("rawName")),
            "value": str(item["value"]),
        }
        if item.get("unit") is not None:
            entry["unit"] = item["unit"]
        if include_judgment and item["code"] != "OTHER":
            judged = judge(criteria, item["code"], str(item["value"]), expected.get("sex"))
            if judged in CENTER_JUDGMENTS:
                entry["judgment"] = judged
        items.append(entry)

    payload["exams"] = [{"date": expected["examDate"], "items": items}]
    return payload


def center_key_env_name(center_id: str) -> str:
    return f"CENTER_{center_id.upper().replace('-', '_')}_KEY"


def load_center_key(center_id: str = "demo-a") -> str:
    env_var = center_key_env_name(center_id)
    key = os.environ.get(env_var, "").strip()
    if key:
        return key
    env_path = ROOT / ".env"
    if env_path.exists():
        prefix = f"{env_var}="
        for line in env_path.read_text(encoding="utf-8").splitlines():
            stripped = line.strip()
            if stripped.startswith(prefix):
                val = stripped.split("=", 1)[1].strip().strip('"')
                if val:
                    return val
    raise RuntimeError(f"{env_var}가 환경변수 또는 .env에 없습니다")


def verify_with_check_api(out_dir: Path, api_base: str) -> tuple[int, int, int]:
    key = load_center_key()
    files = sorted(out_dir.glob("*/*.json"))
    total_unmapped = 0
    total_out_of_range = 0
    for path in files:
        body = path.read_bytes()
        req = urllib.request.Request(
            f"{api_base}/api/v1/results/check",
            data=body,
            method="POST",
            headers={"Content-Type": "application/json", "X-Center-Key": key},
        )
        with urllib.request.urlopen(req, timeout=30) as resp:
            result = json.load(resp)
        for exam in result["exams"]:
            for it in exam["items"]:
                if it["status"] == "UNMAPPED":
                    total_unmapped += 1
                    print(f"UNMAPPED: {path.relative_to(out_dir)} code={it['code']}")
                elif it["status"] == "OUT_OF_RANGE":
                    total_out_of_range += 1
                    print(f"OUT_OF_RANGE: {path.relative_to(out_dir)} code={it['code']} itemCode={it['itemCode']}")
    return len(files), total_unmapped, total_out_of_range


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT)
    parser.add_argument("--verify-check", action="store_true", help="변환된 모든 파일을 /api/v1/results/check로 확인")
    parser.add_argument("--api", default="http://localhost:8080")
    args = parser.parse_args()

    criteria = json.loads(CRITERIA.read_text(encoding="utf-8"))
    nojudg_dir = args.out / "nojudg"
    judged_dir = args.out / "judged"
    nojudg_dir.mkdir(parents=True, exist_ok=True)
    judged_dir.mkdir(parents=True, exist_ok=True)

    count = 0
    for dataset in DATASETS:
        for expected_path in sorted((DATA / dataset).glob("*.expected.json")):
            doc_id = expected_path.name.removesuffix(".expected.json")
            expected = json.loads(expected_path.read_text(encoding="utf-8"))
            filename = f"{dataset}__{doc_id}.json"

            nojudg = convert_expected(expected, dataset, doc_id, criteria, include_judgment=False)
            judged = convert_expected(expected, dataset, doc_id, criteria, include_judgment=True)

            (nojudg_dir / filename).write_text(json.dumps(nojudg, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            (judged_dir / filename).write_text(json.dumps(judged, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            count += 1

    print(f"변환 완료: {count}개 × 2판 = {count * 2}개 파일 ({args.out.relative_to(ROOT)})")

    if args.verify_check:
        checked, unmapped, out_of_range = verify_with_check_api(args.out, args.api)
        print(f"확인 API 검증: {checked}개 파일, UNMAPPED={unmapped}, OUT_OF_RANGE={out_of_range}")
        if unmapped != 0 or out_of_range != 0:
            raise SystemExit(1)


if __name__ == "__main__":
    main()
