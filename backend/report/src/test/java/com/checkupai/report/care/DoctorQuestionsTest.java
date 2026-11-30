package com.checkupai.report.care;

import static org.assertj.core.api.Assertions.assertThat;

import com.checkupai.report.explanation.ExplanationGuardrails;
import com.checkupai.report.extraction.ItemCode;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DoctorQuestionsTest {

    private final DoctorQuestions questions = new DoctorQuestions();

    @Test
    @DisplayName("모든 고정 질문 문구는 의료 가드레일 금지 표현(진단 단정·치료 지시)에 걸리지 않는다")
    void allFixedQuestionsPassGuardrails() {
        List<String> all = questions.allQuestions();
        assertThat(all).isNotEmpty();
        assertThat(all).allSatisfy(q ->
                assertThat(ExplanationGuardrails.forbiddenHits(q))
                        .as("질문: %s", q)
                        .isZero());
    }

    @Test
    @DisplayName("같은 진료과의 여러 항목 질문을 합칠 때 중복을 제거하고 카드당 상한(5개)을 지킨다")
    void deduplicatesAndCapsQuestionsPerCard() {
        List<String> bpQuestions = questions.forItems(List.of(ItemCode.SYSTOLIC_BP, ItemCode.DIASTOLIC_BP));
        assertThat(bpQuestions).hasSize(3).doesNotHaveDuplicates();

        List<String> manyQuestions = questions.forItems(List.of(
                ItemCode.FASTING_GLUCOSE, ItemCode.TOTAL_CHOLESTEROL, ItemCode.HDL_CHOLESTEROL, ItemCode.TRIGLYCERIDES));
        assertThat(manyQuestions).hasSize(DoctorQuestions.MAX_QUESTIONS_PER_CARD).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("전용 질문이 없는 항목은 기본 질문을 돌려준다")
    void fallsBackToDefaultQuestions() {
        assertThat(questions.forItems(List.of(ItemCode.HEIGHT))).isNotEmpty();
    }
}
