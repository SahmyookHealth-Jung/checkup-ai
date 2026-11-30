package com.checkupai.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.checkupai.core.center.Center;
import com.checkupai.core.center.CenterDirectory;
import com.checkupai.core.center.CurrentCenter;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

class CenterAuthConfigTest {

    private final CenterDirectory directory = mock(CenterDirectory.class);
    private final CenterAuthConfig interceptor = new CenterAuthConfig(directory);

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
    @DisplayName("키가 없거나 조회되지 않으면 401을 반환하고 CurrentCenter를 비워 둔다")
    void rejectsMissingOrUnknownKey() throws Exception {
        HandlerMethod api = apiHandler();
        when(directory.findByKey(null)).thenReturn(Optional.empty());
        when(directory.findByKey("invalid-key")).thenReturn(Optional.empty());

        MockHttpServletResponse missingResponse = new MockHttpServletResponse();
        boolean allowedMissing = interceptor.preHandle(new MockHttpServletRequest(), missingResponse, api);
        assertThat(allowedMissing).isFalse();
        assertThat(missingResponse.getStatus()).isEqualTo(401);
        assertThat(CurrentCenter.get()).isEmpty();

        MockHttpServletRequest wrongRequest = new MockHttpServletRequest();
        wrongRequest.addHeader(CenterAuthConfig.HEADER_NAME, "invalid-key");
        MockHttpServletResponse wrongResponse = new MockHttpServletResponse();
        boolean allowedWrong = interceptor.preHandle(wrongRequest, wrongResponse, api);
        assertThat(allowedWrong).isFalse();
        assertThat(wrongResponse.getStatus()).isEqualTo(401);
        assertThat(wrongResponse.getErrorMessage()).isEqualTo(missingResponse.getErrorMessage());
        assertThat(CurrentCenter.get()).isEmpty();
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
