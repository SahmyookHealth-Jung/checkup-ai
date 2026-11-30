package com.checkupai.report.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.checkupai.core.center.CenterItemMapping;
import com.checkupai.report.explanation.EvidenceLookup;
import com.checkupai.report.explanation.ExplanationGuardrails;
import com.checkupai.report.explanation.ExplanationProperties;
import com.checkupai.report.explanation.ExplanationResult;
import com.checkupai.report.explanation.ExplanationService;
import com.checkupai.report.explanation.Judgment;
import com.checkupai.report.explanation.ScreeningCriteria;
import com.checkupai.report.extraction.CheckupReport;
import com.checkupai.report.extraction.ItemCode;
import com.checkupai.report.extraction.ReportItem;
import com.checkupai.report.extraction.ReviewItem;
import com.checkupai.report.result.ResultCheckRequest.Exam;
import com.checkupai.report.result.ResultCheckRequest.Item;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

class ResultExplanationConverterTest {

    private static final Map<String, CenterItemMapping> MAPPINGS = Map.of(
            "CH214", new CenterItemMapping("CH214", "공복혈당", "FASTING_GLUCOSE", "mg/dL"),
            "CH241", new CenterItemMapping("CH241", "알부민", "OTHER", "g/dL"),
            "BM101", new CenterItemMapping("BM101", "신장", "HEIGHT", "cm")
    );

    private final ResultCheckService checkService = new ResultCheckService(null);

    @Test
    @DisplayName("가장 최근 검진만 변환하고 UNMAPPED·OUT_OF_RANGE는 확인 필요로, OTHER는 판정·해설 없는 항목으로 넘긴다")
    void convertsCurrentExamAndRoutesUnmappedAndOtherProperly() {
        var request = new ResultCheckRequest(
                "A-0001", "F", 52, "ko",
                List.of(
                        new Exam("2025-11-18", List.of(
                                new Item("CH214", "95", "mg/dL", CenterJudgment.NORMAL_A))),
                        new Exam("2026-11-20", List.of(
                                new Item("CH214", "131", null, CenterJudgment.DISEASED),   // 단위 생략 → mg/dL, MAPPED
                                new Item("CH241", "4.3", null, null),                      // OTHER
                                new Item("CH216", "182", null, null),                      // UNMAPPED
                                new Item("BM101", "50", "cm", null)                        // OUT_OF_RANGE
                        ))));

        ResultCheckResponse checked = checkService.check("demo-a", request, MAPPINGS);
        ResultExplanationConverter.Prepared prepared = ResultExplanationConverter.convert(request, checked);

        assertThat(prepared.examDate()).isEqualTo(LocalDate.of(2026, 11, 20));
        CheckupReport report = prepared.extraction().report();
        assertThat(report.examDate()).isEqualTo(LocalDate.of(2026, 11, 20));
        assertThat(report.examType()).isEqualTo(CheckupReport.ExamType.UNKNOWN);
        assertThat(report.sex()).isEqualTo(CheckupReport.Sex.FEMALE);
        assertThat(report.age()).isEqualTo(52);
        assertThat(report.items())
                .extracting(ReportItem::code, ReportItem::rawName, ReportItem::value, ReportItem::unit)
                .containsExactly(
                        tuple(ItemCode.FASTING_GLUCOSE, "공복혈당", "131", "mg/dL"),
                        tuple(ItemCode.OTHER, "알부민", "4.3", "g/dL"));
        assertThat(prepared.extraction().needsReview())
                .extracting(ReviewItem::code, ReviewItem::rawName, ReviewItem::value, ReviewItem::reason)
                .containsExactly(
                        tuple(ItemCode.OTHER, "CH216", "182", "센터 코드 매핑 없음"),
                        tuple(ItemCode.HEIGHT, "신장", "50", "가능 범위 밖: 50"));
        assertThat(prepared.centerJudgments()).containsExactlyEntriesOf(Map.of(
                ItemCode.FASTING_GLUCOSE, Judgment.DISEASED));

        // ExplanationService까지 연결했을 때 UNMAPPED는 REVIEW_ADVICE, OTHER는 판정·해설 없음(값만 judgments에 표시)
        EvidenceLookup lookup = mock(EvidenceLookup.class);
        ChatModel unusedModel = prompt -> new ChatResponse(List.of(new Generation(new AssistantMessage("{}"))));
        var explanationService = new ExplanationService(
                ChatClient.builder(unusedModel), new ScreeningCriteria(), lookup,
                new ExplanationProperties(8, 4000));

        ExplanationResult explained = explanationService.explain(prepared.extraction(), prepared.centerJudgments());
        verifyNoInteractions(lookup);
        assertThat(explained.needsReview())
                .extracting(ExplanationResult.ReviewNotice::rawName, ExplanationResult.ReviewNotice::advice,
                        ExplanationResult.ReviewNotice::reason)
                .containsExactly(
                        tuple("CH216", ExplanationGuardrails.REVIEW_ADVICE, "센터 코드 매핑 없음"),
                        tuple("신장", ExplanationGuardrails.REVIEW_ADVICE, "가능 범위 밖: 50"));
        assertThat(explained.judgments())
                .extracting(ExplanationResult.ItemJudgment::code, ExplanationResult.ItemJudgment::judgment)
                .containsExactly(
                        tuple(ItemCode.FASTING_GLUCOSE, Judgment.DISEASED),
                        tuple(ItemCode.OTHER, Judgment.NOT_JUDGED));
        assertThat(explained.items())
                .extracting(ExplanationResult.ItemExplanation::code)
                .containsExactly(ItemCode.FASTING_GLUCOSE);
        assertThat(explained.disclaimer()).isEqualTo(ExplanationGuardrails.DISCLAIMER);
    }
}
