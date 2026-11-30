package com.checkupai.report.result;

/**
 * 결과 API 요청에서 센터(의사)가 확정한 판정 값 (ADR 0016 결정 8).
 * 기존 {@code Judgment}에는 {@code NOT_JUDGED}가 있어 요청에는 이 전용 enum만 쓴다.
 */
public enum CenterJudgment {
    NORMAL_A,
    NORMAL_B,
    SUSPECT,
    DISEASED
}
