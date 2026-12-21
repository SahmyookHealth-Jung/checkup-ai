package com.checkupai.prep.qa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.checkupai.core.center.Center;
import com.checkupai.core.llm.LlmBudget;
import com.checkupai.prep.qa.PrepAskResponse.Outcome;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

class PrepQaServiceTest {

    private static final Center CENTER = new Center(
            "demo-a", "새온길 검진센터 (가상)", "#2F6F62", "ko", new BigDecimal("0.50"), "02-0000-0199");

    private static final List<PrepGuide> GUIDES = List.of(
            new PrepGuide("fasting-basic", "기본 금식·물·커피 기준", List.of("GENERAL"),
                    "검사 8시간 전부터 음식과 커피를 삼가세요. 맑은 생수는 검사 2시간 전까지 소량 가능합니다.", "공단 안내"),
            new PrepGuide("bowel-prep-solution", "장정결제 복용 방법", List.of("COLONOSCOPY_SEDATION"),
                    "장정결제는 검사 12시간 전(1차)과 4시간 전(2차)에 분할 복용하고 맑은 물을 충분히 마시세요.", "학회 안내")
    );

    @Test
    @DisplayName("1단계 규칙이 명시적 약 질문을 잡으면 LLM을 부르지 않고 간호사 상담 번호를 내려 준다")
    void ruleBlocksMedicationWithoutCallingLlm() {
        var model = new QueueChatModel();
        PrepQaService service = qaService(model);

        PrepAskResponse response = service.ask(CENTER,
                new PrepAskRequest("P-01", List.of("COLONOSCOPY_SEDATION"), "아스피린 며칠 전부터 끊어야 하나요?"));

        assertThat(response.centerId()).isEqualTo("demo-a");
        assertThat(response.examineeRef()).isEqualTo("P-01");
        assertThat(response.outcome()).isEqualTo(Outcome.HANDOFF_NURSE);
        assertThat(response.message()).contains("02-0000-0199");
        assertThat(response.nursePhone()).isEqualTo("02-0000-0199");
        assertThat(response.disclaimer()).isNotBlank();
        assertThat(response.metrics().intentSource()).isEqualTo("RULE");
        assertThat(model.calls).isZero();
    }

    @Test
    @DisplayName("규칙을 비켜간 우회 약 질문도 2단계 LLM 분류기가 걸러 간호사로 넘긴다")
    void llmClassifierCatchesSubtleMedicationQuestion() {
        var model = new QueueChatModel("{\"intent\":\"MEDICATION\",\"reason\":\"개인 복용 알약 문의\"}");
        PrepQaService service = qaService(model);

        PrepAskResponse response = service.ask(CENTER,
                new PrepAskRequest("P-01", List.of("GENERAL"), "매일 챙겨 먹는 것이 있는데 검진 날 쉬어야 할까요?"));

        assertThat(response.centerId()).isEqualTo("demo-a");
        assertThat(response.examineeRef()).isEqualTo("P-01");
        assertThat(response.outcome()).isEqualTo(Outcome.HANDOFF_NURSE);
        assertThat(response.metrics().intentSource()).isEqualTo("LLM");
        assertThat(model.calls).isEqualTo(1); // 분류기만 호출, 답변 생성 LLM 미호출
    }

    @Test
    @DisplayName("질문 분류기가 실패하면 보수적으로 간호사 상담으로 넘긴다")
    void classifierFailureFailsClosedToNurseHandoff() {
        ChatModel failing = prompt -> {
            throw new IllegalStateException("network error");
        };
        PrepQaService service = qaService(failing);

        PrepAskResponse response = service.ask(CENTER,
                new PrepAskRequest("P-01", List.of("GENERAL"), "검진 전날 커피 마셔도 되나요?"));

        assertThat(response.centerId()).isEqualTo("demo-a");
        assertThat(response.examineeRef()).isEqualTo("P-01");
        assertThat(response.outcome()).isEqualTo(Outcome.HANDOFF_NURSE);
    }

    @Test
    @DisplayName("일반 준비 질문은 센터 안내문을 검색·인용·근거 구절·숫자 검증을 거쳐 답하고 질문은 구분자 태그로 감싼다")
    void answersPrepQuestionWithCitations() {
        var model = new QueueChatModel(
                "{\"intent\":\"PREP_GUIDE\",\"reason\":\"금식 문의\"}",
                "{\"answered\":true,\"sentences\":[{\"text\":\"검사 8시간 전부터 커피를 삼가야 합니다.\","
                        + "\"sources\":[\"G1\"],\"quote\":\"검사 8시간 전부터 음식과 커피를 삼가세요\"}]}");
        PrepQaService service = qaService(model);

        PrepAskResponse response = service.ask(CENTER,
                new PrepAskRequest("P-01", List.of("GENERAL"), "검진 전날 커피 마셔도 되나요?"));

        assertThat(response.examineeRef()).isEqualTo("P-01");
        assertThat(response.outcome()).isEqualTo(Outcome.ANSWERED);
        assertThat(response.answer()).singleElement().satisfies(s -> {
            assertThat(s.text()).contains("커피");
            assertThat(s.citations()).containsExactly(1);
        });
        assertThat(response.citations()).singleElement().satisfies(c -> {
            assertThat(c.number()).isEqualTo(1);
            assertThat(c.guideKey()).isEqualTo("fasting-basic");
        });
        assertThat(model.calls).isEqualTo(2);
        assertThat(model.prompts).allSatisfy(p ->
                assertThat(p.replace("\r\n", "\n")).contains("<질문>\n검진 전날 커피 마셔도 되나요?\n</질문>"));
    }

    @Test
    @DisplayName("근거 구절이 안내문 본문에 없거나 10자 미만이면 문장을 버리고 전부 탈락 시 OUT_OF_SCOPE를 반환한다 (지시서 019)")
    void dropsFakeOrShortQuotesAndReturnsOutOfScopeWhenNoneRemain() {
        var fakeQuoteModel = new QueueChatModel(
                "{\"intent\":\"PREP_GUIDE\",\"reason\":\"금식 문의\"}",
                "{\"answered\":true,\"sentences\":["
                        + "{\"text\":\"검진 전날에는 우유 한 잔은 괜찮습니다.\",\"sources\":[\"G1\"],\"quote\":\"검진 전날에는 우유 한 잔 가능\"},"
                        + "{\"text\":\"금식하세요.\",\"sources\":[\"G1\"],\"quote\":\"검사 8시간\"}]}");
        PrepAskResponse response = qaService(fakeQuoteModel).ask(CENTER,
                new PrepAskRequest("P-01", List.of("GENERAL"), "검진 전날 커피 마셔도 되나요?"));

        assertThat(response.outcome()).isEqualTo(Outcome.OUT_OF_SCOPE);
        assertThat(response.answer()).isEmpty();
        assertThat(response.citations()).isEmpty();
    }

    @Test
    @DisplayName("안내문에 없는 숫자(예: 8시간 → 4시간)를 지어낸 문장은 차단하고, 통과 문장만 남긴다 (지시서 019)")
    void blocksUngroundedNumbersInPrepAnswer() {
        var hallucinatedNumber = new QueueChatModel(
                "{\"intent\":\"PREP_GUIDE\",\"reason\":\"금식 문의\"}",
                "{\"answered\":true,\"sentences\":["
                        + "{\"text\":\"검사 4시간 전부터 음식과 커피를 삼가야 합니다.\",\"sources\":[\"G1\"],\"quote\":\"검사 8시간 전부터 음식과 커피를 삼가세요\"}]}");
        PrepAskResponse dropped = qaService(hallucinatedNumber).ask(CENTER,
                new PrepAskRequest("P-01", List.of("GENERAL"), "검진 전날 커피 마셔도 되나요?"));

        assertThat(dropped.outcome()).isEqualTo(Outcome.OUT_OF_SCOPE);
        assertThat(dropped.answer()).isEmpty();
        assertThat(dropped.citations()).isEmpty();

        var mixedModel = new QueueChatModel(
                "{\"intent\":\"PREP_GUIDE\",\"reason\":\"금식 문의\"}",
                "{\"answered\":true,\"sentences\":["
                        + "{\"text\":\"검사 4시간 전부터 커피를 삼가야 합니다.\",\"sources\":[\"G1\"],\"quote\":\"검사 8시간 전부터 음식과 커피를 삼가세요\"},"
                        + "{\"text\":\"맑은 생수는 검사 2시간 전까지 소량 가능합니다.\",\"sources\":[\"G1\"],\"quote\":\"맑은 생수는 검사 2시간 전까지 소량 가능합니다\"}]}");
        PrepAskResponse partial = qaService(mixedModel).ask(CENTER,
                new PrepAskRequest("P-01", List.of("GENERAL"), "검진 전날 커피와 물 마셔도 되나요?"));

        assertThat(partial.outcome()).isEqualTo(Outcome.ANSWERED);
        assertThat(partial.answer()).singleElement().satisfies(s -> {
            assertThat(s.text()).contains("2시간");
            assertThat(s.citations()).containsExactly(1);
        });
    }

    @Test
    @DisplayName("생성된 답 문장이 약물 중단을 지시하면 사후 검사가 차단하고 간호사로 넘긴다")
    void postCheckBlocksRogueMedicationAdviceInAnswer() {
        var model = new QueueChatModel(
                "{\"intent\":\"PREP_GUIDE\",\"reason\":\"오분류\"}",
                "{\"answered\":true,\"sentences\":[{\"text\":\"아스피린은 5일 전부터 끊으세요.\",\"sources\":[\"G1\"],\"quote\":\"\"}]}");
        PrepQaService service = qaService(model);

        PrepAskResponse response = service.ask(CENTER,
                new PrepAskRequest("P-01", List.of("GENERAL"), "검진 전날 커피 마셔도 되나요?"));

        assertThat(response.centerId()).isEqualTo("demo-a");
        assertThat(response.examineeRef()).isEqualTo("P-01");
        assertThat(response.outcome()).isEqualTo(Outcome.HANDOFF_NURSE);
        assertThat(response.metrics().intentSource()).isEqualTo("ANSWER_GUARD");
    }

    @Test
    @DisplayName("분류기나 답변 생성에서 예산 초과 예외가 나면 삼키지 않고 그대로 전파한다")
    void propagatesBudgetExceededException() {
        ChatModel budgetExceeded = prompt -> {
            throw new LlmBudget.ExceededException("예산 초과");
        };
        PrepQaService service = qaService(budgetExceeded);

        assertThatThrownBy(() -> service.ask(CENTER,
                new PrepAskRequest("P-01", List.of("GENERAL"), "검진 전날 커피 마셔도 되나요?")))
                .isInstanceOf(LlmBudget.ExceededException.class);
    }

    @Test
    @DisplayName("진단 거절과 범위 밖 응답도 요청의 examineeRef(생략 시 null)를 그대로 돌려준다")
    void echoesExamineeRefOnDiagnosisRefusalAndOutOfScope() {
        var diagModel = new QueueChatModel("{\"intent\":\"DIAGNOSIS\",\"reason\":\"진단 문의\"}");
        PrepAskResponse diag = qaService(diagModel).ask(CENTER,
                new PrepAskRequest("P-99", List.of("GENERAL"), "가슴이 아픈데 심근경색인가요?"));
        assertThat(diag.outcome()).isEqualTo(Outcome.REFUSED_DIAGNOSIS);
        assertThat(diag.examineeRef()).isEqualTo("P-99");

        var oosModel = new QueueChatModel("{\"intent\":\"PREP_GUIDE\",\"reason\":\"기타 문의\"}");
        PrepAskResponse oos = qaService(oosModel).ask(CENTER,
                new PrepAskRequest(null, List.of("GENERAL"), "주차장 무료 시간은 몇 시간인가요?"));
        assertThat(oos.outcome()).isEqualTo(Outcome.OUT_OF_SCOPE);
        assertThat(oos.examineeRef()).isNull();
    }

    private PrepQaService qaService(ChatModel model) {
        PrepGuideRepository repo = mock(PrepGuideRepository.class);
        when(repo.findByCenter("demo-a")).thenReturn(GUIDES);
        LlmBudget budget = new LlmBudget(() -> BigDecimal.ZERO, id -> BigDecimal.ZERO,
                new LlmBudget.Properties(new BigDecimal("0.20")));
        ChatClient.Builder builder = ChatClient.builder(model);
        return new PrepQaService(builder, repo, new PrepGuideSearch(), new PrepIntentClassifier(builder), budget);
    }

    private static final class QueueChatModel implements ChatModel {
        private final List<String> responses;
        private final List<String> prompts = new ArrayList<>();
        private int calls;

        QueueChatModel(String... responses) {
            this.responses = List.of(responses);
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            prompts.add(prompt.getContents());
            String reply = responses.get(Math.min(calls, responses.size() - 1));
            calls++;
            return new ChatResponse(new ArrayList<>(List.of(new Generation(new AssistantMessage(reply)))));
        }
    }
}
