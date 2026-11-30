-- 기능 3 3단계(준비 코치): 센터 간호사 상담 전화, 검사별 준비 규칙, 센터 준비 안내문 (ADR 0016 결정 4·5·19~22).
ALTER TABLE center
    ADD COLUMN nurse_phone VARCHAR(32);

CREATE TABLE center_prep_rule (
    id              BIGSERIAL    PRIMARY KEY,
    center_id       VARCHAR(40)  NOT NULL REFERENCES center (id),
    exam_code       VARCHAR(32)  NOT NULL,
    exam_name       VARCHAR(100) NOT NULL,
    rule_group      VARCHAR(32)  NOT NULL,
    offset_hours    INTEGER      NOT NULL,
    title           VARCHAR(120) NOT NULL,
    instruction     TEXT         NOT NULL,
    category        VARCHAR(24)  NOT NULL CHECK (category IN ('DIET', 'FASTING', 'BOWEL_PREP', 'MEDICATION_NOTICE', 'LOGISTICS', 'POST_EXAM')),
    merge_strategy  VARCHAR(16)  NOT NULL CHECK (merge_strategy IN ('EARLIEST', 'KEEP')),
    source_citation VARCHAR(200) NOT NULL
);

CREATE INDEX idx_center_prep_rule_center_exam ON center_prep_rule (center_id, exam_code);

CREATE TABLE center_prep_guide (
    id              BIGSERIAL    PRIMARY KEY,
    center_id       VARCHAR(40)  NOT NULL REFERENCES center (id),
    guide_key       VARCHAR(64)  NOT NULL,
    title           VARCHAR(120) NOT NULL,
    exam_codes      VARCHAR(200),
    content         TEXT         NOT NULL,
    source_citation VARCHAR(200) NOT NULL,
    UNIQUE (center_id, guide_key)
);

CREATE INDEX idx_center_prep_guide_center ON center_prep_guide (center_id);
