package com.checkupai.report.care;

import static org.assertj.core.api.Assertions.assertThat;

import com.checkupai.core.center.CenterDepartment;
import com.checkupai.core.center.CenterItemMapping;
import com.checkupai.report.care.CareCardResponse.DepartmentCard;
import com.checkupai.report.care.CareCardResponse.TrendDirection;
import com.checkupai.report.explanation.ExplanationGuardrails;
import com.checkupai.report.explanation.ExplanationResult.JudgmentSource;
import com.checkupai.report.explanation.Judgment;
import com.checkupai.report.explanation.ScreeningCriteria;
import com.checkupai.report.extraction.ItemCode;
import com.checkupai.report.result.CenterJudgment;
import com.checkupai.report.result.ResultCheckRequest;
import com.checkupai.report.result.ResultCheckRequest.Exam;
import com.checkupai.report.result.ResultCheckRequest.Item;
import com.checkupai.report.result.ResultCheckResponse;
import com.checkupai.report.result.ResultCheckService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class CareCardServiceTest {

    private static final Map<String, CenterItemMapping> MAPPINGS = Map.of(
            "BP111", new CenterItemMapping("BP111", "수축기혈압", "SYSTOLIC_BP", "mmHg"),
            "BP112", new CenterItemMapping("BP112", "이완기혈압", "DIASTOLIC_BP", "mmHg"),
            "CH214", new CenterItemMapping("CH214", "공복혈당", "FASTING_GLUCOSE", "mg/dL"),
            "CH261", new CenterItemMapping("CH261", "AST", "AST", "U/L"),
            "EY121", new CenterItemMapping("EY121", "시력(좌)", "VISION_LEFT", null),
            "CH241", new CenterItemMapping("CH241", "알부민", "OTHER", "g/dL")
    );

    private static final CenterDepartment CARDIO = new CenterDepartment(
            "CARDIO", "순환기내과", "02-0000-0101", "https://example.invalid/cardio", "혈압 진료", 10);
    private static final CenterDepartment ENDO = new CenterDepartment(
            "ENDO", "내분비내과", "02-0000-0102", "https://example.invalid/endo", "혈당 진료", 20);
    private static final CenterDepartment FM = new CenterDepartment(
            "FM", "가정의학과", "02-0000-0100", "https://example.invalid/fm", "종합 상담", 90);

    private static final Map<String, CenterDepartment> DEPARTMENTS = Map.of(
            "SYSTOLIC_BP", CARDIO,
            "DIASTOLIC_BP", CARDIO,
            "FASTING_GLUCOSE", ENDO,
            "DEFAULT", FM
    );

    private final ResultCheckService checkService = new ResultCheckService(null);
    private final CareCardService careCardService = new CareCardService(null, new ScreeningCriteria(), new DoctorQuestions());

    @Test
    @DisplayName("같은 진료과의 권고 항목을 카드 1장으로 묶고, 유질환은 ongoingCare, 미매핑은 needsReview로 분리한다")
    void groupsByDepartmentAndSeparatesOngoingAndNeedsReview() {
        var request = new ResultCheckRequest("A-0001", "M", 52, "ko", List.of(
                new Exam("2025-11-18", List.of(
                        new Item("BP111", "134", "mmHg", null),
                        new Item("BP112", "86", "mmHg", null),
                        new Item("CH214", "140", "mg/dL", CenterJudgment.DISEASED))),
                new Exam("2026-11-20", List.of(
                        new Item("BP111", "148", "mmHg", null),                    // SUSPECT → CARDIO
                        new Item("BP112", "94", "mmHg", null),                     // SUSPECT → CARDIO (같은 카드)
                        new Item("CH214", "132", "mg/dL", CenterJudgment.DISEASED),// DISEASED → ongoingCare
                        new Item("EY121", "0.3", null, CenterJudgment.SUSPECT),    // DEFAULT → FM, F2
                        new Item("CH241", "4.4", "g/dL", null),                    // OTHER → 무시
                        new Item("CH216", "182", null, null)                       // UNMAPPED → needsReview
                ))
        ));

        ResultCheckResponse checked = checkService.check("demo-a", request, MAPPINGS);
        CareCardResponse response = careCardService.generate("demo-a", request, checked, DEPARTMENTS);

        assertThat(response.cards()).extracting(DepartmentCard::departmentCode).containsExactly("CARDIO", "FM");

        DepartmentCard cardio = response.cards().get(0);
        assertThat(cardio.items()).hasSize(2);
        assertThat(cardio.items().get(0).code()).isEqualTo(ItemCode.SYSTOLIC_BP);
        assertThat(cardio.items().get(0).careAdvice()).isEqualTo(ExplanationGuardrails.CARE_ADVICE);
        assertThat(cardio.items().get(0).trend().direction()).isEqualTo(TrendDirection.UP);
        assertThat(cardio.doctorQuestions()).hasSize(3).doesNotHaveDuplicates();

        DepartmentCard fm = response.cards().get(1);
        assertThat(fm.items()).singleElement().satisfies(it -> {
            assertThat(it.code()).isEqualTo(ItemCode.VISION_LEFT);
            assertThat(it.judgmentSource()).isEqualTo(JudgmentSource.CENTER);
            assertThat(it.careAdvice()).isEqualTo(ExplanationGuardrails.CENTER_SUSPECT_ADVICE);
        });

        assertThat(response.ongoingCare()).singleElement().satisfies(it -> {
            assertThat(it.code()).isEqualTo(ItemCode.FASTING_GLUCOSE);
            assertThat(it.advice()).isEqualTo(ExplanationGuardrails.DISEASED_ADVICE);
            assertThat(it.trend().direction()).isEqualTo(TrendDirection.DOWN);
        });

        assertThat(response.needsReview()).singleElement().satisfies(r -> {
            assertThat(r.rawName()).isEqualTo("CH216");
            assertThat(r.advice()).isEqualTo(ExplanationGuardrails.REVIEW_ADVICE);
        });
        assertThat(response.disclaimer()).isEqualTo(ExplanationGuardrails.DISCLAIMER);
        assertThat(response.metrics().judgmentMismatches()).isEqualTo(2); // DISEASED + VISION_LEFT SUSPECT
    }

    @Test
    @DisplayName("고시는 질환의심이지만 의사가 정상B로 판정한 항목은 카드에 올리지 않고 고시 판정도 드러내지 않는다")
    void doctorNormalBOverrideExcludesFromCardsWithoutCriteriaLeak() {
        var request = new ResultCheckRequest("A-0002", "F", 45, "ko", List.of(
                new Exam("2026-11-20", List.of(
                        new Item("CH214", "131", "mg/dL", CenterJudgment.NORMAL_B)))
        ));

        ResultCheckResponse checked = checkService.check("demo-a", request, MAPPINGS);
        CareCardResponse response = careCardService.generate("demo-a", request, checked, DEPARTMENTS);

        assertThat(response.cards()).isEmpty();
        assertThat(response.ongoingCare()).isEmpty();
        assertThat(response.needsReview()).isEmpty();
        assertThat(response.metrics().judgmentMismatches()).isEqualTo(1);
        assertThat(response.disclaimer()).isEqualTo(ExplanationGuardrails.DISCLAIMER);

        String json = JsonMapper.builder().build().writeValueAsString(response);
        assertThat(json).doesNotContain("질환의심").doesNotContain("SUSPECT");
    }

    @Test
    @DisplayName("고시는 정상B이지만 의사가 질환의심으로 판정한 항목은 F2 권고로 카드에 올리고 정상B를 드러내지 않는다")
    void doctorSuspectOverrideAddsCardWithF2AndNoNormalBLeak() {
        var request = new ResultCheckRequest("A-0003", "F", 45, "ko", List.of(
                new Exam("2026-11-20", List.of(
                        new Item("CH214", "118", "mg/dL", CenterJudgment.SUSPECT)))
        ));

        ResultCheckResponse checked = checkService.check("demo-a", request, MAPPINGS);
        CareCardResponse response = careCardService.generate("demo-a", request, checked, DEPARTMENTS);

        assertThat(response.cards()).singleElement().satisfies(card -> {
            assertThat(card.departmentCode()).isEqualTo("ENDO");
            assertThat(card.items()).singleElement().satisfies(it -> {
                assertThat(it.judgment()).isEqualTo(Judgment.SUSPECT);
                assertThat(it.judgmentSource()).isEqualTo(JudgmentSource.CENTER);
                assertThat(it.careAdvice()).isEqualTo(ExplanationGuardrails.CENTER_SUSPECT_ADVICE);
            });
        });
        assertThat(response.metrics().judgmentMismatches()).isEqualTo(1);

        String json = JsonMapper.builder().build().writeValueAsString(response);
        assertThat(json).doesNotContain("정상B").doesNotContain("NORMAL_B");
    }
}
