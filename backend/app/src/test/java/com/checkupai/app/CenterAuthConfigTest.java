package com.checkupai.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.checkupai.core.center.Center;
import com.checkupai.core.center.CenterDirectory;
import com.checkupai.core.center.CenterUnauthorizedException;
import com.checkupai.core.center.CurrentCenter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.ProblemDetailJacksonMixin;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class CenterAuthConfigTest {

    private final CenterDirectory directory = mock(CenterDirectory.class);
    private final JsonMapper jsonMapper = JsonMapper.builder()
            .addMixIn(ProblemDetail.class, ProblemDetailJacksonMixin.class)
            .build();
    private final CenterAuthConfig interceptor = new CenterAuthConfig(directory, jsonMapper);

    @AfterEach
    void tearDown() {
        CurrentCenter.clear();
    }

    private HandlerMethod apiHandler() throws NoSuchMethodException {
        return new HandlerMethod(this, getClass().getDeclaredMethod("apiHandler"));
    }

    @Test
    @DisplayName("HandlerMethod가 아닌 처리기는 디렉터리를 조회하지 않고 통과하며 CurrentCenter가 비어 있다")
    void skipsNonHandlerMethod() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, new Object())).isTrue();
        verifyNoInteractions(directory);
        assertThat(CurrentCenter.get()).isEmpty();
    }

    @Test
    @DisplayName("키가 없거나 조회되지 않으면 401 application/problem+json ProblemDetail을 반환하고 키 값을 노출하지 않는다")
    void rejectsMissingOrUnknownKeyWithProblemDetail() throws Exception {
        HandlerMethod api = apiHandler();
        String secretInvalidKey = "ck_invalid_secret_key_value_999";
        when(directory.findByKey(null)).thenReturn(Optional.empty());
        when(directory.findByKey(secretInvalidKey)).thenReturn(Optional.empty());

        MockHttpServletRequest missingRequest = new MockHttpServletRequest("POST", "/api/v1/prep/ask");
        MockHttpServletResponse missingResponse = new MockHttpServletResponse();
        boolean allowedMissing = interceptor.preHandle(missingRequest, missingResponse, api);
        assertThat(allowedMissing).isFalse();
        assertThat(missingResponse.getStatus()).isEqualTo(401);
        assertThat(missingResponse.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        String missingBody = missingResponse.getContentAsString(StandardCharsets.UTF_8);
        JsonNode missingJson = jsonMapper.readTree(missingBody);
        assertThat(missingJson.get("status").asInt()).isEqualTo(401);
        assertThat(missingJson.get("title").asString()).isEqualTo(CenterUnauthorizedException.TITLE);
        assertThat(missingJson.get("detail").asString()).isNotBlank();
        assertThat(missingJson.get("instance").asString()).isEqualTo("/api/v1/prep/ask");
        assertThat(CurrentCenter.get()).isEmpty();

        MockHttpServletRequest wrongRequest = new MockHttpServletRequest("POST", "/api/v1/prep/ask");
        wrongRequest.addHeader(CenterAuthConfig.HEADER_NAME, secretInvalidKey);
        MockHttpServletResponse wrongResponse = new MockHttpServletResponse();
        boolean allowedWrong = interceptor.preHandle(wrongRequest, wrongResponse, api);
        assertThat(allowedWrong).isFalse();
        assertThat(wrongResponse.getStatus()).isEqualTo(401);
        assertThat(wrongResponse.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        String wrongBody = wrongResponse.getContentAsString(StandardCharsets.UTF_8);
        assertThat(wrongBody).isEqualTo(missingBody);
        assertThat(wrongBody).doesNotContain(secretInvalidKey);
        assertThat(wrongBody).doesNotContain("ck_invalid");
        assertThat(CurrentCenter.get()).isEmpty();
    }

    @Test
    @DisplayName("컨트롤러 방어 예외(CenterUnauthorizedException)도 인터셉터와 같은 401 ProblemDetail을 반환한다")
    void adviceProducesSameUnauthorizedProblemDetail() {
        var advice = new CenterAuthConfig.CenterUnauthorizedAdvice();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/results/check");

        ProblemDetail problem = advice.handleUnauthorized(new CenterUnauthorizedException(), request);

        assertThat(problem.getStatus()).isEqualTo(401);
        assertThat(problem.getTitle()).isEqualTo(CenterUnauthorizedException.TITLE);
        assertThat(problem.getDetail()).isEqualTo(CenterUnauthorizedException.DETAIL);
        assertThat(problem.getInstance().toString()).isEqualTo("/api/v1/results/check");
    }

    @Test
    @DisplayName("유효한 키면 CurrentCenter에 센터를 넣고 afterCompletion에서 반드시 지운다")
    void setsAndClearsCurrentCenter() throws Exception {
        HandlerMethod api = apiHandler();
        Center center = new Center("demo-a", "새온길 검진센터 (가상)", "#2F6F62", "ko", new BigDecimal("0.50"));
        when(directory.findByKey("valid-test-key")).thenReturn(Optional.of(center));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(CenterAuthConfig.HEADER_NAME, "valid-test-key");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, api)).isTrue();
        assertThat(CurrentCenter.get()).contains(center);

        interceptor.afterCompletion(request, response, api, new RuntimeException("boom"));
        assertThat(CurrentCenter.get()).isEmpty();
    }
}
