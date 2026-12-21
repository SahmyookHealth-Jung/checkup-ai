package com.checkupai.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.checkupai.core.center.CurrentCenter;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * 기능 3 5단계(센터 이름 웹 데모) 통합 테스트 (지시서 009).
 * Flyway V14({@code center_demo_sample}), {@code /api/web/**}, {@code /c/{centerId}}를 검증한다.
 */
@Tag("integration")
@SpringBootTest
class CenterWebApiIT {

    @TestConfiguration
    static class StubChatModelConfig {
        @Bean
        @Primary
        ChatModel stubWebChatModel() {
            return new ChatModel() {
                @Override
                public ChatResponse call(Prompt prompt) {
                    var metadata = ChatResponseMetadata.builder()
                            .model("claude-haiku-5-5")
                            .usage(new DefaultUsage(100, 40))
                            .build();
                    String content = prompt.getContents();
                    String reply = content.contains("안전 분류기")
                            ? "{\"intent\":\"PREP_GUIDE\",\"reason\":\"물 섭취 문의\"}"
                            : "{\"answered\":true,\"sentences\":[{\"text\":\"검사 2시간 전부터는 물도 드시지 마세요.\",\"sources\":[\"G1\"]}]}";
                    return new ChatResponse(List.of(new Generation(new AssistantMessage(reply))), metadata);
                }

                @Override
                public ChatOptions getOptions() {
                    return ChatOptions.builder().model("claude-haiku-5-5").build();
                }
            };
        }
    }

    @Autowired
    WebApplicationContext webApplicationContext;

    @Autowired
    JdbcTemplate jdbc;

    private MockMvc mockMvc;
    private Instant testStartedAt;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        testStartedAt = Instant.now().minusSeconds(1);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM llm_call_log WHERE called_at >= ?", Timestamp.from(testStartedAt));
        CurrentCenter.clear();
    }

    @Test
    @DisplayName("/api/web/centers에 A·B 두 센터가 있고, A와 B의 profile이 서로 다르다")
    void centersAndDistinctProfiles() throws Exception {
        mockMvc.perform(get("/api/web/centers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value("demo-a"))
                .andExpect(jsonPath("$[1].id").value("demo-b"));

        mockMvc.perform(get("/api/web/demo-a/profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("새온길 검진센터 (가상)"))
                .andExpect(jsonPath("$.brandColor").value("#2F6F62"))
                .andExpect(jsonPath("$.nursePhone").value("02-0000-0199"))
                .andExpect(jsonPath("$.exams[0].code").value("GENERAL"))
                .andExpect(jsonPath("$.samples.length()").value(3));

        mockMvc.perform(get("/api/web/demo-b/profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("바름들 건강검진센터 (가상)"))
                .andExpect(jsonPath("$.brandColor").value("#3D5A99"))
                .andExpect(jsonPath("$.nursePhone").value("02-0000-0299"))
                .andExpect(jsonPath("$.exams[0].code").value("chk_basic"))
                .andExpect(jsonPath("$.samples.length()").value(3));

        // 정적 화면 라우팅
        mockMvc.perform(get("/c/demo-a")).andExpect(status().isOk());
        mockMvc.perform(get("/c/demo-b")).andExpect(status().isOk());
        mockMvc.perform(get("/c/no-such")).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("B의 웹 일정에 DAY_BEFORE_CHECK가 있고, 같은 샘플 s1이 A·B에서 다른 진료과 카드로 나온다")
    void scheduleAndSampleCareCardsDifferByCenter() throws Exception {
        mockMvc.perform(post("/api/web/demo-b/prep/schedule")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "examDateTime": "2026-12-10T08:30", "examCodes": ["chk_basic", "us_abdomen"] }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.centerId").value("demo-b"))
                .andExpect(jsonPath("$.nursePhone").value("02-0000-0299"))
                .andExpect(jsonPath("$.timeline[*].ruleGroup", hasItem("DAY_BEFORE_CHECK")));

        mockMvc.perform(get("/api/web/demo-a/samples/s1/care-cards"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sample.key").value("s1"))
                .andExpect(jsonPath("$.cards.length()").value(3))
                .andExpect(jsonPath("$.cards[0].departmentCode").value("CARDIO"));

        mockMvc.perform(get("/api/web/demo-b/samples/s1/care-cards"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sample.key").value("s1"))
                .andExpect(jsonPath("$.cards.length()").value(1))
                .andExpect(jsonPath("$.cards[0].departmentCode").value("IM"));
    }

    @Test
    @DisplayName("없는 센터·샘플은 404, 200자 초과 질문·다른 센터 검사 코드는 400이며 질문 원문을 되풀이하지 않는다")
    void notFoundAndValidationErrors() throws Exception {
        mockMvc.perform(get("/api/web/unknown-center/profile"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/web/demo-a/samples/no-such/care-cards"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/web/unknown-center/prep/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"examCodes\":[\"GENERAL\"],\"question\":\"물 마셔도 되나요?\"}"))
                .andExpect(status().isNotFound());

        String longSecret = "비밀질문테스트".repeat(35); // > 200자
        mockMvc.perform(post("/api/web/demo-a/prep/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"examCodes\":[\"GENERAL\"],\"question\":\"" + longSecret + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(not(containsString("비밀질문테스트"))));

        // B의 검사 코드를 A로 보내면 400
        mockMvc.perform(post("/api/web/demo-a/prep/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"examCodes\":[\"chk_basic\"],\"question\":\"물 마셔도 되나요?\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(not(containsString("물 마셔도 되나요?"))));

        // A의 검사 코드를 B로 보내면 400
        mockMvc.perform(post("/api/web/demo-b/prep/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"examCodes\":[\"GENERAL\"],\"question\":\"물 마셔도 되나요?\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("웹 질문 호출이 llm_call_log.center_id에 해당 센터로 기록되고 CurrentCenter는 해제된다")
    void webAskLogsCenterIdAndClearsCurrentCenter() throws Exception {
        mockMvc.perform(post("/api/web/demo-b/prep/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "examCodes": ["chk_basic"], "question": "검사 몇 시간 전부터 물을 마시면 안 되나요?" }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.centerId").value("demo-b"))
                .andExpect(jsonPath("$.outcome").value("ANSWERED"))
                .andExpect(jsonPath("$.nursePhone").value("02-0000-0299"))
                .andExpect(jsonPath("$.citations.length()").value(1));

        Integer calls = jdbc.queryForObject(
                "SELECT count(*) FROM llm_call_log WHERE called_at >= ? AND center_id = 'demo-b'",
                Integer.class, Timestamp.from(testStartedAt));
        assertThat(calls).isEqualTo(2); // intent + answer
        assertThat(CurrentCenter.get()).isEmpty();
    }

    @Test
    @DisplayName("센터 예산이 소진돼도 RULE 차단 질문은 200 안전 안내를 돌려주고, LLM이 필요한 일반 질문은 429를 반환한다 (지시서 020)")
    void exhaustedCenterBudgetAllowsRuleGuardrailButBlocksLlmAsk() throws Exception {
        // demo-b의 하루 예산($0.30)을 채워 넣는다
        jdbc.update("""
                INSERT INTO llm_call_log (called_at, feature, model, input_tokens, output_tokens, latency_ms, cost_usd, status, center_id)
                VALUES (?, 'prep.qa.answer', 'claude-haiku-5-5', 1000, 500, 100, 0.30000000, 'SUCCESS', 'demo-b')
                """, Timestamp.from(Instant.now()));

        // 1. 1단계 결정적 규칙(RULE, LLM 호출 0회)으로 막히는 약물 질문은 예산 소진 시에도 200 안전 안내 응답
        mockMvc.perform(post("/api/web/demo-b/prep/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "examCodes": ["chk_basic"], "question": "아스피린 며칠 전부터 끊어야 하나요?" }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("HANDOFF_NURSE"))
                .andExpect(jsonPath("$.metrics.intentSource").value("RULE"))
                .andExpect(jsonPath("$.nursePhone").value("02-0000-0299"));

        // 2. LLM 호출이 필요한 일반 준비 질문은 429 반환
        mockMvc.perform(post("/api/web/demo-b/prep/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "examCodes": ["chk_basic"], "question": "검사 몇 시간 전부터 물을 마시면 안 되나요?" }
                                """))
                .andExpect(status().isTooManyRequests());
    }
}
