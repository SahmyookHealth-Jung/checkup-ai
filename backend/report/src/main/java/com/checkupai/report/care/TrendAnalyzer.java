package com.checkupai.report.care;

import com.checkupai.report.care.CareCardResponse.Trend;
import com.checkupai.report.care.CareCardResponse.TrendDirection;
import com.checkupai.report.care.CareCardResponse.TrendPoint;
import com.checkupai.report.extraction.ItemCode;
import com.checkupai.report.extraction.NumericValue;
import com.checkupai.report.result.ResultCheckResponse;
import com.checkupai.report.result.ResultCheckResponse.ItemStatus;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.OptionalDouble;

/**
 * 여러 해 검진 결과에서 특정 표준 항목의 다개년 추이(방향·직전 대비 변화량)를 계산한다 (ADR 0016 결정 18).
 * 숫자 읽기는 {@link NumericValue#parse(String)}를 쓰며, 직전과 이번의 단위가 다르면 오계산을 막기 위해
 * {@link TrendDirection#NON_NUMERIC}({@code delta=null})으로 둔다.
 */
public final class TrendAnalyzer {

    private TrendAnalyzer() {
    }

    public static Trend analyze(List<ResultCheckResponse.Exam> exams, ItemCode itemCode) {
        List<ResultCheckResponse.Exam> chronological = exams.stream()
                .sorted(Comparator.comparing(ResultCheckResponse.Exam::date))
                .toList();

        // 최신 검진의 단위를 기준으로, 같은 단위의 OUT_OF_RANGE(오염값)는 제외하되
        // 다른 단위(예: mmol/L)로 인해 가능 범위 밖에 걸린 과거 기록은 시계열에 남기고 NON_NUMERIC으로 표시한다
        String latestUnit = findLatestUnit(chronological, itemCode);
        List<TrendPoint> points = new ArrayList<>();
        for (ResultCheckResponse.Exam exam : chronological) {
            for (ResultCheckResponse.Item item : exam.items()) {
                if (item.itemCode() != itemCode) {
                    continue;
                }
                boolean include = item.status() == ItemStatus.MAPPED
                        || (item.status() == ItemStatus.OUT_OF_RANGE
                        && latestUnit != null && !unitsCompatible(item.unit(), latestUnit));
                if (include) {
                    points.add(new TrendPoint(exam.date(), item.value(), item.unit()));
                }
                break;
            }
        }

        if (points.isEmpty()) {
            return new Trend(List.of(), TrendDirection.SINGLE, null, "검진 기록 없음");
        }
        if (points.size() == 1) {
            TrendPoint only = points.getFirst();
            return new Trend(List.copyOf(points), TrendDirection.SINGLE, null,
                    "이전 검진 기록 없음 (" + only.date() + ": " + formatValueUnit(only) + ")");
        }

        TrendPoint prev = points.get(points.size() - 2);
        TrendPoint latest = points.get(points.size() - 1);
        OptionalDouble prevNum = NumericValue.parse(prev.value());
        OptionalDouble latestNum = NumericValue.parse(latest.value());

        if (prevNum.isPresent() && latestNum.isPresent() && unitsCompatible(prev.unit(), latest.unit())) {
            BigDecimal diff = BigDecimal.valueOf(latestNum.getAsDouble())
                    .subtract(BigDecimal.valueOf(prevNum.getAsDouble()))
                    .stripTrailingZeros();
            if (diff.compareTo(BigDecimal.ZERO) == 0) {
                return new Trend(List.copyOf(points), TrendDirection.STABLE, BigDecimal.ZERO,
                        "직전(" + prev.date() + ", " + formatValueUnit(prev) + ")과 동일");
            }
            if (diff.signum() > 0) {
                return new Trend(List.copyOf(points), TrendDirection.UP, diff,
                        "직전(" + prev.date() + ", " + formatValueUnit(prev) + ")보다 "
                                + formatAmount(diff, latest.unit()) + " 상승");
            }
            return new Trend(List.copyOf(points), TrendDirection.DOWN, diff,
                    "직전(" + prev.date() + ", " + formatValueUnit(prev) + ")보다 "
                            + formatAmount(diff.abs(), latest.unit()) + " 감소");
        }

        return new Trend(List.copyOf(points), TrendDirection.NON_NUMERIC, null,
                "직전(" + prev.date() + ": " + formatValueUnit(prev) + ") → 이번("
                        + latest.date() + ": " + formatValueUnit(latest) + ")");
    }

    private static String findLatestUnit(List<ResultCheckResponse.Exam> chronological, ItemCode itemCode) {
        for (int i = chronological.size() - 1; i >= 0; i--) {
            for (ResultCheckResponse.Item item : chronological.get(i).items()) {
                if (item.itemCode() == itemCode && item.status() == ItemStatus.MAPPED) {
                    return item.unit() == null ? "" : item.unit();
                }
            }
        }
        return null;
    }

    private static boolean unitsCompatible(String unitA, String unitB) {
        return normalizeUnit(unitA).equals(normalizeUnit(unitB));
    }

    private static String normalizeUnit(String unit) {
        if (unit == null) {
            return "";
        }
        return unit.strip()
                .replace("²", "2")
                .replace("µ", "μ")
                .replaceAll("\\s+", "")
                .toLowerCase(Locale.ROOT);
    }

    private static String formatValueUnit(TrendPoint point) {
        if (point.unit() == null || point.unit().isBlank()) {
            return point.value();
        }
        return point.value() + " " + point.unit();
    }

    private static String formatAmount(BigDecimal amount, String unit) {
        String plain = amount.stripTrailingZeros().toPlainString();
        if (unit == null || unit.isBlank()) {
            return plain;
        }
        return plain + " " + unit;
    }
}
