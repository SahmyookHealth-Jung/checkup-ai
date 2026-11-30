package com.checkupai.prep.schedule;

import com.checkupai.prep.schedule.PrepRule.Category;
import java.time.LocalDateTime;
import java.util.List;

/** {@code POST /api/v1/prep/schedule} 응답 (ADR 0016 결정 19·22). */
public record PrepScheduleResponse(
        String centerId,
        String examineeRef,
        LocalDateTime examDateTime,
        List<ResolvedExam> exams,
        List<String> unknownExamCodes,
        List<TimelineStep> timeline,
        String nursePhone,
        String disclaimer) {

    public record ResolvedExam(String code, String name) {
    }

    public record TimelineStep(
            LocalDateTime scheduledAt,
            String dDayLabel,
            int offsetHours,
            String ruleGroup,
            Category category,
            String title,
            String instruction,
            List<String> appliesToExams,
            String sourceCitation) {
    }
}
