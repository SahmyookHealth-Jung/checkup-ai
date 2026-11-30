-- 기능 3 수검자 검진 SaaS: 센터 설정, API 키, 검사코드 매핑 (ADR 0016 결정 4·10·11).
-- 키 평문은 저장하지 않고 SHA-256 해시와 앞 10자만 둔다.
CREATE TABLE center (
    id               VARCHAR(40)    PRIMARY KEY,
    name             VARCHAR(100)   NOT NULL,
    brand_color      CHAR(7)        NOT NULL CHECK (brand_color ~ '^#[0-9A-Fa-f]{6}$'),
    language         VARCHAR(8)     NOT NULL DEFAULT 'ko',
    daily_budget_usd NUMERIC(10, 4) NOT NULL,
    created_at       TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE TABLE center_api_key (
    id          BIGSERIAL    PRIMARY KEY,
    center_id   VARCHAR(40)  NOT NULL REFERENCES center (id),
    key_hash    CHAR(64)     NOT NULL UNIQUE,
    key_prefix  VARCHAR(12)  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    revoked_at  TIMESTAMPTZ
);

CREATE INDEX idx_center_api_key_center_id ON center_api_key (center_id);

CREATE TABLE center_item_mapping (
    center_id    VARCHAR(40)   NOT NULL REFERENCES center (id),
    center_code  VARCHAR(32)   NOT NULL,
    center_name  VARCHAR(100)  NOT NULL,
    item_code    VARCHAR(40)   NOT NULL,
    unit         VARCHAR(32),
    status       VARCHAR(16)   NOT NULL CHECK (status IN ('APPROVED', 'PROPOSED')),
    approved_at  TIMESTAMPTZ,
    PRIMARY KEY (center_id, center_code),
    CHECK (status <> 'APPROVED' OR approved_at IS NOT NULL)
);
