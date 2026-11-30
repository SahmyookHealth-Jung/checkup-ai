-- 가상 센터 A 초기 데이터 (ADR 0016 결정 12). 이름과 코드는 모두 지어낸 것이다.
-- 키는 여기에 넣지 않고 ./gradlew :app:issueCenterKey --args="demo-a" 로 발급한다.
INSERT INTO center (id, name, brand_color, language, daily_budget_usd)
VALUES ('demo-a', '새온길 검진센터 (가상)', '#2F6F62', 'ko', 0.50);

-- 31행: 승인(APPROVED) 30행(표준 23 + OTHER 7), 후보(PROPOSED) 1행(CH216: 승인 전 매핑 무시 시험용)
INSERT INTO center_item_mapping (center_id, center_code, center_name, item_code, unit, status, approved_at)
VALUES
    ('demo-a', 'BM101', '신장', 'HEIGHT', 'cm', 'APPROVED', now()),
    ('demo-a', 'BM102', '체중', 'WEIGHT', 'kg', 'APPROVED', now()),
    ('demo-a', 'BM103', '허리둘레', 'WAIST_CIRCUMFERENCE', 'cm', 'APPROVED', now()),
    ('demo-a', 'BM104', '체질량지수', 'BMI', 'kg/m²', 'APPROVED', now()),
    ('demo-a', 'BP111', '수축기혈압', 'SYSTOLIC_BP', 'mmHg', 'APPROVED', now()),
    ('demo-a', 'BP112', '이완기혈압', 'DIASTOLIC_BP', 'mmHg', 'APPROVED', now()),
    ('demo-a', 'EY121', '시력(좌)', 'VISION_LEFT', NULL, 'APPROVED', now()),
    ('demo-a', 'EY122', '시력(우)', 'VISION_RIGHT', NULL, 'APPROVED', now()),
    ('demo-a', 'EA131', '청력(좌)', 'HEARING_LEFT', NULL, 'APPROVED', now()),
    ('demo-a', 'EA132', '청력(우)', 'HEARING_RIGHT', NULL, 'APPROVED', now()),
    ('demo-a', 'UR402', '요단백', 'URINE_PROTEIN', NULL, 'APPROVED', now()),
    ('demo-a', 'HE305', '혈색소', 'HEMOGLOBIN', 'g/dL', 'APPROVED', now()),
    ('demo-a', 'CH214', '공복혈당', 'FASTING_GLUCOSE', 'mg/dL', 'APPROVED', now()),
    ('demo-a', 'CH231', '총콜레스테롤', 'TOTAL_CHOLESTEROL', 'mg/dL', 'APPROVED', now()),
    ('demo-a', 'CH232', 'HDL콜레스테롤', 'HDL_CHOLESTEROL', 'mg/dL', 'APPROVED', now()),
    ('demo-a', 'CH233', '중성지방', 'TRIGLYCERIDES', 'mg/dL', 'APPROVED', now()),
    ('demo-a', 'CH234', 'LDL콜레스테롤', 'LDL_CHOLESTEROL', 'mg/dL', 'APPROVED', now()),
    ('demo-a', 'CH251', '크레아티닌', 'SERUM_CREATININE', 'mg/dL', 'APPROVED', now()),
    ('demo-a', 'CH252', '신사구체여과율', 'EGFR', 'mL/min/1.73m²', 'APPROVED', now()),
    ('demo-a', 'CH261', 'AST', 'AST', 'U/L', 'APPROVED', now()),
    ('demo-a', 'CH262', 'ALT', 'ALT', 'U/L', 'APPROVED', now()),
    ('demo-a', 'CH263', '감마지티피', 'GAMMA_GTP', 'U/L', 'APPROVED', now()),
    ('demo-a', 'RA501', '흉부방사선', 'CHEST_XRAY', NULL, 'APPROVED', now()),
    ('demo-a', 'CH241', '알부민', 'OTHER', 'g/dL', 'APPROVED', now()),
    ('demo-a', 'CH242', '총빌리루빈', 'OTHER', 'mg/dL', 'APPROVED', now()),
    ('demo-a', 'CH271', '요산', 'OTHER', 'mg/dL', 'APPROVED', now()),
    ('demo-a', 'CH281', '고감도CRP', 'OTHER', 'mg/L', 'APPROVED', now()),
    ('demo-a', 'CH215', '당화혈색소', 'OTHER', '%', 'APPROVED', now()),
    ('demo-a', 'TM701', '암태아성항원', 'OTHER', 'ng/mL', 'APPROVED', now()),
    ('demo-a', 'EN801', '갑상선자극호르몬', 'OTHER', 'μIU/mL', 'APPROVED', now()),
    ('demo-a', 'CH216', '식후2시간혈당', 'FASTING_GLUCOSE', 'mg/dL', 'PROPOSED', NULL);
