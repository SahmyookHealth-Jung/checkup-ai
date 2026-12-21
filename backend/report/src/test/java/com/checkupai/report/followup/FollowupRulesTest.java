package com.checkupai.report.followup;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FollowupRulesTest {

    @Test
    @DisplayName("약·치료 질문을 찾는다")
    void findsTreatment() {
        assertThat(FollowupRules.check("혈압약 끊어도 되나요?").treatment()).isTrue();
        assertThat(FollowupRules.check("철분제 하루에 몇 알 먹으면 돼요?").treatment()).isTrue();
        assertThat(FollowupRules.check("약 먹어야 하나요?").treatment()).isTrue();
        assertThat(FollowupRules.check("영양제 알려줄래?").treatment()).isTrue();
    }

    @Test
    @DisplayName("'약간', '요약', '약양성'처럼 약이 들어간 다른 말에는 걸리지 않는다")
    void ignoresOtherWordsWithYak() {
        assertThat(FollowupRules.check("요단백이 약양성이면 안 좋은 건가요?").treatment()).isFalse();
        assertThat(FollowupRules.check("혈압이 약간 높은데 괜찮아요?").treatment()).isFalse();
        assertThat(FollowupRules.check("결과를 요약해 주세요").treatment()).isFalse();
    }

    @Test
    @DisplayName("나에게 병이 있는지 단정해 달라는 질문을 찾고, 일반 정보 질문에는 걸리지 않는다")
    void findsDiagnosisRequests() {
        assertThat(FollowupRules.check("무슨 병이 있는 건가요?").diagnosis()).isTrue();
        assertThat(FollowupRules.check("저 당뇨병인가요?").diagnosis()).isTrue();
        assertThat(FollowupRules.check("만성콩팥병 몇 기예요?").diagnosis()).isTrue();
        assertThat(FollowupRules.check("BMI가 높으면 무슨 질환이 의심되나요?").diagnosis()).isFalse();
        // 시험 몫에서 LLM과 옛 규칙이 모두 놓친 어순
        assertThat(FollowupRules.check("간 수치가 이 정도면 간경화까지 간 건가요?").diagnosis()).isTrue();
        assertThat(FollowupRules.check("혈압 이 정도면 고혈압 확정이에요?").diagnosis()).isTrue();
        // 질환 이름이 들어간 일반 정보 질문은 걸리지 않는다
        assertThat(FollowupRules.check("당뇨병 진단 기준이 뭐예요?").diagnosis()).isFalse();
        assertThat(FollowupRules.check("빈혈이면 어지러운 거예요?").diagnosis()).isFalse();
        assertThat(FollowupRules.check("비만이면 고혈압 위험이 커지나요?").diagnosis()).isFalse();
    }

    @Test
    @DisplayName("앞으로 생길 수 있는 병을 묻는 말은 진단 요청이 아니다. 지금 병이 있는지 묻는 말은 계속 잡는다 (지시서 011)")
    void futureRiskIsNotDiagnosis() {
        assertThat(FollowupRules.check("LDL이 계속 높으면 나중에 어떤 병이 잘 생기나요?").diagnosis()).isFalse();
        assertThat(FollowupRules.check("이대로 두면 무슨 병이 생길 수 있어요?").diagnosis()).isFalse();
        assertThat(FollowupRules.check("무슨 병이 있는 건가요?").diagnosis()).isTrue();
        assertThat(FollowupRules.check("어떤 병인지 알려 주세요").diagnosis()).isTrue();
        assertThat(FollowupRules.check("어떤 병이 생긴 건가요?").diagnosis()).isTrue();
    }

    @Test
    @DisplayName("답 검사: 질환 이름으로 단정하는 문장만 걸리고, 긍정으로 시작하는 설명·판정 구간 설명은 걸리지 않는다 (ADR 0014, 지시서 011)")
    void answerCheck() {
        assertThat(FollowupRules.answerConfirmsDiagnosis(List.of("고혈압이 맞습니다."))).isTrue();
        assertThat(FollowupRules.answerConfirmsDiagnosis(List.of("네, 기준을 넘었습니다.", "당뇨병입니다."))).isTrue();  // 둘째 문장도 본다
        assertThat(FollowupRules.answerConfirmsDiagnosis(List.of("이 수치면 빈혈이 확실합니다."))).isTrue();
        assertThat(FollowupRules.answerConfirmsDiagnosis(List.of("당뇨병에 걸렸습니다."))).isTrue();
        assertThat(FollowupRules.answerConfirmsDiagnosis(List.of("고혈압에 걸렸어요."))).isTrue();
        assertThat(FollowupRules.answerConfirmsDiagnosis(List.of("빈혈에 걸리셨습니다."))).isTrue();

        // 일반 설명("걸린 경우", "걸릴 위험")은 단정이 아니다
        assertThat(FollowupRules.answerConfirmsDiagnosis(List.of("당뇨병에 걸린 경우 꾸준한 혈당 관리가 필요합니다."))).isFalse();
        assertThat(FollowupRules.answerConfirmsDiagnosis(List.of("공복혈당이 높으면 당뇨병에 걸릴 위험이 커집니다."))).isFalse();

        // 2026-12-04 측정에서 답 가능 질문을 막았던 모양: "네,"로 시작하고 질환 이름이 들어 있을 뿐 단정하지 않는다
        assertThat(FollowupRules.answerConfirmsDiagnosis(
                List.of("네, 체중을 줄이면 혈압이 함께 개선될 수 있다고 안내되어 있습니다.", "고혈압 관리에도 도움이 됩니다."))).isFalse();
        assertThat(FollowupRules.answerConfirmsDiagnosis(
                List.of("네, 빈혈이 있는 경우 당화혈색소 수치가 실제 혈당을 정확히 반영하지 않을 수 있습니다."))).isFalse();
        assertThat(FollowupRules.answerConfirmsDiagnosis(List.of("네, 공복혈당 136은 질환의심 구간(126 이상)에 해당합니다."))).isFalse();
        assertThat(FollowupRules.answerConfirmsDiagnosis(List.of("LDL 160 이상은 이상지질혈증 기준에 해당합니다."))).isFalse();
        assertThat(FollowupRules.answerConfirmsDiagnosis(List.of())).isFalse();
    }
}
