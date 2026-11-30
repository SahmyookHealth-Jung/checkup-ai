package com.checkupai.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.checkupai.core.center.CenterApiKey;
import com.checkupai.core.center.CurrentCenter;
import com.checkupai.report.explanation.ExplanationService;
import com.checkupai.report.extraction.CheckupReport;
import com.checkupai.report.extraction.ExtractionResult;
import com.checkupai.report.extraction.ItemCode;
import com.checkupai.report.extraction.ReportItem;
import java.math.BigDecimal;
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
 * 결과 해설 API({@code POST /api/v1/results/explain}), {@code llm_call_log.center_id} 기록, 센터별 하루 예산 429 차단 통합 테스트.
 * 유료 API를 부르지 않도록 {@link ChatModel}만 스텁으로 바꾸고 나머지(인터셉터·예산·어드바이저·DB V7)는 실제로 실행한다.
 */
@Tag("integration")
@SpringBootTest
class CenterExplainApiIT {

    private static final String EXPLAIN_REQUEST = """
            {
              "examineeRef": "A-0001",
              "sex": "F",
              "age": 52,
              "exams": [
                {
                  "date": "2026-11-20",
                  "items": [
                    { "code": "CH214", "value": "131", "unit": "mg/dL" }
                  ]
                }
              ]
            }
            """;

    @TestConfiguration
    static class StubChatModelConfig {
        @Bean
        @Primary
        ChatModel stubChatModel() {
            return new ChatModel() {
                @Override
                public ChatResponse call(Prompt prompt) {
                    var metadata = ChatResponseMetadata.builder()
                            .model("claude-haiku-5-5")
                            .usage(new DefaultUsage(100, 50))
                            .build();
                    String json = """
                            {"items":[{"itemCode":"FASTING_GLUCOSE","sentences":[
                              {"text":"공복혈당 131 mg/dL은 판정기준의 126 이상 구간입니다.","sources":["S1"]}]}]}
                            """;
                    return new ChatResponse(List.of(new Generation(new AssistantMessage(json))), metadata);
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
    ExplanationService explanationService;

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
    @DisplayName("해설 API 호출은 llm_call_log에 center_id=demo-a를 남기고, PDF 경로 호출은 center_id가 NULL이다")
    void recordsCenterIdForApiAndNullForPdfPath() throws Exception {
        String validKey = issueTestKey("demo-a");

        mockMvc.perform(post("/api/v1/results/explain")
                        .header(CenterAuthConfig.HEADER_NAME, validKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(EXPLAIN_REQUEST))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.centerId").value("demo-a"))
                .andExpect(jsonPath("$.examineeRef").value("A-0001"))
                .andExpect(jsonPath("$.examDate").value("2026-11-20"))
                .andExpect(jsonPath("$.explanation.disclaimer").isNotEmpty());
        assertThat(CurrentCenter.get()).isEmpty();

        Integer apiLogCount = jdbc.queryForObject(
                "SELECT count(*) FROM llm_call_log WHERE called_at >= ? AND center_id = 'demo-a'",
                Integer.class, Timestamp.from(testStartedAt));
        assertThat(apiLogCount).isEqualTo(1);

        // PDF 경로(CurrentCenter 없음) 호출은 center_id가 NULL로 남는다
        var pdfReport = new CheckupReport(null, CheckupReport.ExamType.GENERAL, CheckupReport.Sex.FEMALE, 52,
                List.of(new ReportItem(ItemCode.FASTING_GLUCOSE, "공복혈당", "131", "mg/dL", null, null)));
        explanationService.explain(new ExtractionResult(pdfReport, null, null, List.of()));

        Integer nullLogCount = jdbc.queryForObject(
                "SELECT count(*) FROM llm_call_log WHERE called_at >= ? AND center_id IS NULL",
                Integer.class, Timestamp.from(testStartedAt));
        assertThat(nullLogCount).isEqualTo(1);
    }

    @Test
    @DisplayName("센터 오늘 비용이 daily_budget_usd 이상이면 해설 API는 429로 막는다")
    void returnsTooManyRequestsWhenCenterBudgetExceeded() throws Exception {
        String validKey = issueTestKey("demo-a");
        jdbc.update("""
                        INSERT INTO llm_call_log (called_at, feature, model, input_tokens, output_tokens, latency_ms,
                                                  cost_usd, status, error_type, redactions, center_id)
                        VALUES (?, 'report.explanation', 'claude-haiku-5-5', 1000, 500, 100, ?, 'SUCCESS', NULL, '{}'::jsonb, 'demo-a')
                        """,
                Timestamp.from(Instant.now()), new BigDecimal("0.50"));

        mockMvc.perform(post("/api/v1/results/explain")
                        .header(CenterAuthConfig.HEADER_NAME, validKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(EXPLAIN_REQUEST))
                .andExpect(status().isTooManyRequests());
        assertThat(CurrentCenter.get()).isEmpty();
    }
}
