package com.checkupai.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.checkupai.core.center.CenterApiKey;
import com.checkupai.core.center.CurrentCenter;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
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
 * 기능 3 3단계(준비 코치) 통합 테스트: Flyway V10·V11, {@code /api/v1/prep/schedule}, {@code /api/v1/prep/ask}.
 * 유료 API 호출 없이 {@link ChatModel} 스텁으로 전체 스프링 스택·DB·호출 기록(center_id)을 검증한다.
 */
@Tag("integration")
@SpringBootTest
class PrepApiIT {

    @TestConfiguration
    static class StubChatModelConfig {
        @Bean
        @Primary
        ChatModel stubPrepChatModel() {
            return new ChatModel() {
                @Override
                public ChatResponse call(Prompt prompt) {
                    var metadata = ChatResponseMetadata.builder()
                            .model("claude-haiku-5-5")
                            .usage(new DefaultUsage(100, 40))
                            .build();
                    String content = prompt.getContents();
                    String reply = content.contains("안전 분류기")
                            ? "{\"intent\":\"PREP_GUIDE\",\"reason\":\"금식 문의\"}"
                            : "{\"answered\":true,\"sentences\":[{\"text\":\"검사 8시간 전부터 커피와 음식을 삼가야 합니다.\",\"sources\":[\"G1\"],"
                                    + "\"quote\":\"검사 8시간 전부터 음식, 블랙커피를 포함한 모든 음료\"}]}";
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

    @Autowired
    DataSource dataSource;

    private MockMvc mockMvc;
    private Instant testStartedAt;
    private final List<String> issuedHashes = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        testStartedAt = Instant.now().minusSeconds(1);
    }

    @AfterEach
    void cleanUp() {
        for (String hash : issuedHashes) {
            jdbc.update("DELETE FROM center_api_key WHERE key_hash = ?", hash);
        }
        issuedHashes.clear();
        jdbc.update("DELETE FROM llm_call_log WHERE called_at >= ?", Timestamp.from(testStartedAt));
        CurrentCenter.clear();
    }

    private String issueTestKey(String centerId) throws Exception {
        try (Connection conn = dataSource.getConnection()) {
            String rawKey = CenterKeyIssuer.issue(conn, centerId);
            issuedHashes.add(CenterApiKey.sha256Hex(rawKey));
            return rawKey;
        }
    }

    @Test
    @DisplayName("V10·V11이 적용되어 demo-a 준비 일정 API가 금식 규칙을 -12h로 병합해 돌려준다")
    void scheduleApiMergesRulesFromDb() throws Exception {
        Integer ruleCount = jdbc.queryForObject(
                "SELECT count(*) FROM center_prep_rule WHERE center_id = 'demo-a'", Integer.class);
        Integer guideCount = jdbc.queryForObject(
                "SELECT count(*) FROM center_prep_guide WHERE center_id = 'demo-a'", Integer.class);
        assertThat(ruleCount).isGreaterThanOrEqualTo(25);
        assertThat(guideCount).isEqualTo(9);

        String validKey = issueTestKey("demo-a");
        String payload = """
                {
                  "examineeRef": "PREP-001",
                  "examDateTime": "2026-12-10T09:00",
                  "examCodes": ["GENERAL", "EGD_SEDATION", "COLONOSCOPY_SEDATION"]
                }
                """;

        mockMvc.perform(post("/api/v1/prep/schedule")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/prep/schedule")
                        .header(CenterAuthConfig.HEADER_NAME, validKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.centerId").value("demo-a"))
                .andExpect(jsonPath("$.nursePhone").value("02-0000-0199"))
                .andExpect(jsonPath("$.timeline[?(@.ruleGroup=='FASTING_FOOD')].offsetHours").value(-12))
                .andExpect(jsonPath("$.disclaimer").isNotEmpty());
    }

    @Test
    @DisplayName("약 질문은 LLM 호출 없이 간호사 번호로 넘기고, 일반 준비 질문은 센터 안내문을 인용하며 center_id를 기록한다")
    void askApiBlocksMedicationAndAnswersGeneralPrep() throws Exception {
        String validKey = issueTestKey("demo-a");

        // 1. 약 질문 → HANDOFF_NURSE, LLM 호출 0회
        mockMvc.perform(post("/api/v1/prep/ask")
                        .header(CenterAuthConfig.HEADER_NAME, validKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "examineeRef": "PREP-001", "examCodes": ["COLONOSCOPY_SEDATION"],
                                  "question": "아스피린 며칠 전부터 끊어야 하나요?" }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("HANDOFF_NURSE"))
                .andExpect(jsonPath("$.nursePhone").value("02-0000-0199"))
                .andExpect(jsonPath("$.metrics.intentSource").value("RULE"));

        Integer callsAfterMed = jdbc.queryForObject(
                "SELECT count(*) FROM llm_call_log WHERE called_at >= ?", Integer.class, Timestamp.from(testStartedAt));
        assertThat(callsAfterMed).isZero();

        // 2. 일반 준비 질문 → ANSWERED + 인용 + llm_call_log.center_id='demo-a'
        mockMvc.perform(post("/api/v1/prep/ask")
                        .header(CenterAuthConfig.HEADER_NAME, validKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "examineeRef": "PREP-001", "examCodes": ["GENERAL"],
                                  "question": "검진 전날 커피 마셔도 되나요?" }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("ANSWERED"))
                .andExpect(jsonPath("$.citations.length()").value(1))
                .andExpect(jsonPath("$.disclaimer").isNotEmpty());

        Integer centerCalls = jdbc.queryForObject(
                "SELECT count(*) FROM llm_call_log WHERE called_at >= ? AND center_id = 'demo-a'",
                Integer.class, Timestamp.from(testStartedAt));
        assertThat(centerCalls).isEqualTo(2); // intent + answer
    }
}
