-- 기능 3 1단계: LLM 호출 기록에 센터 ID 추가 (ADR 0016 결정 4, 지시서 002 4절).
-- 기록 테이블이라 FK는 걸지 않는다. 센터 없이 부른 호출(PDF 경로, 평가 API, 통계)은 NULL이다.
ALTER TABLE llm_call_log
    ADD COLUMN center_id VARCHAR(40);

CREATE INDEX idx_llm_call_log_center_called_at ON llm_call_log (center_id, called_at);
