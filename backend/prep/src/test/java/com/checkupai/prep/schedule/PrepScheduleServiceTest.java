package com.checkupai.prep.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.checkupai.core.center.Center;
import com.checkupai.prep.schedule.PrepRule.Category;
import com.checkupai.prep.schedule.PrepRule.MergeStrategy;
import com.checkupai.prep.schedule.PrepScheduleResponse.TimelineStep;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PrepScheduleServiceTest {

    private static final Center CENTER = new Center(
            "demo-a", "새온길 검진센터 (가상)", "#2F6F62", "ko", new BigDecimal("0.50"), "02-0000-0199");

    private static final List<PrepRule> RULES = List.of(
            new PrepRule("GENERAL", "일반건강검진", "FASTING_FOOD", -8, "금식 시작 (8시간)",
                    "8시간 금식", Category.FASTING, MergeStrategy.EARLIEST, "공단 안내"),
            new PrepRule("EGD_SEDATION", "위내시경(수면)", "FASTING_FOOD", -8, "금식 시작 (8시간)",
                    "8시간 금식", Category.FASTING, MergeStrategy.EARLIEST, "학회 안내"),
            new PrepRule("EGD_SEDATION", "위내시경(수면)", "SEDATION_DRIVE", 0, "당일 자가운전 금지",
                    "대중교통 이용", Category.POST_EXAM, MergeStrategy.EARLIEST, "학회 안내"),
            new PrepRule("COLONOSCOPY_SEDATION", "대장내시경(수면)", "LOW_RESIDUE_DIET", -72, "저잔사식 시작",
                    "3일 전 식단 조절", Category.DIET, MergeStrategy.EARLIEST, "학회 안내"),
            new PrepRule("COLONOSCOPY_SEDATION", "대장내시경(수면)", "FASTING_FOOD", -12, "고형식 금식 시작 (12시간)",
                    "12시간 전부터 고형식 금지", Category.FASTING, MergeStrategy.EARLIEST, "학회 안내"),
            new PrepRule("COLONOSCOPY_SEDATION", "대장내시경(수면)", "BOWEL_PREP_1", -12, "장정결제 1차 복용",
                    "1차 복용", Category.BOWEL_PREP, MergeStrategy.KEEP, "학회 안내"),
            new PrepRule("COLONOSCOPY_SEDATION", "대장내시경(수면)", "BOWEL_PREP_2", -4, "장정결제 2차 복용",
                    "2차 복용", Category.BOWEL_PREP, MergeStrategy.KEEP, "학회 안내"),
            new PrepRule("COLONOSCOPY_SEDATION", "대장내시경(수면)", "SEDATION_DRIVE", 0, "당일 자가운전 금지",
                    "대중교통 이용", Category.POST_EXAM, MergeStrategy.EARLIEST, "학회 안내")
    );

    private final PrepScheduleService service = new PrepScheduleService(null);

    @Test
    @DisplayName("겹치는 EARLIEST 규칙은 더 이른 시작 시각으로 병합하고 KEEP 규칙은 개별 유지한다")
    void mergesEarliestRulesAndKeepsDistinctSteps() {
        var request = new PrepScheduleRequest(
                "P-0001", "2026-12-10T09:00",
                List.of("GENERAL", "EGD_SEDATION", "COLONOSCOPY_SEDATION", "UNKNOWN_X"));

        PrepScheduleResponse response = service.build(CENTER, request, RULES);

        assertThat(response.centerId()).isEqualTo("demo-a");
        assertThat(response.unknownExamCodes()).containsExactly("UNKNOWN_X");
        assertThat(response.nursePhone()).isEqualTo("02-0000-0199");
        assertThat(response.disclaimer()).isNotBlank();

        // FASTING_FOOD는 -12시간(대장내시경)으로 1건 병합되고 적용 검사 3개가 모두 붙는다
        TimelineStep fasting = response.timeline().stream()
                .filter(s -> s.ruleGroup().equals("FASTING_FOOD"))
                .findFirst().orElseThrow();
        assertThat(fasting.offsetHours()).isEqualTo(-12);
        assertThat(fasting.scheduledAt()).isEqualTo(LocalDateTime.of(2026, 12, 9, 21, 0));
        assertThat(fasting.dDayLabel()).isEqualTo("D-1");
        assertThat(fasting.appliesToExams()).containsExactly("일반건강검진", "위내시경(수면)", "대장내시경(수면)");

        // BOWEL_PREP_1(-12h)과 BOWEL_PREP_2(-4h)는 KEEP으로 각각 유지된다
        assertThat(response.timeline())
                .extracting(TimelineStep::ruleGroup)
                .containsExactly("LOW_RESIDUE_DIET", "FASTING_FOOD", "BOWEL_PREP_1", "BOWEL_PREP_2", "SEDATION_DRIVE");
        assertThat(response.timeline().getFirst().dDayLabel()).isEqualTo("D-3");
        assertThat(response.timeline().getLast().dDayLabel()).isEqualTo("검진 당일");
    }

    @Test
    @DisplayName("잘못된 수검자 키·일시·중복 검사 코드는 400 검증 예외를 낸다")
    void validatesRequestFields() {
        assertThatThrownBy(() -> service.build(CENTER,
                new PrepScheduleRequest("홍길동", "2026-12-10T09:00", List.of("GENERAL")), RULES))
                .isInstanceOf(PrepValidationException.class);
        assertThatThrownBy(() -> service.build(CENTER,
                new PrepScheduleRequest("P-01", "2026-12-10", List.of("GENERAL")), RULES))
                .isInstanceOf(PrepValidationException.class);
        assertThatThrownBy(() -> service.build(CENTER,
                new PrepScheduleRequest("P-01", "2026-12-10T09:00", List.of("GENERAL", "GENERAL")), RULES))
                .isInstanceOf(PrepValidationException.class);
    }
}
