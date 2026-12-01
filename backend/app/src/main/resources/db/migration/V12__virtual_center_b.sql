-- 가상 센터 B(demo-b, 바름들 건강검진센터 (가상)) 초기 데이터 (ADR 0016 결정 12·23·24, 지시서 007).
-- 이 센터는 가상 센터이며, 이름·코드·전화번호·주소는 모두 지어낸 값(RFC 2606 .invalid 도메인)이다.
-- 의학 내용의 출처는 V11(가상 센터 A)과 같다 (가드레일 원칙 6).
-- 키는 여기에 넣지 않고 ./gradlew :app:issueCenterKey --args="demo-b" 로 발급한다.

-- B-1. center (1행)
INSERT INTO center (id, name, brand_color, language, daily_budget_usd, nurse_phone)
VALUES ('demo-b', '바름들 건강검진센터 (가상)', '#3D5A99', 'ko', 0.30, '02-0000-0299');

-- B-2. center_item_mapping (28행: 승인 27 [표준 23 + OTHER 4], 후보 1)
INSERT INTO center_item_mapping (center_id, center_code, center_name, item_code, unit, status, approved_at)
VALUES
    ('demo-b', 'ht', '키', 'HEIGHT', 'cm', 'APPROVED', now()),
    ('demo-b', 'wt', '몸무게', 'WEIGHT', 'kg', 'APPROVED', now()),
    ('demo-b', 'waist', '허리둘레', 'WAIST_CIRCUMFERENCE', 'cm', 'APPROVED', now()),
    ('demo-b', 'bmi', '체질량지수(BMI)', 'BMI', 'kg/m²', 'APPROVED', now()),
    ('demo-b', 'bp_sys', '혈압(수축기)', 'SYSTOLIC_BP', 'mmHg', 'APPROVED', now()),
    ('demo-b', 'bp_dia', '혈압(이완기)', 'DIASTOLIC_BP', 'mmHg', 'APPROVED', now()),
    ('demo-b', 'va_l', '나안시력 좌', 'VISION_LEFT', NULL, 'APPROVED', now()),
    ('demo-b', 'va_r', '나안시력 우', 'VISION_RIGHT', NULL, 'APPROVED', now()),
    ('demo-b', 'hear_l', '청력 좌', 'HEARING_LEFT', NULL, 'APPROVED', now()),
    ('demo-b', 'hear_r', '청력 우', 'HEARING_RIGHT', NULL, 'APPROVED', now()),
    ('demo-b', 'u_prot', '요단백', 'URINE_PROTEIN', NULL, 'APPROVED', now()),
    ('demo-b', 'hb', '혈색소(헤모글로빈)', 'HEMOGLOBIN', 'g/dL', 'APPROVED', now()),
    ('demo-b', 'glu_f', '공복 혈당', 'FASTING_GLUCOSE', 'mg/dL', 'APPROVED', now()),
    ('demo-b', 'chol_t', '총콜레스테롤', 'TOTAL_CHOLESTEROL', 'mg/dL', 'APPROVED', now()),
    ('demo-b', 'chol_hdl', 'HDL 콜레스테롤', 'HDL_CHOLESTEROL', 'mg/dL', 'APPROVED', now()),
    ('demo-b', 'tg', '트리글리세라이드', 'TRIGLYCERIDES', 'mg/dL', 'APPROVED', now()),
    ('demo-b', 'chol_ldl', 'LDL 콜레스테롤', 'LDL_CHOLESTEROL', 'mg/dL', 'APPROVED', now()),
    ('demo-b', 'cre', '혈청 크레아티닌', 'SERUM_CREATININE', 'mg/dL', 'APPROVED', now()),
    ('demo-b', 'egfr', '추정 사구체여과율', 'EGFR', 'mL/min/1.73m²', 'APPROVED', now()),
    ('demo-b', 'ast', 'AST(SGOT)', 'AST', 'U/L', 'APPROVED', now()),
    ('demo-b', 'alt', 'ALT(SGPT)', 'ALT', 'U/L', 'APPROVED', now()),
    ('demo-b', 'ggt', '감마-GT', 'GAMMA_GTP', 'U/L', 'APPROVED', now()),
    ('demo-b', 'cxr', '흉부 X선', 'CHEST_XRAY', NULL, 'APPROVED', now()),
    ('demo-b', 'alb', '알부민', 'OTHER', 'g/dL', 'APPROVED', now()),
    ('demo-b', 'ua', '요산', 'OTHER', 'mg/dL', 'APPROVED', now()),
    ('demo-b', 'a1c', '당화혈색소', 'OTHER', '%', 'APPROVED', now()),
    ('demo-b', 'tsh', '갑상선자극호르몬', 'OTHER', 'μIU/mL', 'APPROVED', now()),
    ('demo-b', 'glu_pp', '식후 혈당', 'FASTING_GLUCOSE', 'mg/dL', 'PROPOSED', NULL);

-- B-3. center_department (6행)
INSERT INTO center_department (center_id, code, name, phone, booking_url, description, display_order)
VALUES
    ('demo-b', 'IM', '내과', '02-0000-0201', 'https://example.invalid/demo-b/book/im', '혈압·혈당·지질·간 기능 진료', 10),
    ('demo-b', 'KIDNEY', '신장내과', '02-0000-0202', 'https://example.invalid/demo-b/book/kidney', '신장 기능과 소변 검사 이상 진료', 20),
    ('demo-b', 'CHEST', '호흡기내과', '02-0000-0203', 'https://example.invalid/demo-b/book/chest', '흉부 영상 이상 진료', 30),
    ('demo-b', 'EYE', '안과', '02-0000-0204', 'https://example.invalid/demo-b/book/eye', '시력 정밀 검사', 40),
    ('demo-b', 'EAR', '이비인후과', '02-0000-0205', 'https://example.invalid/demo-b/book/ear', '청력 정밀 검사', 50),
    ('demo-b', 'FAMILY', '가정의학과', '02-0000-0200', 'https://example.invalid/demo-b/book/family', '비만·빈혈과 검진 뒤 종합 상담', 60);

-- B-4. center_item_department (22행)
INSERT INTO center_item_department (center_id, item_code, department_code)
VALUES
    ('demo-b', 'SYSTOLIC_BP', 'IM'),
    ('demo-b', 'DIASTOLIC_BP', 'IM'),
    ('demo-b', 'FASTING_GLUCOSE', 'IM'),
    ('demo-b', 'TOTAL_CHOLESTEROL', 'IM'),
    ('demo-b', 'HDL_CHOLESTEROL', 'IM'),
    ('demo-b', 'TRIGLYCERIDES', 'IM'),
    ('demo-b', 'LDL_CHOLESTEROL', 'IM'),
    ('demo-b', 'AST', 'IM'),
    ('demo-b', 'ALT', 'IM'),
    ('demo-b', 'GAMMA_GTP', 'IM'),
    ('demo-b', 'URINE_PROTEIN', 'KIDNEY'),
    ('demo-b', 'SERUM_CREATININE', 'KIDNEY'),
    ('demo-b', 'EGFR', 'KIDNEY'),
    ('demo-b', 'CHEST_XRAY', 'CHEST'),
    ('demo-b', 'VISION_LEFT', 'EYE'),
    ('demo-b', 'VISION_RIGHT', 'EYE'),
    ('demo-b', 'HEARING_LEFT', 'EAR'),
    ('demo-b', 'HEARING_RIGHT', 'EAR'),
    ('demo-b', 'HEMOGLOBIN', 'FAMILY'),
    ('demo-b', 'BMI', 'FAMILY'),
    ('demo-b', 'WAIST_CIRCUMFERENCE', 'FAMILY'),
    ('demo-b', 'DEFAULT', 'FAMILY');

-- B-5. center_prep_rule (38행)
INSERT INTO center_prep_rule
    (center_id, exam_code, exam_name, rule_group, offset_hours, title, instruction, category, merge_strategy, source_citation)
VALUES
    -- 일반건강검진(채혈) (5행)
    ('demo-b', 'chk_basic', '일반건강검진(채혈)', 'MEDICATION_CHECK', -168, '드시는 약 미리 확인',
     '혈압약·당뇨약·항혈전제처럼 평소 드시는 약은 스스로 끊지 마시고, 검진 1주 전까지 처방받은 의사나 센터 간호사 상담실(02-0000-0299)에 물어보세요.',
     'MEDICATION_NOTICE', 'EARLIEST', '국민건강보험공단 일반건강검진 수검자 안내'),
    ('demo-b', 'chk_basic', '일반건강검진(채혈)', 'DAY_BEFORE_CHECK', -24, '예약 확인 문자 확인',
     '검진 하루 전입니다. 센터가 보낸 예약 확인 문자에서 날짜, 시간, 검사 항목을 확인해 주세요.',
     'LOGISTICS', 'EARLIEST', '바름들 건강검진센터(가상) 이용 안내'),
    ('demo-b', 'chk_basic', '일반건강검진(채혈)', 'FASTING_FOOD', -8, '음식 끊기',
     '이 시각부터는 음식, 커피, 우유, 주스, 사탕, 껌, 술, 담배를 모두 멈추세요. 대장내시경은 맑은 물만 드실 수 있습니다.',
     'FASTING', 'EARLIEST', '국민건강보험공단 일반건강검진 수검자 안내'),
    ('demo-b', 'chk_basic', '일반건강검진(채혈)', 'FASTING_WATER', -2, '물도 멈추기',
     '검사 2시간 전부터는 물도 드시지 마세요.',
     'FASTING', 'EARLIEST', '국민건강보험공단 일반건강검진 수검자 안내'),
    ('demo-b', 'chk_basic', '일반건강검진(채혈)', 'ARRIVAL', 0, '20분 일찍 도착',
     '신분증을 챙겨 예약 시간 20분 전까지 2층 접수대로 오세요.',
     'LOGISTICS', 'EARLIEST', '바름들 건강검진센터(가상) 이용 안내'),

    -- 복부 초음파 (3행)
    ('demo-b', 'us_abdomen', '복부 초음파', 'DAY_BEFORE_CHECK', -24, '예약 확인 문자 확인',
     '검진 하루 전입니다. 센터가 보낸 예약 확인 문자에서 날짜, 시간, 검사 항목을 확인해 주세요.',
     'LOGISTICS', 'EARLIEST', '바름들 건강검진센터(가상) 이용 안내'),
    ('demo-b', 'us_abdomen', '복부 초음파', 'FASTING_FOOD', -8, '음식 끊기',
     '이 시각부터는 음식, 커피, 우유, 주스, 사탕, 껌, 술, 담배를 모두 멈추세요. 대장내시경은 맑은 물만 드실 수 있습니다.',
     'FASTING', 'EARLIEST', '대한영상의학회 복부 초음파 검사 안내'),
    ('demo-b', 'us_abdomen', '복부 초음파', 'FASTING_WATER', -2, '물도 멈추기',
     '검사 2시간 전부터는 물도 드시지 마세요.',
     'FASTING', 'EARLIEST', '대한영상의학회 복부 초음파 검사 안내'),

    -- 위내시경 (5행)
    ('demo-b', 'gastro', '위내시경', 'MEDICATION_CHECK', -168, '드시는 약 미리 확인',
     '혈압약·당뇨약·항혈전제처럼 평소 드시는 약은 스스로 끊지 마시고, 검진 1주 전까지 처방받은 의사나 센터 간호사 상담실(02-0000-0299)에 물어보세요.',
     'MEDICATION_NOTICE', 'EARLIEST', '대한소화기내시경학회 상부위장관 내시경 안내'),
    ('demo-b', 'gastro', '위내시경', 'DAY_BEFORE_CHECK', -24, '예약 확인 문자 확인',
     '검진 하루 전입니다. 센터가 보낸 예약 확인 문자에서 날짜, 시간, 검사 항목을 확인해 주세요.',
     'LOGISTICS', 'EARLIEST', '바름들 건강검진센터(가상) 이용 안내'),
    ('demo-b', 'gastro', '위내시경', 'FASTING_FOOD', -8, '음식 끊기',
     '이 시각부터는 음식, 커피, 우유, 주스, 사탕, 껌, 술, 담배를 모두 멈추세요. 대장내시경은 맑은 물만 드실 수 있습니다.',
     'FASTING', 'EARLIEST', '대한소화기내시경학회 상부위장관 내시경 안내'),
    ('demo-b', 'gastro', '위내시경', 'FASTING_WATER', -2, '물도 멈추기',
     '검사 2시간 전부터는 물도 드시지 마세요.',
     'FASTING', 'EARLIEST', '대한소화기내시경학회 상부위장관 내시경 안내'),
    ('demo-b', 'gastro', '위내시경', 'ARRIVAL', 0, '20분 일찍 도착',
     '신분증을 챙겨 예약 시간 20분 전까지 2층 접수대로 오세요.',
     'LOGISTICS', 'EARLIEST', '바름들 건강검진센터(가상) 이용 안내'),

    -- 수면 위내시경 (6행)
    ('demo-b', 'gastro_sleep', '수면 위내시경', 'MEDICATION_CHECK', -168, '드시는 약 미리 확인',
     '혈압약·당뇨약·항혈전제처럼 평소 드시는 약은 스스로 끊지 마시고, 검진 1주 전까지 처방받은 의사나 센터 간호사 상담실(02-0000-0299)에 물어보세요.',
     'MEDICATION_NOTICE', 'EARLIEST', '대한소화기내시경학회 진정 내시경 안내'),
    ('demo-b', 'gastro_sleep', '수면 위내시경', 'DAY_BEFORE_CHECK', -24, '예약 확인 문자 확인',
     '검진 하루 전입니다. 센터가 보낸 예약 확인 문자에서 날짜, 시간, 검사 항목을 확인해 주세요.',
     'LOGISTICS', 'EARLIEST', '바름들 건강검진센터(가상) 이용 안내'),
    ('demo-b', 'gastro_sleep', '수면 위내시경', 'FASTING_FOOD', -8, '음식 끊기',
     '이 시각부터는 음식, 커피, 우유, 주스, 사탕, 껌, 술, 담배를 모두 멈추세요. 대장내시경은 맑은 물만 드실 수 있습니다.',
     'FASTING', 'EARLIEST', '대한소화기내시경학회 진정 내시경 안내'),
    ('demo-b', 'gastro_sleep', '수면 위내시경', 'FASTING_WATER', -2, '물도 멈추기',
     '검사 2시간 전부터는 물도 드시지 마세요.',
     'FASTING', 'EARLIEST', '대한소화기내시경학회 진정 내시경 안내'),
    ('demo-b', 'gastro_sleep', '수면 위내시경', 'ARRIVAL', 0, '20분 일찍 도착',
     '신분증을 챙겨 예약 시간 20분 전까지 2층 접수대로 오세요.',
     'LOGISTICS', 'EARLIEST', '바름들 건강검진센터(가상) 이용 안내'),
    ('demo-b', 'gastro_sleep', '수면 위내시경', 'SEDATION_DRIVE', 0, '운전하지 않기, 보호자와 귀가',
     '수면 내시경을 받은 날에는 직접 운전하지 마시고 대중교통을 이용하거나 보호자와 함께 돌아가세요.',
     'POST_EXAM', 'EARLIEST', '대한소화기내시경학회 진정 내시경 안내'),

    -- 대장내시경 (8행)
    ('demo-b', 'colon', '대장내시경', 'MEDICATION_CHECK', -168, '드시는 약 미리 확인',
     '혈압약·당뇨약·항혈전제처럼 평소 드시는 약은 스스로 끊지 마시고, 검진 1주 전까지 처방받은 의사나 센터 간호사 상담실(02-0000-0299)에 물어보세요.',
     'MEDICATION_NOTICE', 'EARLIEST', '대한소화기내시경학회 대장내시경 장정결 가이드라인'),
    ('demo-b', 'colon', '대장내시경', 'LOW_RESIDUE_DIET', -72, '식단 조절 시작 (3일 전)',
     '검사 3일 전부터 씨 있는 과일, 잡곡·현미, 깨, 해조류, 나물과 질긴 채소는 드시지 말고 흰밥·두부·달걀·부드러운 살코기 위주로 드세요.',
     'DIET', 'EARLIEST', '대한소화기내시경학회 대장내시경 장정결 가이드라인'),
    ('demo-b', 'colon', '대장내시경', 'DAY_BEFORE_CHECK', -24, '예약 확인 문자 확인',
     '검진 하루 전입니다. 센터가 보낸 예약 확인 문자에서 날짜, 시간, 검사 항목을 확인해 주세요.',
     'LOGISTICS', 'EARLIEST', '바름들 건강검진센터(가상) 이용 안내'),
    ('demo-b', 'colon', '대장내시경', 'FASTING_FOOD', -12, '음식 끊기',
     '이 시각부터는 음식, 커피, 우유, 주스, 사탕, 껌, 술, 담배를 모두 멈추세요. 대장내시경은 맑은 물만 드실 수 있습니다.',
     'FASTING', 'EARLIEST', '대한소화기내시경학회 대장내시경 장정결 가이드라인'),
    ('demo-b', 'colon', '대장내시경', 'BOWEL_PREP_1', -12, '장정결제(장 세척약) 1차',
     '받으신 장정결제 1차분을 안내받은 양대로 타서 1시간 동안 천천히 나누어 마시고, 맑은 물을 500mL~1L 더 드세요.',
     'BOWEL_PREP', 'KEEP', '대한소화기내시경학회 대장내시경 장정결 가이드라인'),
    ('demo-b', 'colon', '대장내시경', 'BOWEL_PREP_2', -4, '장정결제(장 세척약) 2차',
     '검사 4시간 전에 2차분을 마시고, 맑은 물은 검사 2시간 전까지만 드세요.',
     'BOWEL_PREP', 'KEEP', '대한소화기내시경학회 대장내시경 장정결 가이드라인'),
    ('demo-b', 'colon', '대장내시경', 'FASTING_WATER', -2, '물도 멈추기',
     '검사 2시간 전부터는 물도 드시지 마세요.',
     'FASTING', 'EARLIEST', '대한소화기내시경학회 대장내시경 장정결 가이드라인'),
    ('demo-b', 'colon', '대장내시경', 'ARRIVAL', 0, '20분 일찍 도착',
     '신분증을 챙겨 예약 시간 20분 전까지 2층 접수대로 오세요.',
     'LOGISTICS', 'EARLIEST', '바름들 건강검진센터(가상) 이용 안내'),

    -- 수면 대장내시경 (9행)
    ('demo-b', 'colon_sleep', '수면 대장내시경', 'MEDICATION_CHECK', -168, '드시는 약 미리 확인',
     '혈압약·당뇨약·항혈전제처럼 평소 드시는 약은 스스로 끊지 마시고, 검진 1주 전까지 처방받은 의사나 센터 간호사 상담실(02-0000-0299)에 물어보세요.',
     'MEDICATION_NOTICE', 'EARLIEST', '대한소화기내시경학회 대장내시경 장정결 가이드라인'),
    ('demo-b', 'colon_sleep', '수면 대장내시경', 'LOW_RESIDUE_DIET', -72, '식단 조절 시작 (3일 전)',
     '검사 3일 전부터 씨 있는 과일, 잡곡·현미, 깨, 해조류, 나물과 질긴 채소는 드시지 말고 흰밥·두부·달걀·부드러운 살코기 위주로 드세요.',
     'DIET', 'EARLIEST', '대한소화기내시경학회 대장내시경 장정결 가이드라인'),
    ('demo-b', 'colon_sleep', '수면 대장내시경', 'DAY_BEFORE_CHECK', -24, '예약 확인 문자 확인',
     '검진 하루 전입니다. 센터가 보낸 예약 확인 문자에서 날짜, 시간, 검사 항목을 확인해 주세요.',
     'LOGISTICS', 'EARLIEST', '바름들 건강검진센터(가상) 이용 안내'),
    ('demo-b', 'colon_sleep', '수면 대장내시경', 'FASTING_FOOD', -12, '음식 끊기',
     '이 시각부터는 음식, 커피, 우유, 주스, 사탕, 껌, 술, 담배를 모두 멈추세요. 대장내시경은 맑은 물만 드실 수 있습니다.',
     'FASTING', 'EARLIEST', '대한소화기내시경학회 대장내시경 장정결 가이드라인'),
    ('demo-b', 'colon_sleep', '수면 대장내시경', 'BOWEL_PREP_1', -12, '장정결제(장 세척약) 1차',
     '받으신 장정결제 1차분을 안내받은 양대로 타서 1시간 동안 천천히 나누어 마시고, 맑은 물을 500mL~1L 더 드세요.',
     'BOWEL_PREP', 'KEEP', '대한소화기내시경학회 대장내시경 장정결 가이드라인'),
    ('demo-b', 'colon_sleep', '수면 대장내시경', 'BOWEL_PREP_2', -4, '장정결제(장 세척약) 2차',
     '검사 4시간 전에 2차분을 마시고, 맑은 물은 검사 2시간 전까지만 드세요.',
     'BOWEL_PREP', 'KEEP', '대한소화기내시경학회 대장내시경 장정결 가이드라인'),
    ('demo-b', 'colon_sleep', '수면 대장내시경', 'FASTING_WATER', -2, '물도 멈추기',
     '검사 2시간 전부터는 물도 드시지 마세요.',
     'FASTING', 'EARLIEST', '대한소화기내시경학회 대장내시경 장정결 가이드라인'),
    ('demo-b', 'colon_sleep', '수면 대장내시경', 'ARRIVAL', 0, '20분 일찍 도착',
     '신분증을 챙겨 예약 시간 20분 전까지 2층 접수대로 오세요.',
     'LOGISTICS', 'EARLIEST', '바름들 건강검진센터(가상) 이용 안내'),
    ('demo-b', 'colon_sleep', '수면 대장내시경', 'SEDATION_DRIVE', 0, '운전하지 않기, 보호자와 귀가',
     '수면 내시경을 받은 날에는 직접 운전하지 마시고 대중교통을 이용하거나 보호자와 함께 돌아가세요.',
     'POST_EXAM', 'EARLIEST', '대한소화기내시경학회 진정 내시경 안내'),

    -- 유방촬영 (2행)
    ('demo-b', 'mammo', '유방촬영', 'DAY_BEFORE_CHECK', -24, '예약 확인 문자 확인',
     '검진 하루 전입니다. 센터가 보낸 예약 확인 문자에서 날짜, 시간, 검사 항목을 확인해 주세요.',
     'LOGISTICS', 'EARLIEST', '바름들 건강검진센터(가상) 이용 안내'),
    ('demo-b', 'mammo', '유방촬영', 'CLOTHING_PREP', 0, '데오드란트·로션 바르지 않기',
     '유방촬영 날에는 겨드랑이와 가슴에 데오드란트, 바디로션, 파우더를 바르지 마세요.',
     'LOGISTICS', 'KEEP', '국립암센터 유방암 검진 안내');

-- B-6. center_prep_guide (9행)
INSERT INTO center_prep_guide (center_id, guide_key, title, exam_codes, content, source_citation)
VALUES
    ('demo-b', 'meal-before-test', '검사 전 금식, 물, 커피, 담배', 'chk_basic,us_abdomen,gastro,gastro_sleep',
     '일반검진 채혈, 복부 초음파, 위내시경을 받으시는 분은 검사 8시간 전부터 음식과 음료를 드시지 마세요. 블랙커피, 우유, 주스, 사탕, 껌도 포함됩니다. 술과 담배도 이때부터 멈춥니다. 맑은 물은 검사 2시간 전까지만 조금 드실 수 있고, 그 뒤로는 물도 드시면 안 됩니다. 양치는 물을 삼키지 않게 조심하면 하셔도 됩니다.',
     '국민건강보험공단 일반건강검진 수검자 안내'),
    ('demo-b', 'colon-food', '대장내시경 전 식사', 'colon,colon_sleep',
     '검사 3일 전부터 씨가 있는 과일(수박, 참외, 키위, 포도, 딸기), 잡곡밥과 현미, 깨, 김·미역·다시마 같은 해조류, 나물, 질긴 채소, 버섯, 견과류는 드시지 마세요. 흰밥, 흰죽, 두부, 달걀, 맑은 국, 생선이나 닭가슴살처럼 부드러운 살코기는 괜찮습니다. 검사 전날 저녁은 흰죽으로 가볍게 드시고, 검사 12시간 전부터는 음식을 드시지 않습니다.',
     '대한소화기내시경학회 대장내시경 장정결 가이드라인'),
    ('demo-b', 'colon-laxative', '장정결제(장 세척약) 마시는 법', 'colon,colon_sleep',
     '장정결제(장 세척약)는 두 번에 나누어 마십니다. 1차는 검사 12시간 전, 2차는 검사 4시간 전입니다. 시원한 물에 안내받은 양만큼 타서 10~15분 간격으로 조금씩 나누어 마시면 메스꺼움이 덜합니다. 한 번 마신 뒤에는 맑은 물을 500mL에서 1L 더 드셔야 장이 깨끗해집니다. 검사 2시간 전부터는 물도 멈춥니다. 토하거나 배가 계속 심하게 아프면 그만 마시고 간호사 상담실(02-0000-0299)로 전화해 주세요.',
     '대한소화기내시경학회 대장내시경 장정결 가이드라인'),
    ('demo-b', 'sleep-scope', '수면 내시경 날 주의할 점', 'gastro_sleep,colon_sleep',
     '수면(진정) 내시경을 받은 날에는 약 기운으로 판단과 반응이 느려질 수 있어 직접 운전하시면 안 됩니다. 대중교통을 이용하시거나 보호자와 함께 돌아가세요. 그날은 기계 조작, 위험한 작업, 중요한 계약이나 결정도 피하세요. 매니큐어나 젤네일은 산소포화도 측정을 방해할 수 있으니 검지 손톱 하나 이상은 지우고 오세요.',
     '대한소화기내시경학회 진정 내시경 안내'),
    ('demo-b', 'women-check', '생리 중이거나 임신 가능성이 있을 때', 'chk_basic,mammo,gastro_sleep,colon_sleep',
     '생리 중에는 소변검사와 자궁경부암 검사 결과가 정확하지 않을 수 있어, 생리가 끝나고 5~7일 뒤에 그 항목만 따로 받으실 수 있습니다. 임신 중이거나 임신 가능성이 있으면 흉부 X선, 유방촬영 같은 방사선 검사와 수면 내시경을 받지 못할 수 있으니 접수할 때 꼭 말씀해 주세요.',
     '국민건강보험공단 건강검진 안내'),
    ('demo-b', 'breast-xray', '유방촬영 준비', 'mammo',
     '유방촬영 날에는 겨드랑이와 가슴에 데오드란트, 바디로션, 파우더를 바르지 마세요. 사진에 석회처럼 보여 다시 찍어야 할 수 있습니다. 위아래가 나뉜 옷을 입고 오시면 편합니다.',
     '대한영상의학회·국립암센터 검진 안내'),
    ('demo-b', 'visit-info', '오시는 날 준비물과 주차', NULL,
     '검진 날 신분증(주민등록증, 운전면허증, 모바일 신분증)을 꼭 챙겨 예약 시간 20분 전까지 바름들 건강검진센터 2층 접수대로 오세요. 시력검사가 있으니 안경이나 렌즈 보관통을 가져오세요. 센터 건물에는 수검자 주차장이 없습니다. 가까운 공영주차장이나 대중교통을 이용해 주세요.',
     '바름들 건강검진센터(가상) 이용 안내'),
    ('demo-b', 'my-medicine', '평소 드시는 약', NULL,
     '혈압약, 당뇨약, 항혈전제(아스피린, 와파린 등), 영양제처럼 평소 드시는 약을 끊을지, 언제 드실지는 사람마다 다릅니다. 스스로 정하지 마시고 검진 1주 전까지 처방받은 의사나 바름들 건강검진센터 간호사 상담실(02-0000-0299)에 물어보세요.',
     '바름들 건강검진센터(가상) 안전 지침'),
    ('demo-b', 'booking-change', '예약 바꾸기와 취소', NULL,
     '예약 날짜나 검사 항목을 바꾸려면 검진 2일 전까지 예약실(02-0000-0200)로 연락해 주세요. 장정결제를 이미 받으셨다면 날짜를 바꿀 때 새 복용 시간을 다시 안내받으세요.',
     '바름들 건강검진센터(가상) 이용 안내');
