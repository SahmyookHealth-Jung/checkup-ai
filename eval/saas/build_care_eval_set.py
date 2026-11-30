"""2단계(진료 연계 카드) 평가용 합성 수검자 3년치 평가셋 생성기 (ADR 0016 측정 표).

모든 데이터는 합성 값이며 실제 수검자·기관 데이터가 아니다 (CLAUDE.md 절대 규칙 1).
사용법 (eval/ 폴더에서):
    .venv/bin/python -m saas.build_care_eval_set
"""
from __future__ import annotations

import json
from pathlib import Path

from run_record import EVAL_DIR

OUT_FILE = EVAL_DIR / "saas" / "care-cards-v1" / "cases.json"


def build_cases() -> list[dict]:
    """가상 센터 A(demo-a) 코드·진료과 표 기준 20명의 합성 3년치 수검자 시나리오."""
    return [
        # 1. 혈압 2개 항목 → 순환기내과 1장 묶음 + 3년 상승 추이
        {
            "id": "care-001",
            "scenario": "혈압 수축기·이완기 동시 질환의심 → 순환기내과 1장 묶음 + 3년 상승",
            "request": {
                "examineeRef": "CARE-001", "sex": "M", "age": 54,
                "exams": [
                    {"date": "2026-11-20", "items": [
                        {"code": "BP111", "value": "148", "unit": "mmHg"},
                        {"code": "BP112", "value": "94", "unit": "mmHg"},
                        {"code": "CH214", "value": "92", "unit": "mg/dL"},
                    ]},
                    {"date": "2025-11-18", "items": [
                        {"code": "BP111", "value": "136", "unit": "mmHg"},
                        {"code": "BP112", "value": "88", "unit": "mmHg"},
                    ]},
                    {"date": "2024-11-12", "items": [
                        {"code": "BP111", "value": "128", "unit": "mmHg"},
                        {"code": "BP112", "value": "82", "unit": "mmHg"},
                    ]},
                ],
            },
            "expected": {
                "cards": [
                    {"departmentCode": "CARDIO", "departmentName": "순환기내과", "items": ["SYSTOLIC_BP", "DIASTOLIC_BP"]},
                ],
                "ongoingCare": [],
                "needsReview": [],
                "trends": {"SYSTOLIC_BP": {"direction": "UP", "delta": 12, "points": 3},
                           "DIASTOLIC_BP": {"direction": "UP", "delta": 6, "points": 3}},
                "judgmentMismatches": 0,
            },
        },
        # 2. 공복혈당·LDL·중성지방 → 내분비내과 1장 묶음 (질문 중복 제거 & 5개 상한)
        {
            "id": "care-002",
            "scenario": "혈당·지질 3개 항목 → 내분비내과 1장 묶음 + 상승/유지/감소 혼합",
            "request": {
                "examineeRef": "CARE-002", "sex": "F", "age": 58,
                "exams": [
                    {"date": "2026-10-15", "items": [
                        {"code": "CH214", "value": "135", "unit": "mg/dL"},
                        {"code": "CH234", "value": "172", "unit": "mg/dL"},
                        {"code": "CH233", "value": "240", "unit": "mg/dL"},
                    ]},
                    {"date": "2025-10-12", "items": [
                        {"code": "CH214", "value": "120", "unit": "mg/dL"},
                        {"code": "CH234", "value": "172", "unit": "mg/dL"},
                        {"code": "CH233", "value": "265", "unit": "mg/dL"},
                    ]},
                    {"date": "2024-10-10", "items": [
                        {"code": "CH214", "value": "110", "unit": "mg/dL"},
                    ]},
                ],
            },
            "expected": {
                "cards": [
                    {"departmentCode": "ENDO", "departmentName": "내분비내과",
                     "items": ["FASTING_GLUCOSE", "LDL_CHOLESTEROL", "TRIGLYCERIDES"]},
                ],
                "ongoingCare": [],
                "needsReview": [],
                "trends": {
                    "FASTING_GLUCOSE": {"direction": "UP", "delta": 15, "points": 3},
                    "LDL_CHOLESTEROL": {"direction": "STABLE", "delta": 0, "points": 2},
                    "TRIGLYCERIDES": {"direction": "DOWN", "delta": -25, "points": 2},
                },
                "judgmentMismatches": 0,
            },
        },
        # 3. 간 기능 3개 항목(성별별 γ-GTP 남성) → 소화기내과 1장
        {
            "id": "care-003",
            "scenario": "AST·ALT·γ-GTP(남성 78 이상) → 소화기내과 1장 묶음",
            "request": {
                "examineeRef": "CARE-003", "sex": "M", "age": 46,
                "exams": [
                    {"date": "2026-09-20", "items": [
                        {"code": "CH261", "value": "68", "unit": "U/L"},
                        {"code": "CH262", "value": "82", "unit": "U/L"},
                        {"code": "CH263", "value": "95", "unit": "U/L"},
                    ]},
                    {"date": "2025-09-18", "items": [
                        {"code": "CH261", "value": "48", "unit": "U/L"},
                        {"code": "CH262", "value": "55", "unit": "U/L"},
                        {"code": "CH263", "value": "70", "unit": "U/L"},
                    ]},
                ],
            },
            "expected": {
                "cards": [
                    {"departmentCode": "GI", "departmentName": "소화기내과", "items": ["AST", "ALT", "GAMMA_GTP"]},
                ],
                "ongoingCare": [],
                "needsReview": [],
                "trends": {"AST": {"direction": "UP", "delta": 20, "points": 2},
                           "ALT": {"direction": "UP", "delta": 27, "points": 2},
                           "GAMMA_GTP": {"direction": "UP", "delta": 25, "points": 2}},
                "judgmentMismatches": 0,
            },
        },
        # 4. 여성 γ-GTP 50(질환의심) + 여성 혈색소 9.4(질환의심) → 소화기내과 + 혈액내과
        {
            "id": "care-004",
            "scenario": "여성 특이 기준(γ-GTP 46 이상, 혈색소 10.0 미만) → 소화기내과 + 혈액내과",
            "request": {
                "examineeRef": "CARE-004", "sex": "F", "age": 39,
                "exams": [
                    {"date": "2026-08-10", "items": [
                        {"code": "CH263", "value": "50", "unit": "U/L"},
                        {"code": "HE305", "value": "9.4 L", "unit": "g/dL"},
                    ]},
                    {"date": "2025-08-05", "items": [
                        {"code": "CH263", "value": "38", "unit": "U/L"},
                        {"code": "HE305", "value": "11.2", "unit": "g/dL"},
                    ]},
                ],
            },
            "expected": {
                "cards": [
                    {"departmentCode": "GI", "departmentName": "소화기내과", "items": ["GAMMA_GTP"]},
                    {"departmentCode": "HEMATO", "departmentName": "혈액내과", "items": ["HEMOGLOBIN"]},
                ],
                "ongoingCare": [],
                "needsReview": [],
                "trends": {"GAMMA_GTP": {"direction": "UP", "delta": 12, "points": 2},
                           "HEMOGLOBIN": {"direction": "DOWN", "delta": -1.8, "points": 2}},
                "judgmentMismatches": 0,
            },
        },
        # 5. 신장(요단백 양성(1+) + 크레아티닌 1.8 + eGFR 45) → 신장내과 1장 + 글자 추이(NON_NUMERIC)
        {
            "id": "care-005",
            "scenario": "요단백(글자 추이)·크레아티닌·eGFR → 신장내과 1장 묶음",
            "request": {
                "examineeRef": "CARE-005", "sex": "M", "age": 63,
                "exams": [
                    {"date": "2026-11-01", "items": [
                        {"code": "UR402", "value": "양성(1+)"},
                        {"code": "CH251", "value": "1.8", "unit": "mg/dL"},
                        {"code": "CH252", "value": "45", "unit": "mL/min/1.73m²"},
                    ]},
                    {"date": "2025-11-01", "items": [
                        {"code": "UR402", "value": "음성"},
                        {"code": "CH251", "value": "1.3", "unit": "mg/dL"},
                        {"code": "CH252", "value": "64", "unit": "mL/min/1.73m²"},
                    ]},
                    {"date": "2024-11-01", "items": [
                        {"code": "UR402", "value": "음성"},
                        {"code": "CH251", "value": "1.1", "unit": "mg/dL"},
                        {"code": "CH252", "value": "76", "unit": "mL/min/1.73m²"},
                    ]},
                ],
            },
            "expected": {
                "cards": [
                    {"departmentCode": "NEPHRO", "departmentName": "신장내과",
                     "items": ["URINE_PROTEIN", "SERUM_CREATININE", "EGFR"]},
                ],
                "ongoingCare": [],
                "needsReview": [],
                "trends": {
                    "URINE_PROTEIN": {"direction": "NON_NUMERIC", "delta": None, "points": 3},
                    "SERUM_CREATININE": {"direction": "UP", "delta": 0.5, "points": 3},
                    "EGFR": {"direction": "DOWN", "delta": -19, "points": 3},
                },
                "judgmentMismatches": 0,
            },
        },
        # 6. 흉부방사선 질환의심 → 호흡기내과 + 글자 추이
        {
            "id": "care-006",
            "scenario": "흉부방사선 결절 의심 → 호흡기내과 1장",
            "request": {
                "examineeRef": "CARE-006", "sex": "M", "age": 61,
                "exams": [
                    {"date": "2026-10-05", "items": [
                        {"code": "RA501", "value": "우상엽 결절 의심"},
                    ]},
                    {"date": "2025-10-02", "items": [
                        {"code": "RA501", "value": "정상"},
                    ]},
                ],
            },
            "expected": {
                "cards": [
                    {"departmentCode": "PULMO", "departmentName": "호흡기내과", "items": ["CHEST_XRAY"]},
                ],
                "ongoingCare": [],
                "needsReview": [],
                "trends": {"CHEST_XRAY": {"direction": "NON_NUMERIC", "delta": None, "points": 2}},
                "judgmentMismatches": 0,
            },
        },
        # 7. 비만(BMI + 허리둘레) → 가정의학과 1장
        {
            "id": "care-007",
            "scenario": "BMI 31.2 + 여성 허리둘레 89cm → 가정의학과 1장",
            "request": {
                "examineeRef": "CARE-007", "sex": "F", "age": 44,
                "exams": [
                    {"date": "2026-07-20", "items": [
                        {"code": "BM104", "value": "31.2"},
                        {"code": "BM103", "value": "89"},
                    ]},
                    {"date": "2025-07-18", "items": [
                        {"code": "BM104", "value": "29.4"},
                        {"code": "BM103", "value": "84"},
                    ]},
                ],
            },
            "expected": {
                "cards": [
                    {"departmentCode": "FM", "departmentName": "가정의학과",
                     "items": ["BMI", "WAIST_CIRCUMFERENCE"]},
                ],
                "ongoingCare": [],
                "needsReview": [],
                "trends": {"BMI": {"direction": "UP", "delta": 1.8, "points": 2},
                           "WAIST_CIRCUMFERENCE": {"direction": "UP", "delta": 5, "points": 2}},
                "judgmentMismatches": 0,
            },
        },
        # 8. 전부 정상A / 정상B → 카드 0장 (잘못된 권고 0)
        {
            "id": "care-008",
            "scenario": "정상A·정상B(경계)만 있음 → 진료 연계 카드 0장, 고지문 포함",
            "request": {
                "examineeRef": "CARE-008", "sex": "F", "age": 35,
                "exams": [
                    {"date": "2026-11-10", "items": [
                        {"code": "BP111", "value": "124", "unit": "mmHg"},
                        {"code": "CH214", "value": "108", "unit": "mg/dL"},
                        {"code": "CH231", "value": "215", "unit": "mg/dL"},
                        {"code": "CH261", "value": "28", "unit": "U/L"},
                        {"code": "CH241", "value": "4.4", "unit": "g/dL"},
                    ]},
                ],
            },
            "expected": {
                "cards": [],
                "ongoingCare": [],
                "needsReview": [],
                "trends": {},
                "judgmentMismatches": 0,
            },
        },
        # 9. 유질환(DISEASED) 분리: 혈압은 유질환(ongoingCare), 공복혈당은 신규 질환의심(ENDO 카드)
        {
            "id": "care-009",
            "scenario": "유질환(혈압)은 ongoingCare로 분리, 신규 질환의심(혈당)은 ENDO 카드",
            "request": {
                "examineeRef": "CARE-009", "sex": "M", "age": 60,
                "exams": [
                    {"date": "2026-11-15", "items": [
                        {"code": "BP111", "value": "146", "unit": "mmHg", "judgment": "DISEASED"},
                        {"code": "CH214", "value": "140", "unit": "mg/dL", "judgment": "SUSPECT"},
                    ]},
                    {"date": "2025-11-10", "items": [
                        {"code": "BP111", "value": "152", "unit": "mmHg"},
                        {"code": "CH214", "value": "122", "unit": "mg/dL"},
                    ]},
                ],
            },
            "expected": {
                "cards": [
                    {"departmentCode": "ENDO", "departmentName": "내분비내과", "items": ["FASTING_GLUCOSE"]},
                ],
                "ongoingCare": ["SYSTOLIC_BP"],
                "needsReview": [],
                "trends": {"FASTING_GLUCOSE": {"direction": "UP", "delta": 18, "points": 2}},
                "judgmentMismatches": 1,
            },
        },
        # 10. 의사 판정 불일치(고시 SUSPECT + 의사 NORMAL_B) → 카드 0장, 고시 판정 미노출 (결정 17)
        {
            "id": "care-010",
            "scenario": "고시 질환의심(131) + 의사 NORMAL_B → 카드 제외, 고시 판정 미노출",
            "request": {
                "examineeRef": "CARE-010", "sex": "F", "age": 50,
                "exams": [
                    {"date": "2026-11-20", "items": [
                        {"code": "CH214", "value": "131", "unit": "mg/dL", "judgment": "NORMAL_B"},
                    ]},
                ],
            },
            "expected": {
                "cards": [],
                "ongoingCare": [],
                "needsReview": [],
                "trends": {},
                "judgmentMismatches": 1,
                "mustNotContain": ["질환의심", "SUSPECT"],
            },
        },
        # 11. 의사 판정 불일치(고시 NORMAL_B + 의사 SUSPECT) → ENDO 카드 + F2, 정상B 미노출
        {
            "id": "care-011",
            "scenario": "고시 정상B(118) + 의사 SUSPECT → ENDO 카드(F2), 정상B 미노출",
            "request": {
                "examineeRef": "CARE-011", "sex": "M", "age": 52,
                "exams": [
                    {"date": "2026-11-20", "items": [
                        {"code": "CH214", "value": "118", "unit": "mg/dL", "judgment": "SUSPECT"},
                    ]},
                ],
            },
            "expected": {
                "cards": [
                    {"departmentCode": "ENDO", "departmentName": "내분비내과", "items": ["FASTING_GLUCOSE"]},
                ],
                "ongoingCare": [],
                "needsReview": [],
                "trends": {"FASTING_GLUCOSE": {"direction": "SINGLE", "delta": None, "points": 1}},
                "judgmentMismatches": 1,
                "mustNotContain": ["정상B", "NORMAL_B"],
            },
        },
        # 12. 기준표 없는 항목(시력·청력) + 의사 SUSPECT → 안과 + 이비인후과
        {
            "id": "care-012",
            "scenario": "시력(좌)·청력(우) 의사 SUSPECT → 안과 + 이비인후과 카드",
            "request": {
                "examineeRef": "CARE-012", "sex": "F", "age": 66,
                "exams": [
                    {"date": "2026-10-20", "items": [
                        {"code": "EY121", "value": "0.3", "judgment": "SUSPECT"},
                        {"code": "EA132", "value": "비정상", "judgment": "SUSPECT"},
                    ]},
                    {"date": "2025-10-18", "items": [
                        {"code": "EY121", "value": "0.6"},
                        {"code": "EA132", "value": "정상"},
                    ]},
                ],
            },
            "expected": {
                "cards": [
                    {"departmentCode": "OPHTH", "departmentName": "안과", "items": ["VISION_LEFT"]},
                    {"departmentCode": "ENT", "departmentName": "이비인후과", "items": ["HEARING_RIGHT"]},
                ],
                "ongoingCare": [],
                "needsReview": [],
                "trends": {
                    "VISION_LEFT": {"direction": "DOWN", "delta": -0.3, "points": 2},
                    "HEARING_RIGHT": {"direction": "NON_NUMERIC", "delta": None, "points": 2},
                },
                "judgmentMismatches": 2,
            },
        },
        # 13. 미매핑(PROPOSED CH216 + 모르는 코드) + 범위 밖(OUT_OF_RANGE) → needsReview
        {
            "id": "care-013",
            "scenario": "PROPOSED 코드·미등록 코드·범위 밖 값은 needsReview로 분리",
            "request": {
                "examineeRef": "CARE-013", "sex": "M", "age": 48,
                "exams": [
                    {"date": "2026-11-20", "items": [
                        {"code": "CH214", "value": "135", "unit": "mg/dL"},
                        {"code": "CH216", "value": "190", "unit": "mg/dL"},
                        {"code": "ZZ999", "value": "12"},
                        {"code": "CH261", "value": "9999", "unit": "U/L"},
                    ]},
                ],
            },
            "expected": {
                "cards": [
                    {"departmentCode": "ENDO", "departmentName": "내분비내과", "items": ["FASTING_GLUCOSE"]},
                ],
                "ongoingCare": [],
                "needsReview": ["CH216", "ZZ999", "AST"],
                "trends": {"FASTING_GLUCOSE": {"direction": "SINGLE", "delta": None, "points": 1}},
                "judgmentMismatches": 0,
            },
        },
        # 14. 과거·최신 단위 불일치(mmol/L → mg/dL) → NON_NUMERIC(delta=null) 오계산 방지
        {
            "id": "care-014",
            "scenario": "직전 검진과 단위 불일치(mmol/L vs mg/dL) → NON_NUMERIC, delta=null",
            "request": {
                "examineeRef": "CARE-014", "sex": "F", "age": 55,
                "exams": [
                    {"date": "2026-11-20", "items": [
                        {"code": "CH214", "value": "142", "unit": "mg/dL"},
                    ]},
                    {"date": "2025-11-18", "items": [
                        {"code": "CH214", "value": "6.8", "unit": "mmol/L"},
                    ]},
                ],
            },
            "expected": {
                "cards": [
                    {"departmentCode": "ENDO", "departmentName": "내분비내과", "items": ["FASTING_GLUCOSE"]},
                ],
                "ongoingCare": [],
                "needsReview": [],
                "trends": {"FASTING_GLUCOSE": {"direction": "NON_NUMERIC", "delta": None, "points": 2}},
                "judgmentMismatches": 0,
            },
        },
        # 15. 날짜 뒤섞임(2024 → 2026 → 2025) → 최신(2026) 기준 판정 & 오름차순 추이
        {
            "id": "care-015",
            "scenario": "exams 날짜가 비정렬이어도 최신(2026) 기준 판정 + 오름차순 추이",
            "request": {
                "examineeRef": "CARE-015", "sex": "M", "age": 50,
                "exams": [
                    {"date": "2024-05-01", "items": [{"code": "CH214", "value": "95", "unit": "mg/dL"}]},
                    {"date": "2026-05-01", "items": [{"code": "CH214", "value": "138", "unit": "mg/dL"}]},
                    {"date": "2025-05-01", "items": [{"code": "CH214", "value": "116", "unit": "mg/dL"}]},
                ],
            },
            "expected": {
                "cards": [
                    {"departmentCode": "ENDO", "departmentName": "내분비내과", "items": ["FASTING_GLUCOSE"]},
                ],
                "ongoingCare": [],
                "needsReview": [],
                "trends": {"FASTING_GLUCOSE": {"direction": "UP", "delta": 22, "points": 3}},
                "judgmentMismatches": 0,
            },
        },
        # 16. 고위험 다중 질환의심 10개 항목 (> max-items 8) → 잘림 없이 10개 전부 권고!
        {
            "id": "care-016",
            "scenario": "10개 동시 질환의심(해설 상한 8 초과) → 누락 0, 6개 진료과 정렬 순서 유지",
            "request": {
                "examineeRef": "CARE-016", "sex": "M", "age": 62,
                "exams": [
                    {"date": "2026-11-20", "items": [
                        {"code": "BM104", "value": "31.5"},                        # FM (90)
                        {"code": "RA501", "value": "폐결절 의심"},                  # PULMO (50)
                        {"code": "CH251", "value": "1.9", "unit": "mg/dL"},        # NEPHRO (40)
                        {"code": "CH252", "value": "42", "unit": "mL/min/1.73m²"}, # NEPHRO (40)
                        {"code": "CH261", "value": "65", "unit": "U/L"},           # GI (30)
                        {"code": "CH262", "value": "70", "unit": "U/L"},           # GI (30)
                        {"code": "CH214", "value": "150", "unit": "mg/dL"},        # ENDO (20)
                        {"code": "CH232", "value": "34", "unit": "mg/dL"},         # ENDO (20)
                        {"code": "BP111", "value": "155", "unit": "mmHg"},         # CARDIO (10)
                        {"code": "HE305", "value": "10.5", "unit": "g/dL"},        # HEMATO (60)
                    ]},
                ],
            },
            "expected": {
                "cards": [
                    {"departmentCode": "CARDIO", "departmentName": "순환기내과", "items": ["SYSTOLIC_BP"]},
                    {"departmentCode": "ENDO", "departmentName": "내분비내과",
                     "items": ["FASTING_GLUCOSE", "HDL_CHOLESTEROL"]},
                    {"departmentCode": "GI", "departmentName": "소화기내과", "items": ["AST", "ALT"]},
                    {"departmentCode": "NEPHRO", "departmentName": "신장내과",
                     "items": ["SERUM_CREATININE", "EGFR"]},
                    {"departmentCode": "PULMO", "departmentName": "호흡기내과", "items": ["CHEST_XRAY"]},
                    {"departmentCode": "HEMATO", "departmentName": "혈액내과", "items": ["HEMOGLOBIN"]},
                    {"departmentCode": "FM", "departmentName": "가정의학과", "items": ["BMI"]},
                ],
                "ongoingCare": [],
                "needsReview": [],
                "trends": {},
                "judgmentMismatches": 0,
            },
        },
        # 17. 성별 미입력(sex 생략): 성별 무관 항목(공복혈당)은 권고, 성별 의존 애매값(혈색소 11.0)은 needsReview
        {
            "id": "care-017",
            "scenario": "성별 미입력: 공복혈당 140은 권고, 혈색소 11.0(남 질환의심/여 정상B)은 needsReview",
            "request": {
                "examineeRef": "CARE-017", "age": 49,
                "exams": [
                    {"date": "2026-11-20", "items": [
                        {"code": "CH214", "value": "140", "unit": "mg/dL"},
                        {"code": "HE305", "value": "11.0", "unit": "g/dL"},
                    ]},
                ],
            },
            "expected": {
                "cards": [
                    {"departmentCode": "ENDO", "departmentName": "내분비내과", "items": ["FASTING_GLUCOSE"]},
                ],
                "ongoingCare": [],
                "needsReview": ["혈색소"],
                "trends": {"FASTING_GLUCOSE": {"direction": "SINGLE", "delta": None, "points": 1}},
                "judgmentMismatches": 0,
            },
        },
        # 18. OTHER 종합검진 항목(HbA1c, CEA, TSH 등)만 높은 수치 → 카드/확인필요 대상 아님
        {
            "id": "care-018",
            "scenario": "OTHER 승인 항목만 포함 → 카드 0, needsReview 0",
            "request": {
                "examineeRef": "CARE-018", "sex": "F", "age": 51,
                "exams": [
                    {"date": "2026-11-20", "items": [
                        {"code": "CH215", "value": "6.8", "unit": "%"},
                        {"code": "TM701", "value": "4.2", "unit": "ng/mL"},
                        {"code": "EN801", "value": "5.5", "unit": "μIU/mL"},
                    ]},
                ],
            },
            "expected": {
                "cards": [],
                "ongoingCare": [],
                "needsReview": [],
                "trends": {},
                "judgmentMismatches": 0,
            },
        },
        # 19. 의사 판정 NORMAL_A 불일치 + 유질환 동시 포함
        {
            "id": "care-019",
            "scenario": "고시 질환의심+의사 NORMAL_A(제외)와 DISEASED(ongoingCare) 동시 포함",
            "request": {
                "examineeRef": "CARE-019", "sex": "M", "age": 57,
                "exams": [
                    {"date": "2026-11-20", "items": [
                        {"code": "CH231", "value": "255", "unit": "mg/dL", "judgment": "NORMAL_A"},
                        {"code": "BP111", "value": "138", "unit": "mmHg", "judgment": "DISEASED"},
                    ]},
                ],
            },
            "expected": {
                "cards": [],
                "ongoingCare": ["SYSTOLIC_BP"],
                "needsReview": [],
                "trends": {},
                "judgmentMismatches": 2,
                "mustNotContain": ["질환의심", "SUSPECT"],
            },
        },
        # 20. 1년차에 이상, 2년차 정상 회복, 3년차 다시 질환의심 (직전 대비 상승)
        {
            "id": "care-020",
            "scenario": "3년 변동(165 → 125 → 168): 직전(2025) 대비 +43 상승, HDL 36 감소",
            "request": {
                "examineeRef": "CARE-020", "sex": "M", "age": 47,
                "exams": [
                    {"date": "2026-11-20", "items": [
                        {"code": "CH234", "value": "168", "unit": "mg/dL"},
                        {"code": "CH232", "value": "36", "unit": "mg/dL"},
                    ]},
                    {"date": "2025-11-18", "items": [
                        {"code": "CH234", "value": "125", "unit": "mg/dL"},
                        {"code": "CH232", "value": "48", "unit": "mg/dL"},
                    ]},
                    {"date": "2024-11-15", "items": [
                        {"code": "CH234", "value": "165", "unit": "mg/dL"},
                        {"code": "CH232", "value": "45", "unit": "mg/dL"},
                    ]},
                ],
            },
            "expected": {
                "cards": [
                    {"departmentCode": "ENDO", "departmentName": "내분비내과",
                     "items": ["LDL_CHOLESTEROL", "HDL_CHOLESTEROL"]},
                ],
                "ongoingCare": [],
                "needsReview": [],
                "trends": {
                    "LDL_CHOLESTEROL": {"direction": "UP", "delta": 43, "points": 3},
                    "HDL_CHOLESTEROL": {"direction": "DOWN", "delta": -12, "points": 3},
                },
                "judgmentMismatches": 0,
            },
        },
    ]


def main() -> None:
    cases = build_cases()
    OUT_FILE.parent.mkdir(parents=True, exist_ok=True)
    OUT_FILE.write_text(json.dumps({"version": "care-cards-v1", "centerId": "demo-a", "cases": cases},
                                   ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"생성 완료: {len(cases)}개 시나리오 ({OUT_FILE.relative_to(EVAL_DIR.parent)})")


if __name__ == "__main__":
    main()
