package com.checkupai.core.json;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

class JsonFieldErrorsTest {

    private enum SampleEnum {
        ALLOWED
    }

    private record NestedRequest(String examDateTime, Integer age, List<String> examCodes, List<Item> items) {
        private record Item(SampleEnum judgment) {
        }
    }

    private final JsonMapper json = JsonMapper.builder().build();

    private Throwable captureParseError(String payload) {
        try {
            json.readValue(payload, NestedRequest.class);
            throw new AssertionError("역직렬화가 실패해야 한다: " + payload);
        } catch (JacksonException e) {
            return e;
        }
    }

    @Test
    @DisplayName("배열 원소 타입 오류는 examCodes[0] 경로를 돌려주고 입력 값을 되풀이하지 않는다")
    void formatsArrayElementPath() {
        Throwable cause = captureParseError("{\"examCodes\":[{\"secret\":\"SENSITIVE_VAL\"}]}");

        JsonFieldErrors.ErrorInfo info = JsonFieldErrors.describe(cause);

        assertThat(info.field()).isEqualTo("examCodes[0]");
        assertThat(info.reason()).isEqualTo("형식이 올바르지 않습니다");
        assertThat(info.reason()).doesNotContain("SENSITIVE_VAL");
    }

    @Test
    @DisplayName("단일 필드 타입 오류는 필드명(examDateTime)을 돌려준다")
    void formatsScalarFieldPath() {
        Throwable cause = captureParseError("{\"examDateTime\":[\"2026-12-10\"]}");

        JsonFieldErrors.ErrorInfo info = JsonFieldErrors.describe(cause);

        assertThat(info.field()).isEqualTo("examDateTime");
        assertThat(info.reason()).isEqualTo("형식이 올바르지 않습니다");
    }

    @Test
    @DisplayName("정수 필드 형식 오류는 '정수여야 합니다'를 돌려준다")
    void formatsIntegerError() {
        Throwable cause = captureParseError("{\"age\":\"not-a-number\"}");

        JsonFieldErrors.ErrorInfo info = JsonFieldErrors.describe(cause);

        assertThat(info.field()).isEqualTo("age");
        assertThat(info.reason()).isEqualTo("정수여야 합니다");
        assertThat(info.reason()).doesNotContain("not-a-number");
    }

    @Test
    @DisplayName("중첩 배열·객체 경로(items[0].judgment)와 모듈 전용 타입 메시지를 함께 돌려준다")
    void formatsNestedPathWithCustomTypeMessage() {
        Throwable cause = captureParseError("{\"items\":[{\"judgment\":\"BAD_VALUE\"}]}");

        JsonFieldErrors.ErrorInfo info = JsonFieldErrors.describe(cause, targetType ->
                targetType == SampleEnum.class ? "허용되지 않은 값입니다" : null);

        assertThat(info.field()).isEqualTo("items[0].judgment");
        assertThat(info.reason()).isEqualTo("허용되지 않은 값입니다");
        assertThat(info.reason()).doesNotContain("BAD_VALUE");
    }

    @Test
    @DisplayName("JSON 문법 오류나 null 원인은 request 필드로 돌려준다")
    void fallsBackToRequestForMalformedJsonOrNull() {
        Throwable syntaxError = captureParseError("{broken");

        JsonFieldErrors.ErrorInfo fromSyntax = JsonFieldErrors.describe(syntaxError);
        assertThat(fromSyntax.field()).isEqualTo("request");
        assertThat(fromSyntax.reason()).isEqualTo("JSON 형식이 올바르지 않거나 비어 있습니다");

        JsonFieldErrors.ErrorInfo fromNull = JsonFieldErrors.describe(null);
        assertThat(fromNull.field()).isEqualTo("request");
        assertThat(fromNull.reason()).isEqualTo("JSON 형식이 올바르지 않거나 비어 있습니다");
    }
}
