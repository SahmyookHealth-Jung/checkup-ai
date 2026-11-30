-- 기능 3 2단계(진료 연계 카드): 센터별 진료과와 항목-진료과 매핑표 (ADR 0016 결정 4·5·18).
-- 센터마다 진료과 구성과 예약 경로가 다르므로 설정 테이블로 둔다.
CREATE TABLE center_department (
    center_id     VARCHAR(40)  NOT NULL REFERENCES center (id),
    code          VARCHAR(32)  NOT NULL,
    name          VARCHAR(100) NOT NULL,
    phone         VARCHAR(32),
    booking_url   VARCHAR(300),
    description   VARCHAR(200),
    display_order INTEGER      NOT NULL DEFAULT 0,
    PRIMARY KEY (center_id, code)
);

CREATE TABLE center_item_department (
    center_id       VARCHAR(40) NOT NULL,
    item_code       VARCHAR(40) NOT NULL, -- 표준 ItemCode 이름 또는 기본 fallback 'DEFAULT'
    department_code VARCHAR(32) NOT NULL,
    PRIMARY KEY (center_id, item_code),
    FOREIGN KEY (center_id, department_code) REFERENCES center_department (center_id, code)
);
