package com.checkupai.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.checkupai.core.center.CenterApiKey;
import com.checkupai.core.center.CurrentCenter;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * 센터 설정(V5·V6), 센터 키 인증, 결과 확인 API 통합 테스트.
 * 실행 전제: PostgreSQL 실행 중.
 */
@Tag("integration")
@SpringBootTest
class CenterResultApiIT {

    private static final String SAMPLE_REQUEST = """
            {
              "examineeRef": "A-0001",
              "sex": "F",
              "age": 52,
              "language": "ko",
              "exams": [
                {
                  "date": "2026-11-20",
                  "items": [
                    { "code": "CH214", "value": "131", "unit": "mg/dL", "judgment": "SUSPECT" },
                    { "code": "BM101", "value": "158.2" },
                    { "code": "CH216", "value": "182" }
                  ]
                },
                {
                  "date": "2025-11-18",
                  "items": [
                    { "code": "CH214", "value": "118", "unit": "mg/dL", "judgment": "NORMAL_B" }
                  ]
                }
              ]
            }
            """;

    @Autowired
    WebApplicationContext webApplicationContext;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DataSource dataSource;

    private MockMvc mockMvc;
    private final List<String> issuedHashes = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @AfterEach
    void cleanUpTestKeys() {
        for (String hash : issuedHashes) {
            jdbc.update("DELETE FROM center_api_key WHERE key_hash = ?", hash);
        }
        issuedHashes.clear();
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
    @DisplayName("V5·V6이 적용되어 가상 센터 demo-a와 매핑 31행(승인 30, 후보 1)이 들어 있다")
    void migrationsSeedVirtualCenterA() {
        Integer total = jdbc.queryForObject(
                "SELECT count(*) FROM center_item_mapping WHERE center_id = 'demo-a'", Integer.class);
        Integer approved = jdbc.queryForObject(
                "SELECT count(*) FROM center_item_mapping WHERE center_id = 'demo-a' AND status = 'APPROVED'",
                Integer.class);
        Integer proposed = jdbc.queryForObject(
                "SELECT count(*) FROM center_item_mapping WHERE center_id = 'demo-a' AND status = 'PROPOSED'",
                Integer.class);

        assertThat(total).isEqualTo(31);
        assertThat(approved).isEqualTo(30);
        assertThat(proposed).isEqualTo(1);
    }

    @Test
    @DisplayName("키 없음·틀린 키·폐기된 키는 401이고, 맞는 키는 200이며 요청 후 CurrentCenter가 비어 있다")
    void enforcesCenterKeyAuthAndClearsCurrentCenter() throws Exception {
        String validKey = issueTestKey("demo-a");
        String revokedKey = issueTestKey("demo-a");
        jdbc.update("UPDATE center_api_key SET revoked_at = now() WHERE key_hash = ?",
                CenterApiKey.sha256Hex(revokedKey));

        // 키 없음 → 401
        mockMvc.perform(post("/api/v1/results/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(SAMPLE_REQUEST))
                .andExpect(status().isUnauthorized());
        assertThat(CurrentCenter.get()).isEmpty();

        // 틀린 키 → 401
        mockMvc.perform(post("/api/v1/results/check")
                        .header(CenterAuthConfig.HEADER_NAME, CenterApiKey.generate())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(SAMPLE_REQUEST))
                .andExpect(status().isUnauthorized());
        assertThat(CurrentCenter.get()).isEmpty();

        // 폐기된 키 → 401
        mockMvc.perform(post("/api/v1/results/check")
                        .header(CenterAuthConfig.HEADER_NAME, revokedKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(SAMPLE_REQUEST))
                .andExpect(status().isUnauthorized());
        assertThat(CurrentCenter.get()).isEmpty();

        // 맞는 키 → 200, demo-a, CH214 MAPPED, BM101 unit=cm, CH216 UNMAPPED
        mockMvc.perform(post("/api/v1/results/check")
                        .header(CenterAuthConfig.HEADER_NAME, validKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(SAMPLE_REQUEST))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.centerId").value("demo-a"))
                .andExpect(jsonPath("$.examineeRef").value("A-0001"))
                .andExpect(jsonPath("$.exams[0].date").value("2026-11-20"))
                .andExpect(jsonPath("$.exams[0].current").value(true))
                .andExpect(jsonPath("$.exams[0].items[0].itemCode").value("FASTING_GLUCOSE"))
                .andExpect(jsonPath("$.exams[0].items[0].status").value("MAPPED"))
                .andExpect(jsonPath("$.exams[0].items[1].unit").value("cm"))
                .andExpect(jsonPath("$.exams[0].items[1].status").value("MAPPED"))
                .andExpect(jsonPath("$.exams[0].items[2].status").value("UNMAPPED"))
                .andExpect(jsonPath("$.exams[1].current").value(false));
        assertThat(CurrentCenter.get()).isEmpty();
    }

    @Test
    @DisplayName("잘못된 judgment(ABNORMAL)는 400이고 요청 후에도 CurrentCenter가 비어 있다")
    void rejectsInvalidJudgmentOverHttpAndClearsCurrentCenter() throws Exception {
        String validKey = issueTestKey("demo-a");
        String badPayload = """
                {
                  "examineeRef": "A-0001",
                  "exams": [
                    {
                      "date": "2026-11-20",
                      "items": [
                        { "code": "CH214", "value": "131", "judgment": "ABNORMAL" }
                      ]
                    }
                  ]
                }
                """;

        String body = mockMvc.perform(post("/api/v1/results/check")
                        .header(CenterAuthConfig.HEADER_NAME, validKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badPayload))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).contains("exams[0].items[0].judgment");
        assertThat(body).doesNotContain("ABNORMAL");
        assertThat(body).doesNotContain("131");
        assertThat(CurrentCenter.get()).isEmpty();
    }

    @Test
    @DisplayName("매핑 없는 /api/v1/ 경로는 키 없이 호출해도 401이 아니라 404다")
    void unmappedV1PathReturnsNotFoundWithoutKey() throws Exception {
        mockMvc.perform(get("/api/v1/no-such"))
                .andExpect(status().isNotFound());
        assertThat(CurrentCenter.get()).isEmpty();
    }

    @Test
    @DisplayName("V8·V9가 적용되어 demo-a의 진료과 표와 POST /api/v1/results/care-cards가 동작한다")
    void careCardsApiGroupsByCenterDepartmentAndComputesTrends() throws Exception {
        Integer deptCount = jdbc.queryForObject(
                "SELECT count(*) FROM center_department WHERE center_id = 'demo-a'", Integer.class);
        Integer mapCount = jdbc.queryForObject(
                "SELECT count(*) FROM center_item_department WHERE center_id = 'demo-a'", Integer.class);
        assertThat(deptCount).isEqualTo(9);
        assertThat(mapCount).isEqualTo(22);

        String validKey = issueTestKey("demo-a");
        String payload = """
                {
                  "examineeRef": "CARE-001",
                  "sex": "M",
                  "age": 54,
                  "exams": [
                    {
                      "date": "2026-11-20",
                      "items": [
                        { "code": "BP111", "value": "148", "unit": "mmHg" },
                        { "code": "BP112", "value": "94", "unit": "mmHg" },
                        { "code": "CH214", "value": "136", "unit": "mg/dL", "judgment": "DISEASED" },
                        { "code": "CH216", "value": "182" }
                      ]
                    },
                    {
                      "date": "2025-11-18",
                      "items": [
                        { "code": "BP111", "value": "136", "unit": "mmHg" },
                        { "code": "CH214", "value": "142", "unit": "mg/dL" }
                      ]
                    }
                  ]
                }
                """;

        // 키 없으면 401
        mockMvc.perform(post("/api/v1/results/care-cards")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/results/care-cards")
                        .header(CenterAuthConfig.HEADER_NAME, validKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.centerId").value("demo-a"))
                .andExpect(jsonPath("$.cards.length()").value(1))
                .andExpect(jsonPath("$.cards[0].departmentCode").value("CARDIO"))
                .andExpect(jsonPath("$.cards[0].departmentName").value("순환기내과"))
                .andExpect(jsonPath("$.cards[0].items.length()").value(2))
                .andExpect(jsonPath("$.cards[0].items[0].trend.direction").value("UP"))
                .andExpect(jsonPath("$.cards[0].items[0].trend.delta").value(12))
                .andExpect(jsonPath("$.ongoingCare.length()").value(1))
                .andExpect(jsonPath("$.ongoingCare[0].code").value("FASTING_GLUCOSE"))
                .andExpect(jsonPath("$.needsReview.length()").value(1))
                .andExpect(jsonPath("$.disclaimer").isNotEmpty());
        assertThat(CurrentCenter.get()).isEmpty();
    }

    @Test
    @DisplayName("기존 API(/api/demo/samples)는 센터 키 없이 그대로 200이다")
    void existingDemoSamplesApiWorksWithoutCenterKey() throws Exception {
        mockMvc.perform(get("/api/demo/samples"))
                .andExpect(status().isOk());
    }
}
