"""스캔 결과지 비전 추출 실행기 (ADR 0018 조건 ②·③, 지시서 015).

칠한 PNG(masked-p<n>.png) 전 페이지를 한 메시지로 Claude Haiku 5.5에 보내 구조화 JSON을 받고,
`./gradlew :report:replay`가 바로 읽을 수 있는 재생 입력(source = ocr.txt)을 만든다.

규칙:
- 시스템 프롬프트와 표준 코드 표, JSON 스키마는 backend/report의 기존 파일에서 직접 읽는다(복사하지 않는다).
- 파일 이름이 `masked-`로 시작하는 PNG만 보낸다. 칠하지 않은 이미지나 ocr.txt는 절대 외부로 보내지 않는다.
- thinking은 끄고(disabled), temperature는 보내지 않는다(application.yml의 Haiku 5.5 설정과 동일).
- 응답은 eval/.cache/vision_api/에 캐시한다.

사용법 (eval/ 폴더에서):
    .venv/bin/python -m extraction.run_vision \\
        --scan-dir .cache/scan/light \\
        --data ../data/synthetic/extraction/heldout-scan-light \\
        --out .cache/vision/light-r1 \\
        --repeat 1
"""
from __future__ import annotations

import argparse
import base64
import hashlib
import json
import os
import re
import time
from datetime import datetime
from pathlib import Path

from run_record import EVAL_DIR, ROOT

MODEL = "claude-haiku-5-5"
PROMPT_VERSION = "extraction-v1"
MAX_TOKENS = 2500  # ExtractionProperties.firstPassMaxTokens 기본값과 동일
# 100만 토큰당 달러 (backend/app/src/main/resources/application.yml 기준)
PRICE = {"input": 0.10, "output": 0.50, "cache_write": 0.125, "cache_read": 0.01}
CACHE_DIR = EVAL_DIR / ".cache" / "vision_api"

REPORT_MAIN = ROOT / "backend" / "report" / "src" / "main"
PROMPT_FILE = REPORT_MAIN / "resources" / "prompts" / "report-extraction-v1.st"
ITEM_CODE_FILE = REPORT_MAIN / "java" / "com" / "checkupai" / "report" / "extraction" / "ItemCode.java"
CHECKUP_REPORT_FILE = REPORT_MAIN / "java" / "com" / "checkupai" / "report" / "extraction" / "CheckupReport.java"
REPORT_ITEM_FILE = REPORT_MAIN / "java" / "com" / "checkupai" / "report" / "extraction" / "ReportItem.java"
MASKED_PAGE_RE = re.compile(r"^masked-p(\d+)\.png$")


def load_item_codes(path: Path = ITEM_CODE_FILE) -> list[tuple[str, str]]:
    """ItemCode.java에서 (코드, 한국어명) 목록을 정의 순서대로 읽는다."""
    src = path.read_text(encoding="utf-8")
    pattern = re.compile(r'^\s*([A-Z][A-Z0-9_]*)\("([^"]+)",\s*ValueKind\.', re.MULTILINE)
    codes = pattern.findall(src)
    if not codes:
        raise ValueError(f"ItemCode enum을 읽지 못함: {path}")
    return codes


def load_system_prompt(prompt_path: Path = PROMPT_FILE, item_code_path: Path = ITEM_CODE_FILE) -> str:
    """report-extraction-v1.st에 ItemCode.promptTable()과 같은 표를 채워 시스템 프롬프트를 만든다."""
    template = prompt_path.read_text(encoding="utf-8")
    code_table = "\n".join(f"- {code}: {name}" for code, name in load_item_codes(item_code_path))
    return template.replace("{codeTable}", code_table)


def _extract_enum(src: str, enum_name: str) -> list[str]:
    match = re.search(rf"enum\s+{re.escape(enum_name)}\s*\{{([^}}]+)\}}", src)
    if not match:
        raise ValueError(f"enum {enum_name}을 찾지 못함")
    return [tok.strip() for tok in match.group(1).split(",") if tok.strip()]


def _extract_descriptions(src: str) -> dict[str, str]:
    """Java record에서 @JsonPropertyDescription과 바로 아래 필드 이름을 읽는다."""
    pattern = re.compile(
        r'@JsonPropertyDescription\("((?:[^"\\]|\\.)*)"\)\s*(?:@[A-Za-z0-9_]+(?:\([^)]*\))?\s*)*'
        r'[A-Za-z0-9_<>.]+\s+([A-Za-z0-9_]+)\s*[,)]',
        re.DOTALL,
    )
    out: dict[str, str] = {}
    for raw_desc, field_name in pattern.findall(src):
        out[field_name] = raw_desc.replace('\\"', '"')
    return out


def load_output_schema(
    checkup_report_path: Path = CHECKUP_REPORT_FILE,
    report_item_path: Path = REPORT_ITEM_FILE,
    item_code_path: Path = ITEM_CODE_FILE,
) -> dict:
    """CheckupReport.java, ReportItem.java, ItemCode.java에서 구조화 출력 JSON 스키마를 만든다."""
    report_src = checkup_report_path.read_text(encoding="utf-8")
    item_src = report_item_path.read_text(encoding="utf-8")
    report_desc = _extract_descriptions(report_src)
    item_desc = _extract_descriptions(item_src)
    exam_types = _extract_enum(report_src, "ExamType")
    sexes = _extract_enum(report_src, "Sex")
    item_codes = [code for code, _ in load_item_codes(item_code_path)]

    def nullable_str(desc: str | None) -> dict:
        prop: dict = {"type": ["string", "null"]}
        if desc:
            prop["description"] = desc
        return prop

    def nullable_enum(values: list[str], desc: str | None) -> dict:
        prop: dict = {"anyOf": [{"type": "string", "enum": values}, {"type": "null"}]}
        if desc:
            prop["description"] = desc
        return prop

    item_schema = {
        "type": "object",
        "properties": {
            "code": {"type": "string", "enum": item_codes, "description": item_desc.get("code", "")},
            "rawName": {"type": "string", "description": item_desc.get("rawName", "")},
            "value": {"type": "string", "description": item_desc.get("value", "")},
            "unit": nullable_str(item_desc.get("unit")),
            "referenceRaw": nullable_str(item_desc.get("referenceRaw")),
            "centerJudgment": nullable_str(item_desc.get("centerJudgment")),
        },
        "required": ["code", "rawName", "value", "unit", "referenceRaw", "centerJudgment"],
        "additionalProperties": False,
    }
    return {
        "type": "object",
        "properties": {
            "examDate": nullable_str(report_desc.get("examDate")),
            "examType": nullable_enum(exam_types, report_desc.get("examType")),
            "sex": nullable_enum(sexes, report_desc.get("sex")),
            "age": {"type": ["integer", "null"], "description": report_desc.get("age", "")},
            "items": {"type": "array", "items": item_schema, "description": report_desc.get("items", "")},
        },
        "required": ["examDate", "examType", "sex", "age", "items"],
        "additionalProperties": False,
    }


class MaskingRejectedError(RuntimeError):
    """식별정보 마스킹이 0건이어서 닫힌 쪽(fail-closed)으로 외부 전송을 거절했을 때 발생."""


def assert_masked_image(path: Path) -> None:
    """칠하지 않은 이미지의 외부 전송을 코드 차원에서 차단한다."""
    if not path.name.startswith("masked-") or path.suffix.lower() != ".png":
        raise ValueError(f"칠하지 않은 이미지는 외부로 보낼 수 없다: {path}")


def assert_masking_applied(report_scan_dir: Path) -> dict:
    """meta.json을 확인해 칠한 식별정보가 0개이면 닫힌 쪽으로 외부 전송을 거절한다 (지시서 017)."""
    meta_path = report_scan_dir / "meta.json"
    if not meta_path.exists():
        raise MaskingRejectedError(f"meta.json 없음(닫힌 쪽 거절): {report_scan_dir}")
    meta = json.loads(meta_path.read_text(encoding="utf-8"))
    boxes = int(meta.get("totalMaskedBoxes") or 0)
    redactions = sum(int(v) for v in (meta.get("redactionCounts") or {}).values())
    if boxes <= 0 or redactions <= 0:
        raise MaskingRejectedError(
            f"칠한 식별정보 0건으로 외부 전송 거절(boxes={boxes}, redactions={redactions}): {report_scan_dir.name}"
        )
    return meta


def find_masked_pages(report_scan_dir: Path) -> list[Path]:
    """<scan_dir>/<id>/ 아래의 masked-p<n>.png를 페이지 번호 순으로 찾는다."""
    pages: list[tuple[int, Path]] = []
    for child in report_scan_dir.iterdir():
        match = MASKED_PAGE_RE.match(child.name)
        if match:
            assert_masked_image(child)
            pages.append((int(match.group(1)), child))
    pages.sort(key=lambda pair: pair[0])
    if not pages:
        raise FileNotFoundError(f"masked-p<n>.png 없음: {report_scan_dir}")
    return [p for _, p in pages]


def cost_usd(usage: dict) -> float:
    return round(
        (
            usage.get("input_tokens", 0) * PRICE["input"]
            + usage.get("output_tokens", 0) * PRICE["output"]
            + usage.get("cache_creation_input_tokens", 0) * PRICE["cache_write"]
            + usage.get("cache_read_input_tokens", 0) * PRICE["cache_read"]
        )
        / 1_000_000,
        6,
    )


def _load_api_key() -> str:
    if key := os.environ.get("ANTHROPIC_API_KEY"):
        return key
    env_file = ROOT / ".env"
    if env_file.exists():
        for line in env_file.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                k, v = line.split("=", 1)
                if k.strip() == "ANTHROPIC_API_KEY":
                    return v.strip().strip('"').strip("'")
    raise RuntimeError("ANTHROPIC_API_KEY를 환경변수 또는 .env에서 찾지 못함")


def _cache_key(system_prompt: str, schema: dict, repeat: int, page_bytes: list[bytes]) -> str:
    h = hashlib.sha256()
    meta = json.dumps(
        {
            "model": MODEL,
            "promptVersion": PROMPT_VERSION,
            "maxTokens": MAX_TOKENS,
            "thinking": "disabled",
            "repeat": repeat,
            "systemSha256": hashlib.sha256(system_prompt.encode("utf-8")).hexdigest(),
            "schemaSha256": hashlib.sha256(json.dumps(schema, sort_keys=True).encode("utf-8")).hexdigest(),
            "pageSha256s": [hashlib.sha256(b).hexdigest() for b in page_bytes],
        },
        sort_keys=True,
    )
    h.update(meta.encode("utf-8"))
    return h.hexdigest()[:32]


def call_vision(client, system_prompt: str, schema: dict, masked_pages: list[Path], repeat: int) -> dict:
    """칠한 PNG 전 페이지를 한 메시지로 Haiku 5.5에 보낸다."""
    page_bytes: list[bytes] = []
    for path in masked_pages:
        assert_masked_image(path)
        page_bytes.append(path.read_bytes())

    key = _cache_key(system_prompt, schema, repeat, page_bytes)
    cache_file = CACHE_DIR / f"{key}.json"
    if cache_file.exists():
        return {**json.loads(cache_file.read_text(encoding="utf-8")), "cached": True}

    content: list[dict] = []
    for raw in page_bytes:
        content.append(
            {
                "type": "image",
                "source": {
                    "type": "base64",
                    "media_type": "image/png",
                    "data": base64.b64encode(raw).decode("ascii"),
                },
            }
        )
    content.append({"type": "text", "text": "다음 검진 결과지 이미지에서 검사 결과를 추출하라."})

    started = time.monotonic()
    response = client.messages.create(
        model=MODEL,
        max_tokens=MAX_TOKENS,
        thinking={"type": "disabled"},
        output_config={"format": {"type": "json_schema", "schema": schema}},
        system=system_prompt,
        messages=[{"role": "user", "content": content}],
    )
    latency_ms = int((time.monotonic() - started) * 1000)
    usage = {
        k: getattr(response.usage, k, 0) or 0
        for k in ("input_tokens", "output_tokens", "cache_creation_input_tokens", "cache_read_input_tokens")
    }
    record: dict = {
        "model": getattr(response, "model", MODEL),
        "usage": usage,
        "costUsd": cost_usd(usage),
        "latencyMs": latency_ms,
        "stopReason": response.stop_reason,
    }
    if response.stop_reason != "end_turn":
        return {**record, "error": f"stop_reason={response.stop_reason}", "cached": False}

    text = next(block.text for block in response.content if block.type == "text")
    record["parsed"] = json.loads(text)
    CACHE_DIR.mkdir(parents=True, exist_ok=True)
    cache_file.write_text(json.dumps(record, ensure_ascii=False), encoding="utf-8")
    return {**record, "cached": False}


def process_report(client, system_prompt: str, schema: dict, report_id: str, report_scan: Path,
                   repeat: int, replay_in: Path) -> dict:
    """단일 보고서에 닫힌 쪽 마스킹 검사를 적용한 뒤 비전 호출을 수행한다."""
    try:
        assert_masking_applied(report_scan)
    except MaskingRejectedError as e:
        return {
            "id": report_id,
            "pages": 0,
            "cached": False,
            "rejected": True,
            "usage": {},
            "costUsd": 0.0,
            "latencyMs": 0,
            "stopReason": None,
            "error": str(e),
            "parsed": None,
        }

    masked_pages = find_masked_pages(report_scan)
    ocr_txt = (report_scan / "ocr.txt").resolve()
    if not ocr_txt.exists():
        raise FileNotFoundError(f"ocr.txt 없음: {ocr_txt}")

    try:
        res = call_vision(client, system_prompt, schema, masked_pages, repeat)
    except Exception as e:
        res = {"error": f"{type(e).__name__}: {e}", "usage": {}, "costUsd": 0.0, "latencyMs": 0, "cached": False}

    usage = res.get("usage") or {}
    cost = float(res.get("costUsd") or 0.0)
    parsed = res.get("parsed")
    if parsed and not res.get("error"):
        header = {k: parsed.get(k) for k in ("examDate", "examType", "sex", "age")}
        (replay_in / f"{report_id}.json").write_text(
            json.dumps(
                {
                    "id": report_id,
                    "source": str(ocr_txt),
                    "header": header,
                    "firstPassItems": parsed.get("items") or [],
                    "retryItems": None,
                    "retryInput": None,
                },
                ensure_ascii=False,
            ),
            encoding="utf-8",
        )
    return {
        "id": report_id,
        "pages": len(masked_pages),
        "cached": res.get("cached", False),
        "rejected": False,
        "usage": usage,
        "costUsd": cost,
        "latencyMs": res.get("latencyMs"),
        "stopReason": res.get("stopReason"),
        "error": res.get("error"),
        "parsed": parsed,
    }


def _all_ids(data: Path) -> list[str]:
    rows = [json.loads(line) for line in (data / "manifest.jsonl").read_text(encoding="utf-8").splitlines() if line.strip()]
    return [row["id"] for row in rows]


def main() -> None:
    parser = argparse.ArgumentParser(description="칠한 스캔 이미지 비전 추출 (Haiku 5.5)")
    parser.add_argument("--scan-dir", type=Path, required=True, help="scanMask 출력 폴더 (예: .cache/scan/light)")
    parser.add_argument("--data", type=Path, required=True, help="스캔셋 폴더 (manifest.jsonl 포함)")
    parser.add_argument("--out", type=Path, required=True, help="출력 폴더 (.cache 아래)")
    parser.add_argument("--repeat", type=int, default=1, help="반복 회차 번호 (캐시 키에 포함)")
    parser.add_argument("--ids", help="쉼표로 구분한 일부 보고서 id")
    parser.add_argument("--max-cost-usd", type=float, default=2.0, help="이 실행 누적 비용 상한(달러)")
    args = parser.parse_args()

    import anthropic

    client = anthropic.Anthropic(api_key=_load_api_key())
    system_prompt = load_system_prompt()
    schema = load_output_schema()

    ids = [i.strip() for i in args.ids.split(",") if i.strip()] if args.ids else _all_ids(args.data)
    replay_in = args.out / "replay_in"
    replay_in.mkdir(parents=True, exist_ok=True)

    documents: list[dict] = []
    spent_usd = 0.0
    total_input_tokens = 0
    total_output_tokens = 0
    print(f"비전 추출 시작: model={MODEL} repeat={args.repeat} reports={len(ids)} scan={args.scan_dir}", flush=True)

    for idx, report_id in enumerate(ids, start=1):
        report_scan = args.scan_dir / report_id
        print(f"[{idx}/{len(ids)}] {datetime.now():%H:%M:%S} {report_id}...", flush=True)
        doc = process_report(client, system_prompt, schema, report_id, report_scan, args.repeat, replay_in)
        documents.append(doc)
        usage = doc.get("usage") or {}
        cost = float(doc.get("costUsd") or 0.0)
        spent_usd += cost
        total_input_tokens += usage.get("input_tokens", 0)
        total_output_tokens += usage.get("output_tokens", 0)

        if doc.get("rejected"):
            print(f"      → 거절(닫힌 쪽): {doc['error']}", flush=True)
        else:
            parsed = doc.get("parsed")
            print(
                f"      → {'캐시' if doc.get('cached') else str(round((doc.get('latencyMs') or 0) / 1000, 1)) + '초'}"
                f" | in={usage.get('input_tokens', 0)} out={usage.get('output_tokens', 0)} | ${cost:.5f}"
                f" | 항목 {len((parsed or {}).get('items') or [])}개"
                + (f" | 오류: {doc['error'][:80]}" if doc.get("error") else ""),
                flush=True,
            )
        if spent_usd > args.max_cost_usd:
            print(f"비용 상한 초과(${spent_usd:.4f} > ${args.max_cost_usd:.2f}), 중단한다.", flush=True)
            break

    run_summary = {
        "model": MODEL,
        "promptVersion": PROMPT_VERSION,
        "thinking": "disabled",
        "maxTokens": MAX_TOKENS,
        "repeat": args.repeat,
        "documents": len(documents),
        "rejected": sum(1 for d in documents if d.get("rejected")),
        "failed": sum(1 for d in documents if d.get("error") and not d.get("rejected")),
        "totalInputTokens": total_input_tokens,
        "totalOutputTokens": total_output_tokens,
        "totalCostUsd": round(spent_usd, 6),
        "avgCostUsd": round(spent_usd / len(documents), 6) if documents else 0.0,
    }
    args.out.mkdir(parents=True, exist_ok=True)
    out_file = args.out / "vision_run.json"
    out_file.write_text(
        json.dumps({"summary": run_summary, "documents": documents}, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    print(f"저장: {out_file} | 총 비용 ${spent_usd:.5f} (보고서당 ${run_summary['avgCostUsd']:.5f})", flush=True)


if __name__ == "__main__":
    main()
