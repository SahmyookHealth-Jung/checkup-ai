package com.checkupai.report.result;

import com.checkupai.report.explanation.Judgment;
import com.checkupai.report.extraction.CheckupReport;
import com.checkupai.report.extraction.ExtractionResult;
import com.checkupai.report.extraction.ItemCode;
import com.checkupai.report.extraction.ReportItem;
import com.checkupai.report.extraction.ReviewItem;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 결과 확인 응답({@link ResultCheckResponse})에서 이번 검진(가장 최근 날짜)만
 * 기존 {@link com.checkupai.report.explanation.ExplanationService} 입력으로 변환한다 (지시서 002 1절).
 * 과거 검진은 1단계에서 쓰지 않는다.
 */
public final class ResultExplanationConverter {

    public record Prepared(LocalDate examDate, ExtractionResult extraction, Map<ItemCode, Judgment> centerJudgments) {
    }

    private ResultExplanationConverter() {
    }

    public static Prepared convert(ResultCheckRequest request, ResultCheckResponse checked) {
        ResultCheckResponse.Exam currentExam = checked.exams().stream()
                .filter(ResultCheckResponse.Exam::current)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("현재 검진(current=true)이 없습니다"));

        List<ReportItem> reportItems = new ArrayList<>();
        List<ReviewItem> needsReview = new ArrayList<>();
        Map<ItemCode, Judgment> centerJudgments = new EnumMap<>(ItemCode.class);

        for (ResultCheckResponse.Item item : currentExam.items()) {
            switch (item.status()) {
                case MAPPED -> {
                    reportItems.add(new ReportItem(
                            item.itemCode(), item.name(), item.value(), item.unit(), null, null));
                    if (item.judgment() != null) {
                        centerJudgments.put(item.itemCode(), toJudgment(item.judgment()));
                    }
                }
                case OTHER -> reportItems.add(new ReportItem(
                        ItemCode.OTHER, item.name(), item.value(), item.unit(), null, null));
                case UNMAPPED -> needsReview.add(new ReviewItem(
                        ItemCode.OTHER, item.code(), item.value(), "센터 코드 매핑 없음"));
                case OUT_OF_RANGE -> needsReview.add(new ReviewItem(
                        item.itemCode(), item.name(), item.value(), "가능 범위 밖: " + item.value()));
            }
        }

        CheckupReport report = new CheckupReport(
                currentExam.date(),
                CheckupReport.ExamType.UNKNOWN,
                toSex(request.sex()),
                request.age(),
                List.copyOf(reportItems));
        ExtractionResult extraction = new ExtractionResult(report, null, null, List.copyOf(needsReview));
        return new Prepared(currentExam.date(), extraction, Collections.unmodifiableMap(centerJudgments));
    }

    private static CheckupReport.Sex toSex(String sex) {
        if ("F".equals(sex)) {
            return CheckupReport.Sex.FEMALE;
        }
        if ("M".equals(sex)) {
            return CheckupReport.Sex.MALE;
        }
        return CheckupReport.Sex.UNKNOWN;
    }

    private static Judgment toJudgment(CenterJudgment judgment) {
        return switch (judgment) {
            case NORMAL_A -> Judgment.NORMAL_A;
            case NORMAL_B -> Judgment.NORMAL_B;
            case SUSPECT -> Judgment.SUSPECT;
            case DISEASED -> Judgment.DISEASED;
        };
    }
}
