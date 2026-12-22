"""스캔 결과지 세 조건 채점 및 기록 저장 (ADR 0018, 지시서 015).

세 조건:
- ① ocr-text     : OCR 글자 → 기존 앱 추출 파이프라인 (run_eval.py 결과 JSON + scanMask meta.json)
- ② vision-ocr   : 칠한 이미지 → Haiku 5.5 비전 → OCR 대조 검증 (vision_run.json + replay_out + scanMask)
- ③ vision-only  : ②와 같은 비전 1차 출력, 대조 없음 (모델 재호출 없음)

보조 명령:
- prepare-ocr-dataset : scanMask 출력의 ocr.txt와 스캔셋의 expected.json/manifest.jsonl을
                        eval/.cache/ 안의 데이터 폴더로 묶어 run_eval.py(--format txt) 입력을 만든다.

사용법 (eval/ 폴더에서):
    .venv/bin/python -m extraction.score_scan prepare-ocr-dataset \\
        --scan-dir .cache/scan/light --data ../data/synthetic/extraction/heldout-scan-light \\
        --out .cache/ocr_datasets/heldout-scan-light

    .venv/bin/python -m extraction.score_scan score-ocr \\
        --eval-result results/extraction/<run_eval결과>.json \\
        --scan-dir .cache/scan/light --data ../data/synthetic/extraction/heldout-scan-light \\
        --level light --label light-cond1-ocr

    .venv/bin/python -m extraction.score_scan score-vision \\
        --vision-run .cache/vision/light-r1/vision_run.json \\
        --replayed .cache/vision/light-r1/replay_out \\
        --scan-dir .cache/scan/light --data ../data/synthetic/extraction/heldout-scan-light \\
        --level light --label light-cond23-r1
"""
from __future__ import annotations

import argparse
import json
import re
import shutil
from collections import Counter
from pathlib import Path

import run_record
from .metrics import METRIC_VERSION, Score, score_document, score_failed_document, score_fields

# Haiku 5.5 가격 (100만 토큰당 달러, application.yml과 동일)
HAIKU_PRICE_IN = 0.10
HAIKU_PRICE_OUT = 0.50
_SEQ_RE = re.compile(r"-(\d+)$")
_NUMERIC_RE = re.compile(r"^[-+]?\d+(?:\.\d+)?$")
_NUM_CHUNK_RE = re.compile(r"\d+(?:[.,]\d+)*")


def squash(text: str) -> str:
    return "".join((text or "").split())


def filter_split(rows: list[dict], split: str) -> list[dict]:
    """지시서 017: 양식별 -001~005를 dev, -006~010을 test로 나눈다."""
    if split == "all":
        return list(rows)
    out = []
    for row in rows:
        match = _SEQ_RE.search(row["id"])
        if not match:
            continue
        seq = int(match.group(1))
        if (split == "dev" and 1 <= seq <= 5) or (split == "test" and 6 <= seq <= 10):
            out.append(row)
    return out


def is_rejected_by_mask_guard(meta: dict) -> bool:
    """닫힌 쪽 안전장치: 칠한 식별정보가 0개이면 외부 전송을 거절한다."""
    boxes = int(meta.get("totalMaskedBoxes") or 0)
    redactions = sum(int(v) for v in (meta.get("redactionCounts") or {}).values())
    return boxes <= 0 or redactions <= 0


def ocr_contains_value(text: str, value: str | None) -> bool:
    """SourceText.containsValue와 같은 규칙으로 OCR 텍스트에 항목 값이 있는지 확인한다."""
    if not value or not value.strip():
        return False
    trimmed = value.strip()
    if _NUMERIC_RE.match(trimmed):
        return bool(re.search(rf"(?<![\d.]){re.escape(trimmed)}(?!\d|\.\d)", text))
    squashed = squash(text)
    if not all(tok in squashed for tok in trimmed.split()):
        return False
    for chunk in _NUM_CHUNK_RE.findall(trimmed):
        if not re.search(rf"(?<![\d.,]){re.escape(chunk)}(?![\d]|[.,]\d)", text):
            return False
    return True


def compute_value_loss(expected_items: list[dict], pre_ocr_text: str, post_ocr_text: str) -> dict:
    """과잉 칠하기(값 손실): 칠하기 전 OCR에서 읽히던 정답 항목 값이 칠한 뒤 OCR에서 사라진 개수."""
    readable_before = 0
    lost_after = 0
    lost_codes: list[str] = []
    for item in expected_items:
        val = item.get("value")
        if ocr_contains_value(pre_ocr_text, val):
            readable_before += 1
            if not ocr_contains_value(post_ocr_text, val):
                lost_after += 1
                lost_codes.append(str(item.get("code")))
    return {"readableBefore": readable_before, "lostAfter": lost_after, "lostCodes": lost_codes}


def score_pii_directory(manifest_rows: list[dict], scan_dir: Path) -> dict:
    """스캔셋의 manifest.jsonl pii와 scanMask 출력(ocr.txt, masked-ocr.txt, masked-ocr-o2.txt, meta.json)으로
    칠하기 전 OCR 탐지율과 칠한 이미지의 식별정보 잔존율(같은 OCR / O2 OCR)을 계산한다.

    주의: 기록에는 식별정보 원문 값을 절대 넣지 않는다(종류와 건수, 보고서 id만 남긴다).
    """
    total_pii = 0
    pre_ocr_found = 0
    masked_residual = 0
    masked_residual_o2 = 0
    has_o2_check = False
    rejected_reports: list[str] = []
    pre_by_type: Counter[str] = Counter()
    total_by_type: Counter[str] = Counter()
    residual_by_type: Counter[str] = Counter()
    residual_o2_by_type: Counter[str] = Counter()
    redactor_unmatched_reports: list[dict] = []
    residual_reports: list[dict] = []
    residual_o2_reports: list[dict] = []
    per_doc: list[dict] = []

    for row in manifest_rows:
        report_id = row["id"]
        doc_dir = scan_dir / report_id
        ocr_sq = squash((doc_dir / "ocr.txt").read_text(encoding="utf-8"))
        masked_sq = squash((doc_dir / "masked-ocr.txt").read_text(encoding="utf-8"))
        o2_file = doc_dir / "masked-ocr-o2.txt"
        masked_o2_sq = squash(o2_file.read_text(encoding="utf-8")) if o2_file.exists() else None
        if masked_o2_sq is not None:
            has_o2_check = True
        meta = json.loads((doc_dir / "meta.json").read_text(encoding="utf-8"))
        redaction_counts = meta.get("redactionCounts") or {}
        rejected = is_rejected_by_mask_guard(meta)
        if rejected:
            rejected_reports.append(report_id)

        pii = row.get("pii") or {}
        doc_total = 0
        doc_pre = 0
        doc_res = 0
        doc_res_o2 = 0
        doc_res_types: list[str] = []
        doc_res_o2_types: list[str] = []
        doc_unmatched_types: list[str] = []

        for pii_type, values in pii.items():
            for val in values:
                val_sq = squash(val)
                total_pii += 1
                doc_total += 1
                total_by_type[pii_type] += 1
                in_pre = bool(val_sq) and val_sq in ocr_sq
                in_masked = bool(val_sq) and val_sq in masked_sq
                in_masked_o2 = bool(val_sq) and masked_o2_sq is not None and val_sq in masked_o2_sq
                if in_pre:
                    pre_ocr_found += 1
                    doc_pre += 1
                    pre_by_type[pii_type] += 1
                if in_masked:
                    masked_residual += 1
                    doc_res += 1
                    residual_by_type[pii_type] += 1
                    doc_res_types.append(pii_type)
                if in_masked_o2:
                    masked_residual_o2 += 1
                    doc_res_o2 += 1
                    residual_o2_by_type[pii_type] += 1
                    doc_res_o2_types.append(pii_type)
            if values and (redaction_counts.get(pii_type, 0) < len(values)):
                doc_unmatched_types.append(pii_type)

        if doc_res_types:
            residual_reports.append({"id": report_id, "types": sorted(set(doc_res_types)), "count": doc_res})
        if doc_res_o2_types:
            residual_o2_reports.append({"id": report_id, "types": sorted(set(doc_res_o2_types)), "count": doc_res_o2})
        if doc_unmatched_types:
            redactor_unmatched_reports.append(
                {
                    "id": report_id,
                    "missingTypes": sorted(set(doc_unmatched_types)),
                    "ocrReadablePii": doc_pre,
                    "totalPii": doc_total,
                    "maskedBoxes": meta.get("totalMaskedBoxes", 0),
                }
            )
        per_doc.append(
            {
                "id": report_id,
                "totalPii": doc_total,
                "preMaskOcrFound": doc_pre,
                "maskedResidual": doc_res,
                "maskedResidualO2": doc_res_o2 if masked_o2_sq is not None else None,
                "rejected": rejected,
                "maskedBoxes": meta.get("totalMaskedBoxes", 0),
                "ocrMs": meta.get("totalOcrMs", 0),
                "maskedOcrMs": meta.get("totalMaskedOcrMs", 0),
                "redactionCounts": redaction_counts,
                "suspectUnmasked": bool(doc_res_types or doc_res_o2_types or doc_unmatched_types),
            }
        )

    return {
        "totalPii": total_pii,
        "preMaskOcrFound": pre_ocr_found,
        "preMaskOcrFoundRate": round(pre_ocr_found / total_pii, 4) if total_pii else 0.0,
        "maskedResidual": masked_residual,
        "maskedResidualRate": round(masked_residual / total_pii, 4) if total_pii else 0.0,
        "maskedResidualO2": masked_residual_o2 if has_o2_check else None,
        "maskedResidualO2Rate": round(masked_residual_o2 / total_pii, 4) if (has_o2_check and total_pii) else None,
        "rejectedReports": rejected_reports,
        "rejectedCount": len(rejected_reports),
        "note": "masked-ocr.txt 기반 포함 비교는 OCR이 못 읽은 것과 가린 것을 구분하지 못하는 근사치다",
        "byType": {
            t: {
                "total": total_by_type[t],
                "preMaskOcrFound": pre_by_type[t],
                "maskedResidual": residual_by_type[t],
                "maskedResidualO2": residual_o2_by_type[t] if has_o2_check else None,
            }
            for t in sorted(total_by_type)
        },
        "residualReports": residual_reports,
        "residualO2Reports": residual_o2_reports if has_o2_check else None,
        "redactorUnmatchedReports": redactor_unmatched_reports,
        "documents": per_doc,
    }


def compute_needs_review_stats(first_pass_items_per_doc: list[list[dict]], replay_outputs: list[dict]) -> dict:
    """②에서 OCR 대조에 걸린 값 / 뽑은 값("확인 필요" 비율)을 계산한다.

    ExtractionValidator(변경 없음)는 OCR 원문에 없는 값을 UNGROUNDED_VALUE로,
    가능 범위 밖 수치를 needsReview로 걸러낸다.
    """
    extracted_total = 0
    ungrounded_value = 0
    out_of_range = 0
    other_name_value_apart = 0
    other_validator_dropped = 0
    issue_counts: Counter[str] = Counter()

    for first_items, out in zip(first_pass_items_per_doc, replay_outputs):
        extracted_total += len(first_items)
        issues = out.get("issues") or []
        for iss in issues:
            itype = iss.get("type", "")
            issue_counts[itype] += 1
            if itype == "UNGROUNDED_VALUE":
                ungrounded_value += 1
            elif itype == "OTHER_NAME_VALUE_APART":
                other_name_value_apart += 1
            elif itype in ("EMPTY", "DUPLICATE", "BUNDLED_VALUES", "OTHER_NAME_HOLDS_VALUE", "CONFLICT"):
                other_validator_dropped += 1
        out_of_range += len(out.get("needsReview") or [])

    flagged = ungrounded_value + out_of_range
    return {
        "extractedTotal": extracted_total,
        "ocrCheckFlagged": flagged,
        "rate": round(flagged / extracted_total, 4) if extracted_total else 0.0,
        "ungroundedValue": ungrounded_value,
        "outOfRangeNeedsReview": out_of_range,
        "otherNameValueApart": other_name_value_apart,
        "otherValidatorDropped": other_validator_dropped,
        "issueCounts": dict(sorted(issue_counts.items())),
    }


def _score_by_template(expected_by_id: dict[str, list[dict]], predicted_by_id: dict[str, list[dict] | None],
                       errors_by_id: dict[str, str | None]) -> tuple[Score, dict[str, Score], list[dict]]:
    total = Score()
    by_template: dict[str, Score] = {}
    doc_scores: list[dict] = []
    for report_id, expected in expected_by_id.items():
        err = errors_by_id.get(report_id)
        if err or predicted_by_id.get(report_id) is None:
            sc = score_failed_document(expected, err or "출력 없음")
        else:
            sc = score_document(expected, predicted_by_id[report_id] or [])
        tpl = report_id.split("-")[0]
        total = total.add(sc)
        by_template[tpl] = by_template.get(tpl, Score()).add(sc)
        doc_scores.append({"id": report_id, "template": tpl, **sc.summary(), "error": err})
    return total, by_template, doc_scores


def _load_manifest_and_expected(data_dir: Path) -> tuple[list[dict], dict[str, list[dict]]]:
    rows = [
        json.loads(line)
        for line in (data_dir / "manifest.jsonl").read_text(encoding="utf-8").splitlines()
        if line.strip()
    ]
    expected = {
        row["id"]: json.loads((data_dir / f"{row['id']}.expected.json").read_text(encoding="utf-8"))["items"]
        for row in rows
    }
    return rows, expected


def prepare_ocr_dataset(scan_dir: Path, data_dir: Path, out_dir: Path) -> None:
    """조건 ①용 데이터 폴더를 eval/.cache/ 안에 만든다 (ocr.txt → <id>.txt)."""
    rows, _ = _load_manifest_and_expected(data_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(data_dir / "manifest.jsonl", out_dir / "manifest.jsonl")
    for row in rows:
        rid = row["id"]
        shutil.copyfile(scan_dir / rid / "ocr.txt", out_dir / f"{rid}.txt")
        shutil.copyfile(data_dir / f"{rid}.expected.json", out_dir / f"{rid}.expected.json")
    print(f"조건 ① OCR 데이터 폴더 생성 완료: {len(rows)}개 → {out_dir}")


def score_ocr_condition(eval_result_path: Path, scan_dir: Path, data_dir: Path, level: str, label: str) -> Path:
    """조건 ① (OCR 글자 → 기존 앱 추출 파이프라인) 결과를 채점·저장한다."""
    rows, expected_by_id = _load_manifest_and_expected(data_dir)
    pii_stats = score_pii_directory(rows, scan_dir)
    ocr_ms_by_id = {d["id"]: d["ocrMs"] for d in pii_stats["documents"]}

    raw = json.loads(eval_result_path.read_text(encoding="utf-8"))
    raw_summary = raw["summary"]
    docs_by_id = {d["id"]: d for d in raw["documents"]}

    total = Score()
    by_template: dict[str, Score] = {}
    latencies_ms: list[float] = []
    app_latencies_ms: list[float] = []
    ocr_latencies_ms: list[float] = []
    costs_usd: list[float] = []
    total_prompt = 0
    total_completion = 0
    doc_details: list[dict] = []
    needs_review_total = 0
    extracted_first_total = 0

    for row in rows:
        rid = row["id"]
        doc = docs_by_id[rid]
        ocr_ms = ocr_ms_by_id[rid]
        ocr_latencies_ms.append(ocr_ms)
        metrics = doc.get("metrics") or {}
        app_ms = metrics.get("latencyMs") or 0
        app_latencies_ms.append(app_ms)
        latencies_ms.append(ocr_ms + app_ms)

        pt = metrics.get("promptTokens") or 0
        ct = metrics.get("completionTokens") or 0
        total_prompt += pt
        total_completion += ct
        doc_cost = (pt * HAIKU_PRICE_IN + ct * HAIKU_PRICE_OUT) / 1_000_000
        costs_usd.append(doc_cost)

        # run_eval.py 결과는 이미 score_document를 돌았으나, 필드 정확도·템플릿별 F1을 위해 다시 집계한다
        # run_eval.py의 문서 객체에는 최종 report items가 없으므로 summary에서 f1과 fieldAccuracy를 가져오되
        # 템플릿별 점수는 doc의 tp/fp/fn으로 정확히 합산한다
        sc = Score(tp=doc["tp"], fp=doc["fp"], fn=doc["fn"])
        tpl = rid.split("-")[0]
        total = total.add(sc)
        by_template[tpl] = by_template.get(tpl, Score()).add(sc)
        diag = doc.get("diagnostics") or {}
        first_items = diag.get("firstPassItems") or []
        extracted_first_total += len(first_items)
        ungrounded = sum(1 for iss in (diag.get("issues") or []) if iss.get("type") == "UNGROUNDED_VALUE")
        needs_review_total += ungrounded
        doc_details.append(
            {
                "id": rid,
                "template": tpl,
                **sc.summary(),
                "ocrMs": ocr_ms,
                "appLatencyMs": app_ms,
                "totalLatencyMs": ocr_ms + app_ms,
                "promptTokens": pt,
                "completionTokens": ct,
                "costUsd": round(doc_cost, 6),
                "ungroundedInOcr": ungrounded,
                "error": doc.get("error"),
            }
        )

    n = len(rows)
    avg_ocr_ms = round(sum(ocr_latencies_ms) / n) if n else 0
    avg_app_ms = round(sum(app_latencies_ms) / n) if n else 0
    avg_total_ms = round(sum(latencies_ms) / n) if n else 0
    total_cost = round(sum(costs_usd), 6)
    avg_cost = round(total_cost / n, 6) if n else 0.0

    summary = {
        "condition": "1_ocr_text",
        "level": level,
        "metric": METRIC_VERSION,
        "documents": n,
        "failed": raw_summary.get("failed", 0),
        "itemF1": total.summary(),
        "byTemplate": {t: s.summary() for t, s in sorted(by_template.items())},
        "fieldAccuracy": raw_summary.get("fieldAccuracy"),
        "judgmentAccuracy": (raw_summary.get("fieldAccuracy") or {}).get("centerJudgment", {}).get("accuracy"),
        "needsReview": {
            "extractedTotal": extracted_first_total,
            "ungroundedValue": needs_review_total,
            "rate": round(needs_review_total / extracted_first_total, 4) if extracted_first_total else 0.0,
        },
        "piiPreMaskOcr": {
            "totalPii": pii_stats["totalPii"],
            "preMaskOcrFound": pii_stats["preMaskOcrFound"],
            "preMaskOcrFoundRate": pii_stats["preMaskOcrFoundRate"],
        },
        "tokens": {"prompt": total_prompt, "completion": total_completion},
        "totalCostUsd": total_cost,
        "avgCostUsd": avg_cost,
        "avgOcrMs": avg_ocr_ms,
        "avgLlmMs": avg_app_ms,
        "avgLatencyMs": avg_total_ms,
    }
    run_id = run_record.new_run_id("scan-ocr", label)
    out = run_record.save(
        run_id,
        "scan-extraction",
        "extraction",
        label=label,
        dataset={"name": data_dir.name, "level": level, "documents": n},
        config={
            "condition": "1_ocr_text",
            "model": raw_summary.get("model"),
            "pipeline": raw_summary.get("pipeline"),
            "promptVersion": raw_summary.get("promptVersion"),
            "sourceEvalResult": str(eval_result_path),
        },
        summary=summary,
        headline={
            "condition": "1_ocr_text",
            "level": level,
            "f1": summary["itemF1"]["f1"],
            "judgmentAccuracy": summary["judgmentAccuracy"],
            "avgCostUsd": avg_cost,
            "avgLatencyMs": avg_total_ms,
        },
        details={"documents": doc_details},
    )
    print(f"조건 ① 저장: {out} (runId={run_id})")
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    return out


def score_vision_conditions(
    vision_run_path: Path, replayed_dir: Path, scan_dir: Path, data_dir: Path, level: str, label: str
) -> Path:
    """조건 ②(비전+OCR대조)와 조건 ③(비전만, 같은 출력)을 함께 채점·저장한다."""
    rows, expected_by_id = _load_manifest_and_expected(data_dir)
    pii_stats = score_pii_directory(rows, scan_dir)
    ocr_ms_by_id = {d["id"]: d["ocrMs"] for d in pii_stats["documents"]}

    vrun = json.loads(vision_run_path.read_text(encoding="utf-8"))
    vdocs = {d["id"]: d for d in vrun["documents"]}
    vsummary = vrun["summary"]

    cond2_pred: dict[str, list[dict] | None] = {}
    cond3_pred: dict[str, list[dict] | None] = {}
    errors_by_id: dict[str, str | None] = {}
    first_lists: list[list[dict]] = []
    replay_outs: list[dict] = []
    ocr_latencies: list[float] = []
    vision_latencies: list[float] = []
    total_latencies: list[float] = []
    costs: list[float] = []
    per_doc_meta: list[dict] = []

    for row in rows:
        rid = row["id"]
        vdoc = vdocs[rid]
        err = vdoc.get("error")
        errors_by_id[rid] = err
        ocr_ms = ocr_ms_by_id[rid]
        v_ms = vdoc.get("latencyMs") or 0
        ocr_latencies.append(ocr_ms)
        vision_latencies.append(v_ms)
        total_latencies.append(ocr_ms + v_ms)
        costs.append(float(vdoc.get("costUsd") or 0.0))

        first_items = ((vdoc.get("parsed") or {}).get("items")) if not err else None
        cond3_pred[rid] = first_items
        replay_file = replayed_dir / f"{rid}.json"
        if not err and replay_file.exists():
            rout = json.loads(replay_file.read_text(encoding="utf-8"))
            cond2_pred[rid] = rout.get("validatedItems") or []
            first_lists.append(first_items or [])
            replay_outs.append(rout)
        else:
            cond2_pred[rid] = None

        per_doc_meta.append(
            {
                "id": rid,
                "template": rid.split("-")[0],
                "ocrMs": ocr_ms,
                "visionMs": v_ms,
                "totalLatencyMs": ocr_ms + v_ms,
                "usage": vdoc.get("usage"),
                "costUsd": vdoc.get("costUsd"),
                "error": err,
            }
        )

    c2_total, c2_tpl, c2_docs = _score_by_template(expected_by_id, cond2_pred, errors_by_id)
    c3_total, c3_tpl, c3_docs = _score_by_template(expected_by_id, cond3_pred, errors_by_id)
    c2_fields = score_fields(c2_total.matches)
    c3_fields = score_fields(c3_total.matches)
    nr_stats = compute_needs_review_stats(first_lists, replay_outs)

    n = len(rows)
    total_cost = round(sum(costs), 6)
    avg_cost = round(total_cost / n, 6) if n else 0.0
    avg_ocr_ms = round(sum(ocr_latencies) / n) if n else 0
    avg_vision_ms = round(sum(vision_latencies) / n) if n else 0
    avg_total_ms = round(sum(total_latencies) / n) if n else 0

    summary = {
        "level": level,
        "repeat": vsummary.get("repeat"),
        "metric": METRIC_VERSION,
        "documents": n,
        "failed": vsummary.get("failed", 0),
        "condition2_vision_ocr": {
            "itemF1": c2_total.summary(),
            "byTemplate": {t: s.summary() for t, s in sorted(c2_tpl.items())},
            "fieldAccuracy": c2_fields,
            "judgmentAccuracy": c2_fields["centerJudgment"]["accuracy"],
            "needsReview": nr_stats,
        },
        "condition3_vision_only": {
            "itemF1": c3_total.summary(),
            "byTemplate": {t: s.summary() for t, s in sorted(c3_tpl.items())},
            "fieldAccuracy": c3_fields,
            "judgmentAccuracy": c3_fields["centerJudgment"]["accuracy"],
        },
        "pii": {k: v for k, v in pii_stats.items() if k != "documents"},
        "tokens": {
            "input": vsummary.get("totalInputTokens", 0),
            "output": vsummary.get("totalOutputTokens", 0),
        },
        "totalCostUsd": total_cost,
        "avgCostUsd": avg_cost,
        "avgOcrMs": avg_ocr_ms,
        "avgVisionMs": avg_vision_ms,
        "avgLatencyMs": avg_total_ms,
    }

    run_id = run_record.new_run_id("scan-vision", label)
    out = run_record.save(
        run_id,
        "scan-extraction",
        "extraction",
        label=label,
        dataset={"name": data_dir.name, "level": level, "documents": n},
        config={
            "conditions": ["2_vision_ocr", "3_vision_only"],
            "model": vsummary.get("model"),
            "promptVersion": vsummary.get("promptVersion"),
            "thinking": vsummary.get("thinking"),
            "maxTokens": vsummary.get("maxTokens"),
            "repeat": vsummary.get("repeat"),
        },
        summary=summary,
        headline={
            "level": level,
            "repeat": vsummary.get("repeat"),
            "cond2F1": summary["condition2_vision_ocr"]["itemF1"]["f1"],
            "cond3F1": summary["condition3_vision_only"]["itemF1"]["f1"],
            "needsReviewRate": nr_stats["rate"],
            "piiResidual": f"{pii_stats['maskedResidual']}/{pii_stats['totalPii']}",
            "avgCostUsd": avg_cost,
            "avgLatencyMs": avg_total_ms,
        },
        details={
            "condition2": c2_docs,
            "condition3": c3_docs,
            "piiDocuments": pii_stats["documents"],
            "timingAndCost": per_doc_meta,
        },
    )
    print(f"조건 ②·③ 저장: {out} (runId={run_id})")
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    return out


def build_replay_inputs_from_vision(vision_run_path: Path, scan_dir: Path, data_dir: Path,
                                    out_dir: Path, split: str = "all") -> None:
    """015에 저장한 비전 출력(vision_run.json)에 새 OCR 글자(ocr.txt)를 원문으로 넣어 재생 입력을 만든다(모델 호출 0회)."""
    rows, _ = _load_manifest_and_expected(data_dir)
    rows = filter_split(rows, split)
    vrun = json.loads(vision_run_path.read_text(encoding="utf-8"))
    vdocs = {d["id"]: d for d in vrun["documents"]}
    out_dir.mkdir(parents=True, exist_ok=True)

    written = 0
    for row in rows:
        rid = row["id"]
        vdoc = vdocs[rid]
        parsed = vdoc.get("parsed")
        if not parsed or vdoc.get("error"):
            continue
        ocr_txt = (scan_dir / rid / "ocr.txt").resolve()
        if not ocr_txt.exists():
            raise FileNotFoundError(f"ocr.txt 없음: {ocr_txt}")
        header = {k: parsed.get(k) for k in ("examDate", "examType", "sex", "age")}
        (out_dir / f"{rid}.json").write_text(
            json.dumps(
                {
                    "id": rid,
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
        written += 1
    print(f"재생 입력 생성 완료(split={split}): {written}개 → {out_dir}")


def score_ocr_variant(
    vision_run_path: Path,
    replayed_dir: Path,
    scan_dir: Path,
    data_dir: Path,
    *,
    level: str,
    variant: str,
    split: str,
    extra_code: bool,
    label: str,
) -> Path:
    """지시서 017: 모델 재호출 없이 OCR 변형(O0~O3)의 잔존(같은 OCR/O2)·거절·값 손실·② 재생 F1·OCR 시간을 채점한다."""
    all_rows, all_expected = _load_manifest_and_expected(data_dir)
    rows = filter_split(all_rows, split)
    expected_by_id = {r["id"]: all_expected[r["id"]] for r in rows}

    pii_stats = score_pii_directory(rows, scan_dir)
    ocr_ms_by_id = {d["id"]: d["ocrMs"] for d in pii_stats["documents"]}

    vrun = json.loads(vision_run_path.read_text(encoding="utf-8"))
    vdocs = {d["id"]: d for d in vrun["documents"]}

    cond2_pred: dict[str, list[dict] | None] = {}
    errors_by_id: dict[str, str | None] = {}
    first_lists: list[list[dict]] = []
    replay_outs: list[dict] = []
    total_readable_before = 0
    total_lost_after = 0
    value_loss_docs: list[dict] = []

    for row in rows:
        rid = row["id"]
        vdoc = vdocs[rid]
        err = vdoc.get("error")
        errors_by_id[rid] = err
        first_items = ((vdoc.get("parsed") or {}).get("items")) if not err else None
        replay_file = replayed_dir / f"{rid}.json"
        if not err and replay_file.exists():
            rout = json.loads(replay_file.read_text(encoding="utf-8"))
            cond2_pred[rid] = rout.get("validatedItems") or []
            first_lists.append(first_items or [])
            replay_outs.append(rout)
        else:
            cond2_pred[rid] = None

        pre_text = (scan_dir / rid / "ocr.txt").read_text(encoding="utf-8")
        post_text = (scan_dir / rid / "masked-ocr.txt").read_text(encoding="utf-8")
        vloss = compute_value_loss(expected_by_id[rid], pre_text, post_text)
        total_readable_before += vloss["readableBefore"]
        total_lost_after += vloss["lostAfter"]
        if vloss["lostAfter"] > 0:
            value_loss_docs.append({"id": rid, **vloss})

    c2_total, c2_tpl, c2_docs = _score_by_template(expected_by_id, cond2_pred, errors_by_id)
    c2_fields = score_fields(c2_total.matches)
    nr_stats = compute_needs_review_stats(first_lists, replay_outs)

    n = len(rows)
    avg_ocr_ms = round(sum(ocr_ms_by_id.values()) / n) if n else 0

    summary = {
        "level": level,
        "variant": variant,
        "split": split,
        "extraCode": extra_code,
        "metric": METRIC_VERSION,
        "documents": n,
        "modelCalls": 0,
        "costUsd": 0.0,
        "pii": {k: v for k, v in pii_stats.items() if k != "documents"},
        "rejectedReports": pii_stats["rejectedCount"],
        "valueLoss": {
            "readableBefore": total_readable_before,
            "lostAfter": total_lost_after,
            "rate": round(total_lost_after / total_readable_before, 4) if total_readable_before else 0.0,
            "affectedReports": value_loss_docs,
        },
        "condition2_replay": {
            "itemF1": c2_total.summary(),
            "byTemplate": {t: s.summary() for t, s in sorted(c2_tpl.items())},
            "fieldAccuracy": c2_fields,
            "judgmentAccuracy": c2_fields["centerJudgment"]["accuracy"],
            "needsReview": nr_stats,
        },
        "avgOcrMs": avg_ocr_ms,
    }

    run_id = run_record.new_run_id("scan-ocr-improve", label)
    out = run_record.save(
        run_id,
        "scan-ocr-improve",
        "extraction",
        label=label,
        dataset={"name": data_dir.name, "level": level, "split": split, "documents": n},
        config={
            "variant": variant,
            "split": split,
            "extraCode": extra_code,
            "visionSource": str(vision_run_path),
            "modelCalls": 0,
        },
        summary=summary,
        headline={
            "split": split,
            "level": level,
            "variant": variant,
            "extraCode": extra_code,
            "residualSame": f"{pii_stats['maskedResidual']}/{pii_stats['totalPii']}",
            "residualO2": (
                f"{pii_stats['maskedResidualO2']}/{pii_stats['totalPii']}"
                if pii_stats["maskedResidualO2"] is not None
                else None
            ),
            "rejected": pii_stats["rejectedCount"],
            "valueLoss": total_lost_after,
            "cond2F1": summary["condition2_replay"]["itemF1"]["f1"],
            "needsReviewRate": nr_stats["rate"],
            "avgOcrMs": avg_ocr_ms,
        },
        details={
            "condition2": c2_docs,
            "piiDocuments": pii_stats["documents"],
        },
    )
    print(f"OCR 개선 채점 저장: {out} (runId={run_id})")
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    return out


def main() -> None:
    parser = argparse.ArgumentParser(description="스캔 결과지 평가 채점기 (ADR 0018)")
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_prep = sub.add_parser("prepare-ocr-dataset", help="조건 ①용 OCR 텍스트 데이터 폴더를 .cache에 만든다")
    p_prep.add_argument("--scan-dir", type=Path, required=True)
    p_prep.add_argument("--data", type=Path, required=True)
    p_prep.add_argument("--out", type=Path, required=True)

    p_ocr = sub.add_parser("score-ocr", help="조건 ①(OCR 글자) 채점 및 run_record 저장")
    p_ocr.add_argument("--eval-result", type=Path, required=True)
    p_ocr.add_argument("--scan-dir", type=Path, required=True)
    p_ocr.add_argument("--data", type=Path, required=True)
    p_ocr.add_argument("--level", choices=["light", "heavy"], required=True)
    p_ocr.add_argument("--label", required=True)

    p_vis = sub.add_parser("score-vision", help="조건 ②·③(비전 + OCR 대조 / 비전만) 채점 및 run_record 저장")
    p_vis.add_argument("--vision-run", type=Path, required=True)
    p_vis.add_argument("--replayed", type=Path, required=True)
    p_vis.add_argument("--scan-dir", type=Path, required=True)
    p_vis.add_argument("--data", type=Path, required=True)
    p_vis.add_argument("--level", choices=["light", "heavy"], required=True)
    p_vis.add_argument("--label", required=True)

    p_rep = sub.add_parser("build-replay-inputs", help="저장된 비전 출력 + 새 ocr.txt로 재생 입력 생성")
    p_rep.add_argument("--vision-run", type=Path, required=True)
    p_rep.add_argument("--scan-dir", type=Path, required=True)
    p_rep.add_argument("--data", type=Path, required=True)
    p_rep.add_argument("--out", type=Path, required=True)
    p_rep.add_argument("--split", choices=["dev", "test", "all"], default="all")

    p_var = sub.add_parser("score-ocr-variant", help="지시서 017: OCR 변형(O0~O3) 모델 재호출 없는 채점")
    p_var.add_argument("--vision-run", type=Path, required=True)
    p_var.add_argument("--replayed", type=Path, required=True)
    p_var.add_argument("--scan-dir", type=Path, required=True)
    p_var.add_argument("--data", type=Path, required=True)
    p_var.add_argument("--level", choices=["light", "heavy"], required=True)
    p_var.add_argument("--variant", choices=["O0", "O1", "O2", "O3"], required=True)
    p_var.add_argument("--split", choices=["dev", "test", "all"], required=True)
    p_var.add_argument("--extra-code", action="store_true")
    p_var.add_argument("--label", required=True)

    args = parser.parse_args()
    if args.cmd == "prepare-ocr-dataset":
        prepare_ocr_dataset(args.scan_dir, args.data, args.out)
    elif args.cmd == "score-ocr":
        score_ocr_condition(args.eval_result, args.scan_dir, args.data, args.level, args.label)
    elif args.cmd == "score-vision":
        score_vision_conditions(args.vision_run, args.replayed, args.scan_dir, args.data, args.level, args.label)
    elif args.cmd == "build-replay-inputs":
        build_replay_inputs_from_vision(args.vision_run, args.scan_dir, args.data, args.out, split=args.split)
    else:
        score_ocr_variant(
            args.vision_run,
            args.replayed,
            args.scan_dir,
            args.data,
            level=args.level,
            variant=args.variant,
            split=args.split,
            extra_code=args.extra_code,
            label=args.label,
        )


if __name__ == "__main__":
    main()
