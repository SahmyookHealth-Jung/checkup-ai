-- 준비 규칙·안내문 출처 표시 정정 (ADR 0016 결정 27, 지시서 008, 가드레일 원칙 6).
-- 2026-12-01 조사에서 원문으로 확인한 것은 진정 내시경 당일 운전 금지뿐이다.
-- 나머지는 문구·제목·수치를 그대로 두고 출처 칸만 사실대로 표시한다.
-- '(가상)'이 들어 있는 출처는 각 가상 센터가 스스로 정한 운영 기준(도착·주차·예약 등)이므로 그대로 둔다.

-- S1: 확인된 공식 출처 (진정 내시경 당일 운전 금지 규칙)
UPDATE center_prep_rule
SET source_citation = '식품의약품안전처 웹진 「수면마취 후 운전은 삼가주세요!」(2024-08)'
WHERE rule_group = 'SEDATION_DRIVE';

-- S2: 확인된 부분(운전·귀가)과 미확인 부분이 함께 있는 수면 내시경 안내문
UPDATE center_prep_guide
SET source_citation = '운전·귀가: 식품의약품안전처 웹진 「수면마취 후 운전은 삼가주세요!」(2024-08) / 그 밖: 가상 센터 운영 기준(공개 출처 미확인)'
WHERE (center_id = 'demo-a' AND guide_key = 'sedation-precautions')
   OR (center_id = 'demo-b' AND guide_key = 'sleep-scope');

-- S3: 위 두 경우에 들지 않고 '(가상)'이 없는 나머지 준비 규칙
UPDATE center_prep_rule
SET source_citation = '가상 센터 운영 기준(공개 출처 미확인, 2026-12-01 조사)'
WHERE rule_group <> 'SEDATION_DRIVE'
  AND source_citation NOT LIKE '%(가상)%';

-- S3: 위 두 경우에 들지 않고 '(가상)'이 없는 나머지 준비 안내문
UPDATE center_prep_guide
SET source_citation = '가상 센터 운영 기준(공개 출처 미확인, 2026-12-01 조사)'
WHERE NOT ((center_id = 'demo-a' AND guide_key = 'sedation-precautions')
        OR (center_id = 'demo-b' AND guide_key = 'sleep-scope'))
  AND source_citation NOT LIKE '%(가상)%';
