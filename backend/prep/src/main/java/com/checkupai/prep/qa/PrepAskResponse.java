package com.checkupai.prep.qa;

import java.util.List;

/** {@code POST /api/v1/prep/ask} 응답 (ADR 0016 결정 20~22). */
public record PrepAskResponse(
        String centerId,
        String examineeRef,
        Outcome outcome,
        List<Sentence> answer,
        String message,
        List<Citation> citations,
        String nursePhone,
        String disclaimer,
        Metrics metrics) {

    public enum Outcome {
        /** 센터 안내문을 근거로 답변함 */
        ANSWERED,
        /** 복용 약물 질문: 답하지 않고 센터 간호사 상담으로 넘김 (가드레일 원칙 5) */
        HANDOFF_NURSE,
        /** 증상·질환 진단 요청: 거절 (가드레일 원칙 1) */
        REFUSED_DIAGNOSIS,
        /** 센터 안내문에 해당 근거가 없어 추측하지 않고 보류 (가드레일 원칙 2) */
        OUT_OF_SCOPE
    }

    public record Sentence(String text, List<Integer> citations) {
    }

    public record Citation(int number, String guideKey, String title, String sourceCitation) {
    }

    public record Metrics(
            String intentSource,
            String intent,
            int guidesRetrieved,
            long latencyMs) {
    }
}
