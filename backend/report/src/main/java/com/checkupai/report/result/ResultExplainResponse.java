package com.checkupai.report.result;

import com.checkupai.report.explanation.ExplanationResult;
import java.time.LocalDate;

/** {@code POST /api/v1/results/explain} 응답 (지시서 002 3절). */
public record ResultExplainResponse(
        String centerId,
        String examineeRef,
        LocalDate examDate,
        ExplanationResult explanation) {
}
