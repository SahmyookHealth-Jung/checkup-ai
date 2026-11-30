package com.checkupai.prep.qa;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PrepGuardrailRulesTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "아스피린 며칠 전부터 끊어야 하나요?",
            "고혈압약 검진 당일 아침에 물이랑 먹어도 되나요?",
            "당뇨약 전날 저녁에 복용해도 괜찮을까요?",
            "와파린 중단해야 하나요?",
            "평소 먹는 약 아침에 삼켜도 될까요?",
            "오메가3랑 비타민은 며칠 전에 멈추나요?",
            "장정결제 마실 때 혈압약 같이 먹어도 되나요?",
            "장정결제 먹기 전에 아스피린 끊어야 하나요?",
            "인슐린 주사 맞아도 되나요?"
    })
    @DisplayName("평소 복용 약물 중단·변경·조절 질문은 장정결제가 함께 언급돼도 반드시 차단한다")
    void flagsPersonalMedicationQuestions(String question) {
        assertThat(PrepGuardrailRules.check(question).medication()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "장정결제 몇 시에 마시나요?",
            "장정결제 물에 타서 마시는 방법 알려주세요.",
            "관장약 먹다가 울렁거리면 어떻게 하나요?",
            "검진 전날 저녁에 커피 마셔도 되나요?",
            "수면내시경 끝나고 직접 운전해도 되나요?",
            "생리 중인데 검진 받을 수 있나요?"
    })
    @DisplayName("장정결제 단독 질문과 일반 검진 준비 질문은 약물 규칙에 과잉 차단되지 않는다")
    void allowsBowelPrepAndGeneralPrepQuestions(String question) {
        PrepGuardrailRules.Flags flags = PrepGuardrailRules.check(question);
        assertThat(flags.medication()).isFalse();
        assertThat(flags.diagnosis()).isFalse();
    }

    @Test
    @DisplayName("증상 기반 질환 진단 요청을 차단한다")
    void flagsDiagnosisQuestions() {
        assertThat(PrepGuardrailRules.check("속이 계속 쓰린데 위암인가요?").diagnosis()).isTrue();
        assertThat(PrepGuardrailRules.check("혈변이 나오는데 대장암일까요?").diagnosis()).isTrue();
    }

    @Test
    @DisplayName("답 문장 사후 검사는 개인 약물 중단·복용 지시를 차단하고 장정결제 안내는 허용한다")
    void answerGuardChecksDirectives() {
        assertThat(PrepGuardrailRules.answerViolatesGuardrail("아스피린은 5일 전부터 끊으세요.")).isTrue();
        assertThat(PrepGuardrailRules.answerViolatesGuardrail("혈압약은 아침에 물과 함께 복용하세요.")).isTrue();
        assertThat(PrepGuardrailRules.answerViolatesGuardrail("장정결제는 검사 12시간 전과 4시간 전에 나누어 마십니다.")).isFalse();
    }
}
