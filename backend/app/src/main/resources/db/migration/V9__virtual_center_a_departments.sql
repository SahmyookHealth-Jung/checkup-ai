-- 가상 센터 A(demo-a, 새온길 검진센터 (가상)) 진료과 표 (ADR 0016 결정 12·18).
-- 전화번호와 예약 주소는 모두 가상 값(RFC 2606 .invalid 도메인)이다.
INSERT INTO center_department (center_id, code, name, phone, booking_url, description, display_order)
VALUES
    ('demo-a', 'CARDIO', '순환기내과', '02-0000-0101', 'https://example.invalid/demo-a/book/cardio', '혈압 및 심혈관 질환 진료', 10),
    ('demo-a', 'ENDO', '내분비내과', '02-0000-0102', 'https://example.invalid/demo-a/book/endo', '혈당·지질·대사 질환 진료', 20),
    ('demo-a', 'GI', '소화기내과', '02-0000-0103', 'https://example.invalid/demo-a/book/gi', '간 기능 및 소화기 질환 진료', 30),
    ('demo-a', 'NEPHRO', '신장내과', '02-0000-0104', 'https://example.invalid/demo-a/book/nephro', '신장 기능 및 요검사 이상 진료', 40),
    ('demo-a', 'PULMO', '호흡기내과', '02-0000-0105', 'https://example.invalid/demo-a/book/pulmo', '흉부 영상 및 호흡기 진료', 50),
    ('demo-a', 'HEMATO', '혈액내과', '02-0000-0106', 'https://example.invalid/demo-a/book/hemato', '빈혈 등 혈액 검사 이상 진료', 60),
    ('demo-a', 'OPHTH', '안과', '02-0000-0107', 'https://example.invalid/demo-a/book/ophth', '시력 및 안과 정밀 검사', 70),
    ('demo-a', 'ENT', '이비인후과', '02-0000-0108', 'https://example.invalid/demo-a/book/ent', '청력 및 이비인후과 정밀 검사', 80),
    ('demo-a', 'FM', '가정의학과', '02-0000-0100', 'https://example.invalid/demo-a/book/fm', '비만·종합 검진 사후 상담', 90);

INSERT INTO center_item_department (center_id, item_code, department_code)
VALUES
    ('demo-a', 'SYSTOLIC_BP', 'CARDIO'),
    ('demo-a', 'DIASTOLIC_BP', 'CARDIO'),
    ('demo-a', 'FASTING_GLUCOSE', 'ENDO'),
    ('demo-a', 'TOTAL_CHOLESTEROL', 'ENDO'),
    ('demo-a', 'HDL_CHOLESTEROL', 'ENDO'),
    ('demo-a', 'TRIGLYCERIDES', 'ENDO'),
    ('demo-a', 'LDL_CHOLESTEROL', 'ENDO'),
    ('demo-a', 'AST', 'GI'),
    ('demo-a', 'ALT', 'GI'),
    ('demo-a', 'GAMMA_GTP', 'GI'),
    ('demo-a', 'URINE_PROTEIN', 'NEPHRO'),
    ('demo-a', 'SERUM_CREATININE', 'NEPHRO'),
    ('demo-a', 'EGFR', 'NEPHRO'),
    ('demo-a', 'CHEST_XRAY', 'PULMO'),
    ('demo-a', 'HEMOGLOBIN', 'HEMATO'),
    ('demo-a', 'VISION_LEFT', 'OPHTH'),
    ('demo-a', 'VISION_RIGHT', 'OPHTH'),
    ('demo-a', 'HEARING_LEFT', 'ENT'),
    ('demo-a', 'HEARING_RIGHT', 'ENT'),
    ('demo-a', 'BMI', 'FM'),
    ('demo-a', 'WAIST_CIRCUMFERENCE', 'FM'),
    ('demo-a', 'DEFAULT', 'FM');
