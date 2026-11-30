package com.checkupai.report.care;

import static org.assertj.core.api.Assertions.assertThat;

import com.checkupai.report.care.CareCardResponse.Trend;
import com.checkupai.report.care.CareCardResponse.TrendDirection;
import com.checkupai.report.care.CareCardResponse.TrendPoint;
import com.checkupai.report.extraction.ItemCode;
import com.checkupai.report.result.ResultCheckResponse.Exam;
import com.checkupai.report.result.ResultCheckResponse.Item;
import com.checkupai.report.result.ResultCheckResponse.ItemStatus;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TrendAnalyzerTest {

    @Test
    @DisplayName("날짜가 섞여 들어와도 과거→최신 순으로 정렬하고 직전 대비 상승·감소·유지를 정확히 계산한다")
    void computesChronologicalNumericTrends() {
        List<Exam> exams = List.of(
                exam("2026-11-20", true,
                        item("CH214", ItemCode.FASTING_GLUCOSE, "131", "mg/dL", ItemStatus.MAPPED),
                        item("HE305", ItemCode.HEMOGLOBIN, "11.4 L", "g/dL", ItemStatus.MAPPED),
                        item("BP111", ItemCode.SYSTOLIC_BP, "142", "mmHg", ItemStatus.MAPPED)),
                exam("2024-11-10", false,
                        item("CH214", ItemCode.FASTING_GLUCOSE, "108", "mg/dL", ItemStatus.MAPPED)),
                exam("2025-11-18", false,
                        item("CH214", ItemCode.FASTING_GLUCOSE, "118", "mg/dL", ItemStatus.MAPPED),
                        item("HE305", ItemCode.HEMOGLOBIN, "12.8", "g/dL", ItemStatus.MAPPED),
                        item("BP111", ItemCode.SYSTOLIC_BP, "142", "mmHg", ItemStatus.MAPPED))
        );

        Trend glucose = TrendAnalyzer.analyze(exams, ItemCode.FASTING_GLUCOSE);
        assertThat(glucose.points()).extracting(TrendPoint::date).containsExactly(
                LocalDate.of(2024, 11, 10), LocalDate.of(2025, 11, 18), LocalDate.of(2026, 11, 20));
        assertThat(glucose.direction()).isEqualTo(TrendDirection.UP);
        assertThat(glucose.delta()).isEqualByComparingTo(new BigDecimal("13"));
        assertThat(glucose.summary()).contains("13 mg/dL 상승");

        Trend hb = TrendAnalyzer.analyze(exams, ItemCode.HEMOGLOBIN);
        assertThat(hb.direction()).isEqualTo(TrendDirection.DOWN);
        assertThat(hb.delta()).isEqualByComparingTo(new BigDecimal("-1.4"));
        assertThat(hb.summary()).contains("1.4 g/dL 감소");

        Trend bp = TrendAnalyzer.analyze(exams, ItemCode.SYSTOLIC_BP);
        assertThat(bp.direction()).isEqualTo(TrendDirection.STABLE);
        assertThat(bp.delta()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(bp.summary()).contains("동일");
    }

    @Test
    @DisplayName("이전 기록이 없으면 SINGLE이고, 글자 결과나 단위 불일치는 NON_NUMERIC(delta=null)이다")
    void handlesSingleNonNumericAndUnitMismatch() {
        List<Exam> exams = List.of(
                exam("2025-11-18", false,
                        item("UR402", ItemCode.URINE_PROTEIN, "음성", null, ItemStatus.MAPPED),
                        item("CH214", ItemCode.FASTING_GLUCOSE, "6.5", "mmol/L", ItemStatus.OUT_OF_RANGE),
                        item("CH261", ItemCode.AST, "99999", "U/L", ItemStatus.OUT_OF_RANGE)),
                exam("2026-11-20", true,
                        item("UR402", ItemCode.URINE_PROTEIN, "양성(1+)", null, ItemStatus.MAPPED),
                        item("CH214", ItemCode.FASTING_GLUCOSE, "131", "mg/dL", ItemStatus.MAPPED),
                        item("CH261", ItemCode.AST, "62", "U/L", ItemStatus.MAPPED))
        );

        Trend urine = TrendAnalyzer.analyze(exams, ItemCode.URINE_PROTEIN);
        assertThat(urine.direction()).isEqualTo(TrendDirection.NON_NUMERIC);
        assertThat(urine.delta()).isNull();

        Trend glucoseMismatch = TrendAnalyzer.analyze(exams, ItemCode.FASTING_GLUCOSE);
        assertThat(glucoseMismatch.direction()).isEqualTo(TrendDirection.NON_NUMERIC);
        assertThat(glucoseMismatch.delta()).isNull();

        // 과거의 OUT_OF_RANGE 값은 추이에서 제외되므로 이번 기록 1건(SINGLE)만 남는다
        Trend ast = TrendAnalyzer.analyze(exams, ItemCode.AST);
        assertThat(ast.direction()).isEqualTo(TrendDirection.SINGLE);
        assertThat(ast.points()).hasSize(1);
    }

    private static Exam exam(String date, boolean current, Item... items) {
        return new Exam(LocalDate.parse(date), current, List.of(items));
    }

    private static Item item(String code, ItemCode itemCode, String value, String unit, ItemStatus status) {
        return new Item(code, itemCode.koreanName(), itemCode, value, unit, null, status);
    }
}
