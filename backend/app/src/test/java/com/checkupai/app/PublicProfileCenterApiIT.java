package com.checkupai.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * 공개 프로필(SPRING_PROFILES_ACTIVE=public)에서는 /api/v1/**가 키 여부와 무관하게 404다.
 * PublicDemoConfig의 404가 CenterAuthConfig의 401보다 먼저 동작함을 검증한다.
 */
@Tag("integration")
@SpringBootTest
@ActiveProfiles("public")
@TestPropertySource(properties = {
        "JDBC_DATABASE_URL=jdbc:postgresql://localhost:${POSTGRES_PORT:5433}/${POSTGRES_DB:checkup}"
})
class PublicProfileCenterApiIT {

    private static final String BODY = """
            {
              "examineeRef": "A-0001",
              "exams": [
                { "date": "2026-11-20", "items": [{ "code": "CH214", "value": "131" }] }
              ]
            }
            """;

    @Autowired
    WebApplicationContext webApplicationContext;

    @Autowired
    DataSource dataSource;

    @Autowired
    JdbcTemplate jdbc;

    private MockMvc mockMvc;
    private final List<String> issuedHashes = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @AfterEach
    void cleanUp() {
        for (String hash : issuedHashes) {
            jdbc.update("DELETE FROM center_api_key WHERE key_hash = ?", hash);
        }
        issuedHashes.clear();
        CurrentCenter.clear();
    }

    @Test
    @DisplayName("공개 프로필에서는 /api/v1/results/check가 맞는 키·틀린 키·키 없음 모두 404다")
    void returnsNotFoundRegardlessOfKeyInPublicProfile() throws Exception {
        String validKey;
        try (Connection conn = dataSource.getConnection()) {
            validKey = CenterKeyIssuer.issue(conn, "demo-a");
            issuedHashes.add(CenterApiKey.sha256Hex(validKey));
        }

        // 맞는 키 → 404
        mockMvc.perform(post("/api/v1/results/check")
                        .header(CenterAuthConfig.HEADER_NAME, validKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isNotFound());

        // 틀린 키 → 404 (401이 아님)
        mockMvc.perform(post("/api/v1/results/check")
                        .header(CenterAuthConfig.HEADER_NAME, CenterApiKey.generate())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isNotFound());

        // 키 없음 → 404 (401이 아님)
        mockMvc.perform(post("/api/v1/results/check")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isNotFound());

        // 매핑 없는 /api/v1/ 경로도 키 없이 404 (401로 API 존재가 드러나지 않음)
        mockMvc.perform(get("/api/v1/no-such"))
                .andExpect(status().isNotFound());

        // 해설 API도 공개 프로필에서는 키 여부와 무관하게 404
        mockMvc.perform(post("/api/v1/results/explain")
                        .header(CenterAuthConfig.HEADER_NAME, validKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/results/explain")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isNotFound());

        // 진료 연계 카드 API도 공개 프로필에서는 키 여부와 무관하게 404
        mockMvc.perform(post("/api/v1/results/care-cards")
                        .header(CenterAuthConfig.HEADER_NAME, validKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/results/care-cards")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isNotFound());

        // 준비 코치 API도 공개 프로필에서는 키 여부와 무관하게 404
        mockMvc.perform(post("/api/v1/prep/schedule")
                        .header(CenterAuthConfig.HEADER_NAME, validKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"examineeRef\":\"P-1\",\"examDateTime\":\"2026-12-10T09:00\",\"examCodes\":[\"GENERAL\"]}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/prep/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"커피 마셔도 되나요?\"}"))
                .andExpect(status().isNotFound());

        // 센터 이름 웹(데모 전용)은 공개 프로필에서 열린다 (ADR 0016 결정 25 보완)
        mockMvc.perform(get("/api/web/centers"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/c/demo-a"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/c/demo-b"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/c/no-such-center"))
                .andExpect(status().isNotFound());

        assertThat(CurrentCenter.get()).isEmpty();
    }
}
