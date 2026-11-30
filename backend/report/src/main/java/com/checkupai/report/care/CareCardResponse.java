package com.checkupai.report.care;

import com.checkupai.report.explanation.ExplanationResult.JudgmentSource;
import com.checkupai.report.explanation.ExplanationResult.ReviewNotice;
import com.checkupai.report.explanation.Judgment;
import com.checkupai.report.extraction.ItemCode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * {@code POST /api/v1/results/care-cards} 응답 (ADR 0016 결정 15~18).
 * 신규 진료 권고({@code cards}), 기존 유질환 관리({@code ongoingCare}), 확인 필요({@code needsReview})를 역할별로 분리한다.
 */
public record CareCardResponse(
        String centerId,
        String examineeRef,
        LocalDate examDate,
        List<DepartmentCard> cards,
        List<OngoingCareItem> ongoingCare,
        List<ReviewNotice> needsReview,
        String disclaimer,
        Metrics metrics) {

    /** 진료과별 1장으로 묶은 진료 연계 카드. */
    public record DepartmentCard(
            String departmentCode,
            String departmentName,
            String phone,
            String bookingUrl,
            String description,
            List<ReferredItem> items,
            List<String> doctorQuestions) {
    }

    /** 신규 진료 권고(SUSPECT) 항목과 다개년 추이. */
    public record ReferredItem(
            ItemCode code,
            String name,
            String rawName,
            String value,
            String unit,
            Judgment judgment,
            String judgmentLabel,
            JudgmentSource judgmentSource,
            String careAdvice,
            Trend trend) {
    }

    /** 이미 진료 중인 유질환(DISEASED) 항목과 다개년 추이. */
    public record OngoingCareItem(
            ItemCode code,
            String name,
            String rawName,
            String value,
            String unit,
            String advice,
            Trend trend) {
    }

    /** 날짜 오름차순(과거 → 최신) 다개년 추이와 직전 대비 변화. */
    public record Trend(
            List<TrendPoint> points,
            TrendDirection direction,
            BigDecimal delta,
            String summary) {
    }

    public record TrendPoint(LocalDate date, String value, String unit) {
    }

    public enum TrendDirection {
        /** 비교할 이전 검진 기록이 없음 */
        SINGLE,
        /** 직전 대비 수치 상승 */
        UP,
        /** 직전 대비 수치 감소 */
        DOWN,
        /** 직전과 수치 동일 */
        STABLE,
        /** 글자 결과·부등호·단위 불일치 등으로 수치 증감을 계산하지 않음 */
        NON_NUMERIC
    }

    public record Metrics(
            int totalExams,
            int cardCount,
            int referredItems,
            int ongoingCareItems,
            int needsReviewItems,
            int judgmentMismatches) {
    }
}
