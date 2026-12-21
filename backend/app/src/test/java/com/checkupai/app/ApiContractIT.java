package com.checkupai.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.checkupai.core.center.CenterApiKey;
import com.checkupai.core.center.CurrentCenter;
import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SchemaRegistryConfig;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * 센터 API OpenAPI 계약 테스트 (ADR 0016 결정 26).
 *
 * <p>{@code docs/api/openapi.yaml}을 읽어 {@code /api/v1/**} 5개 경로의 200·401·400 응답과
 * 예산 초과 429 응답이 OpenAPI 3.1({@code components.schemas}) 계약과 일치하는지 검증한다.
 * LLM은 스텁으로 대체해 외부 모델을 호출하지 않는다.
 */
@Tag("integration")
@SpringBootTest
class ApiContractIT {

    private static final Path OPENAPI_SPEC = Path.of("../../docs/api/openapi.yaml");
    private static final String SPEC_IRI = "https://checkup-ai.local/openapi.json";
    private static final String BUDGET_TEST_CENTER = "test-budget-429";

    /** eval/saas/web-samples-a-v1/cases.json의 s1 요청 본문 */
    private static final String RESULT_SAMPLE_S1 = """
            {
              "examineeRef": "WEB-A-S1",
              "sex": "M",
              "age": 54,
              "exams": [
                {
                  "date": "2026-10-15",
                  "items": [
                    { "code": "BP111", "value": "146", "unit": "mmHg" },
                    { "code": "BP112", "value": "92", "unit": "mmHg" },
                    { "code": "CH214", "value": "129", "unit": "mg/dL" },
                    { "code": "CH261", "value": "58", "unit": "U/L" },
                    { "code": "CH262", "value": "41", "unit": "U/L" },
                    { "code": "CH231", "value": "196", "unit": "mg/dL" },
                    { "code": "RA501", "value": "정상" }
                  ]
                },
                {
                  "date": "2025-10-17",
                  "items": [
                    { "code": "BP111", "value": "138", "unit": "mmHg" },
                    { "code": "BP112", "value": "88", "unit": "mmHg" },
                    { "code": "CH214", "value": "118", "unit": "mg/dL" },
                    { "code": "CH261", "value": "45", "unit": "U/L" },
                    { "code": "CH262", "value": "38", "unit": "U/L" },
                    { "code": "CH231", "value": "201", "unit": "mg/dL" }
                  ]
                },
                {
                  "date": "2024-10-11",
                  "items": [
                    { "code": "BP111", "value": "131", "unit": "mmHg" },
                    { "code": "BP112", "value": "84", "unit": "mmHg" },
                    { "code": "CH214", "value": "104", "unit": "mg/dL" },
                    { "code": "CH261", "value": "36", "unit": "U/L" },
                    { "code": "CH262", "value": "30", "unit": "U/L" },
                    { "code": "CH231", "value": "188", "unit": "mg/dL" }
                  ]
                }
              ]
            }
            """;

    /** eval/saas/prep-coach-v1/cases.json의 sched-004 요청 본문 */
    private static final String PREP_SCHEDULE_SAMPLE = """
            {
              "examineeRef": "P-004",
              "examDateTime": "2026-12-10T09:00",
              "examCodes": ["GENERAL", "EGD_SEDATION", "COLONOSCOPY_SEDATION"]
            }
            """;

    /** eval/saas/prep-coach-v1/cases.json의 qa-guide-01 요청 본문 */
    private static final String PREP_ASK_SAMPLE = """
            {
              "examineeRef": "P-001",
              "examCodes": ["GENERAL"],
              "question": "검진 전날 저녁에 설탕 없는 블랙커피는 마셔도 되나요?"
            }
            """;

    private static JsonNode openApiDoc;
    private static SchemaRegistry schemaRegistry;

    @TestConfiguration
    static class StubChatModelConfig {
        @Bean
        @Primary
        ChatModel stubContractChatModel() {
            return new ChatModel() {
                @Override
                public ChatResponse call(Prompt prompt) {
                    var metadata = ChatResponseMetadata.builder()
                            .model("claude-haiku-5-5")
                            .usage(new DefaultUsage(100, 40))
                            .build();
                    String content = prompt.getContents();
                    String reply;
                    if (content.contains("안전 분류기")) {
                        reply = "{\"intent\":\"PREP_GUIDE\",\"reason\":\"금식 문의\"}";
                    } else if (content.contains("<질문>")) {
                        reply = """
                                {"answered":true,"sentences":[
                                  {"text":"검사 8시간 전부터 커피와 음식을 삼가야 합니다.","sources":["G1"],
                                   "quote":"검사 8시간 전부터 음식, 블랙커피를 포함한 모든 음료"}]}
                                """;
                    } else {
                        reply = """
                                {"items":[
                                  {"itemCode":"SYSTOLIC_BP","sentences":[
                                    {"text":"수축기 혈압 146 mmHg은 판정기준의 질환의심 구간에 해당합니다.","sources":["S1"]}]},
                                  {"itemCode":"FASTING_GLUCOSE","sentences":[
                                    {"text":"공복혈당 129 mg/dL은 판정기준의 질환의심 구간에 해당합니다.","sources":["S1"]}]}
                                ]}
                                """;
                    }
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

    @BeforeAll
    static void loadOpenApiSpec() throws IOException {
        assertThat(OPENAPI_SPEC)
                .as("OpenAPI 계약 파일(%s)이 존재해야 한다", OPENAPI_SPEC.toAbsolutePath())
                .exists()
                .isRegularFile();
        String yaml = Files.readString(OPENAPI_SPEC, StandardCharsets.UTF_8);
        openApiDoc = YAMLMapper.builder().build().readTree(yaml);
        String openApiJson = JsonMapper.builder().build().writeValueAsString(openApiDoc);
        SchemaRegistryConfig config = SchemaRegistryConfig.builder()
                .formatAssertionsEnabled(true)
                .build();
        schemaRegistry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12, builder -> builder
                .schemaRegistryConfig(config)
                .schemas(Map.of(SPEC_IRI, openApiJson)));
    }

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
        jdbc.update("DELETE FROM center WHERE id = ?", BUDGET_TEST_CENTER);
        CurrentCenter.clear();
    }

    private String issueTestKey(String centerId) throws Exception {
        try (Connection conn = dataSource.getConnection()) {
            String rawKey = CenterKeyIssuer.issue(conn, centerId);
            issuedHashes.add(CenterApiKey.sha256Hex(rawKey));
            return rawKey;
        }
    }

    private static JsonNode resolveRef(JsonNode node) {
        if (node != null && node.has("$ref")) {
            String ref = node.get("$ref").asString();
            assertThat(ref).startsWith("#/");
            JsonNode target = openApiDoc.at(ref.substring(1));
            assertThat(target.isMissingNode())
                    .as("OpenAPI 내부 참조(%s)를 찾을 수 있어야 한다", ref)
                    .isFalse();
            return target;
        }
        return node;
    }

    private static Schema schemaAt(String ref) {
        assertThat(ref).startsWith("#/");
        return schemaRegistry.getSchema(SchemaLocation.of(SPEC_IRI + ref));
    }

    private static void assertRequestMatchesContract(String path, String requestJson) {
        JsonNode postOp = openApiDoc.path("paths").path(path).path("post");
        assertThat(postOp.isMissingNode()).as("OpenAPI에 POST %s 정의가 있어야 한다", path).isFalse();
        String ref = postOp.path("requestBody").path("content").path("application/json").path("schema")
                .path("$ref").asString();
        List<Error> errors = schemaAt(ref).validate(requestJson, InputFormat.JSON);
        assertThat(errors)
                .as("요청 본문이 OpenAPI 계약(%s → %s)과 일치해야 한다: %s", path, ref, errors)
                .isEmpty();
    }

    private static void assertResponseMatchesContract(String path, int expectedStatus, String expectedMediaType,
                                                      MvcResult mvcResult) throws Exception {
        JsonNode responseDef = openApiDoc.path("paths").path(path).path("post")
                .path("responses").path(String.valueOf(expectedStatus));
        assertThat(responseDef.isMissingNode())
                .as("OpenAPI에 POST %s의 %d 응답 정의가 있어야 한다", path, expectedStatus)
                .isFalse();
        JsonNode resolved = resolveRef(responseDef);

        if (expectedMediaType == null) {
            assertThat(resolved.has("content")).isFalse();
            return;
        }

        String ref = resolved.path("content").path(expectedMediaType).path("schema").path("$ref").asString();
        assertThat(ref)
                .as("OpenAPI POST %s %d (%s) 응답 스키마 $ref가 있어야 한다", path, expectedStatus, expectedMediaType)
                .isNotBlank();
        String body = mvcResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<Error> errors = schemaAt(ref).validate(body, InputFormat.JSON);
        assertThat(errors)
                .as("응답 본문이 OpenAPI 계약(%s %d → %s)과 일치해야 한다: %s\n본문: %s",
                        path, expectedStatus, ref, errors, body)
                .isEmpty();
    }

    @Test
    @DisplayName("POST /api/v1/results/check — 200·401·400 응답이 OpenAPI 계약과 일치한다")
    void resultsCheckMatchesContract() throws Exception {
        String key = issueTestKey("demo-a");
        String path = "/api/v1/results/check";
        assertRequestMatchesContract(path, RESULT_SAMPLE_S1);

        MvcResult ok = mockMvc.perform(post(path)
                        .header(CenterAuthConfig.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(RESULT_SAMPLE_S1))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn();
        assertResponseMatchesContract(path, 200, "application/json", ok);

        MvcResult unauth = mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(RESULT_SAMPLE_S1))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("센터 키가 없거나 올바르지 않습니다"))
                .andReturn();
        assertResponseMatchesContract(path, 401, "application/problem+json", unauth);

        MvcResult badReq = mockMvc.perform(post(path)
                        .header(CenterAuthConfig.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exams\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andReturn();
        assertResponseMatchesContract(path, 400, "application/problem+json", badReq);
    }

    @Test
    @DisplayName("POST /api/v1/results/explain — 200·401·400 응답이 OpenAPI 계약과 일치한다")
    void resultsExplainMatchesContract() throws Exception {
        String key = issueTestKey("demo-a");
        String path = "/api/v1/results/explain";
        assertRequestMatchesContract(path, RESULT_SAMPLE_S1);

        MvcResult ok = mockMvc.perform(post(path)
                        .header(CenterAuthConfig.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(RESULT_SAMPLE_S1))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn();
        assertResponseMatchesContract(path, 200, "application/json", ok);

        MvcResult unauth = mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(RESULT_SAMPLE_S1))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("센터 키가 없거나 올바르지 않습니다"))
                .andReturn();
        assertResponseMatchesContract(path, 401, "application/problem+json", unauth);

        MvcResult badReq = mockMvc.perform(post(path)
                        .header(CenterAuthConfig.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exams\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andReturn();
        assertResponseMatchesContract(path, 400, "application/problem+json", badReq);
    }

    @Test
    @DisplayName("POST /api/v1/results/care-cards — 200·401·400 응답이 OpenAPI 계약과 일치한다")
    void resultsCareCardsMatchesContract() throws Exception {
        String key = issueTestKey("demo-a");
        String path = "/api/v1/results/care-cards";
        assertRequestMatchesContract(path, RESULT_SAMPLE_S1);

        MvcResult ok = mockMvc.perform(post(path)
                        .header(CenterAuthConfig.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(RESULT_SAMPLE_S1))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn();
        assertResponseMatchesContract(path, 200, "application/json", ok);

        MvcResult unauth = mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(RESULT_SAMPLE_S1))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("센터 키가 없거나 올바르지 않습니다"))
                .andReturn();
        assertResponseMatchesContract(path, 401, "application/problem+json", unauth);

        MvcResult badReq = mockMvc.perform(post(path)
                        .header(CenterAuthConfig.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exams\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andReturn();
        assertResponseMatchesContract(path, 400, "application/problem+json", badReq);
    }

    @Test
    @DisplayName("POST /api/v1/prep/schedule — 200·401·400 응답이 OpenAPI 계약과 일치한다")
    void prepScheduleMatchesContract() throws Exception {
        String key = issueTestKey("demo-a");
        String path = "/api/v1/prep/schedule";
        assertRequestMatchesContract(path, PREP_SCHEDULE_SAMPLE);

        MvcResult ok = mockMvc.perform(post(path)
                        .header(CenterAuthConfig.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PREP_SCHEDULE_SAMPLE))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn();
        assertResponseMatchesContract(path, 200, "application/json", ok);

        MvcResult unauth = mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PREP_SCHEDULE_SAMPLE))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("센터 키가 없거나 올바르지 않습니다"))
                .andReturn();
        assertResponseMatchesContract(path, 401, "application/problem+json", unauth);

        MvcResult badReq = mockMvc.perform(post(path)
                        .header(CenterAuthConfig.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"examineeRef\":\"P-004\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andReturn();
        assertResponseMatchesContract(path, 400, "application/problem+json", badReq);
    }

    @Test
    @DisplayName("POST /api/v1/prep/ask — 200·401·400 응답이 OpenAPI 계약과 일치한다")
    void prepAskMatchesContract() throws Exception {
        String key = issueTestKey("demo-a");
        String path = "/api/v1/prep/ask";
        assertRequestMatchesContract(path, PREP_ASK_SAMPLE);

        MvcResult ok = mockMvc.perform(post(path)
                        .header(CenterAuthConfig.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PREP_ASK_SAMPLE))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.examineeRef").value("P-001"))
                .andReturn();
        assertResponseMatchesContract(path, 200, "application/json", ok);

        MvcResult unauth = mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PREP_ASK_SAMPLE))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("센터 키가 없거나 올바르지 않습니다"))
                .andReturn();
        assertResponseMatchesContract(path, 401, "application/problem+json", unauth);

        MvcResult badReq = mockMvc.perform(post(path)
                        .header(CenterAuthConfig.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"examineeRef\":\"P-001\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[0].field").value("question"))
                .andReturn();
        assertResponseMatchesContract(path, 400, "application/problem+json", badReq);

        // JSON 역직렬화 타입 오류도 필드 경로(examCodes[0])를 담아 400 ProblemDetail로 반환한다
        MvcResult badJsonType = mockMvc.perform(post(path)
                        .header(CenterAuthConfig.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"examineeRef\":\"P-001\",\"examCodes\":[{}],\"question\":\"물 마셔도 되나요?\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[0].field").value("examCodes[0]"))
                .andReturn();
        assertResponseMatchesContract(path, 400, "application/problem+json", badJsonType);
    }

    @Test
    @DisplayName("예산이 0에 가까운 센터로 POST /api/v1/prep/ask 호출 시 429 ProblemDetail이 계약과 일치한다")
    void prepAskBudgetExceededReturnsContractValid429() throws Exception {
        String path = "/api/v1/prep/ask";
        assertRequestMatchesContract(path, PREP_ASK_SAMPLE);

        jdbc.update("""
                        INSERT INTO center (id, name, brand_color, language, daily_budget_usd, nurse_phone)
                        VALUES (?, '예산 테스트 센터 (가상)', '#123456', 'ko', ?, '02-0000-0999')
                        """,
                BUDGET_TEST_CENTER, new BigDecimal("0.0001"));
        jdbc.update("""
                        INSERT INTO llm_call_log (called_at, feature, model, input_tokens, output_tokens, latency_ms,
                                                  cost_usd, status, error_type, redactions, center_id)
                        VALUES (?, 'prep.qa.intent', 'claude-haiku-5-5', 100, 40, 50, ?, 'SUCCESS', NULL, '{}'::jsonb, ?)
                        """,
                Timestamp.from(Instant.now()), new BigDecimal("0.0010"), BUDGET_TEST_CENTER);

        String key = issueTestKey(BUDGET_TEST_CENTER);

        MvcResult tooMany = mockMvc.perform(post(path)
                        .header(CenterAuthConfig.HEADER_NAME, key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PREP_ASK_SAMPLE))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andReturn();
        assertResponseMatchesContract(path, 429, "application/problem+json", tooMany);
    }

    @Test
    @DisplayName("음성 확인: 스키마에 없는 필드를 추가한 JSON 응답은 검사기가 실제로 실패로 잡는다")
    void validatorRejectsUndeclaredResponseField() {
        String responseWithExtraField = """
                {
                  "centerId": "demo-a",
                  "examineeRef": "WEB-A-S1",
                  "exams": [],
                  "unexpectedField": "not-in-schema"
                }
                """;

        List<Error> errors = schemaAt("#/components/schemas/ResultCheckResponse")
                .validate(responseWithExtraField, InputFormat.JSON);

        assertThat(errors)
                .as("additionalProperties: false에 의해 선언되지 않은 필드를 실패로 잡아야 한다")
                .isNotEmpty();
        assertThat(errors.toString()).contains("unexpectedField");
    }
}
