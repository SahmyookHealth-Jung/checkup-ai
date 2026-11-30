package com.checkupai.prep.schedule;

/** 센터 설정의 검사별 준비 규칙 (테이블 center_prep_rule, ADR 0016 결정 19). */
public record PrepRule(
        String examCode,
        String examName,
        String ruleGroup,
        int offsetHours,
        String title,
        String instruction,
        Category category,
        MergeStrategy mergeStrategy,
        String sourceCitation) {

    public enum Category {
        DIET, FASTING, BOWEL_PREP, MEDICATION_NOTICE, LOGISTICS, POST_EXAM
    }

    public enum MergeStrategy {
        /** 같은 ruleGroup이 여러 검사에 겹치면 더 이른(엄격한) offsetHours 하나로 병합한다 */
        EARLIEST,
        /** 개별 단계(예: 장정결 1차·2차)를 유지한다 */
        KEEP
    }
}
