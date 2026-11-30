package com.checkupai.prep.qa;

import java.util.List;

/** 센터별 수검자 준비 안내문 섹션 (테이블 center_prep_guide, ADR 0016 결정 22). */
public record PrepGuide(
        String guideKey,
        String title,
        List<String> examCodes,
        String content,
        String sourceCitation) {
}
