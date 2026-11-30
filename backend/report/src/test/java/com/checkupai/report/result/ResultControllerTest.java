package com.checkupai.report.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.checkupai.core.center.CenterItemMapping;
import com.checkupai.report.result.ResultCheckResponse.ItemStatus;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

class ResultControllerTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final ResultCheckService service = new ResultCheckService(null);
    private final ResultController controller = new ResultController(service, null, null, null);

    @Test
    @DisplayName("모르는 필드(예: findings, extra)가 요청에 있어도 무시하고 정상 처리한다")
    void ignoresUnknownFields() {
        String payload = """
                {
                  "examineeRef": "A-0001",
                  "sex": "F",
                  "age": 52,
                  "futureRootField": true,
                  "exams": [
                    {
                      "date": "2026-11-20",
                      "findings": [
                        { "area": "복부 초음파", "text": "간 낭종" }
                      ],
                      "items": [
                        { "code": "CH214", "value": "131", "unit": "mg/dL", "judgment": "SUSPECT", "note": "ignored" }
                      ]
                    }
                  ]
                }
                """;

        ResultCheckRequest request = json.readValue(payload, ResultCheckRequest.class);
        Map<String, CenterItemMapping> mappings = Map.of(
                "CH214", new CenterItemMapping("CH214", "공복혈당", "FASTING_GLUCOSE", "mg/dL"));

        ResultCheckResponse response = service.check("demo-a", request, mappings);
        assertThat(response.exams().getFirst().items().getFirst().status()).isEqualTo(ItemStatus.MAPPED);
    }

    @Test
    @DisplayName("judgment에 ABNORMAL이나 NOT_JUDGED가 들어오면 400 응답에 필드와 이유만 적고 입력 값은 되풀이하지 않는다")
    void rejectsInvalidJudgmentEnumWithoutEchoingInput() {
        String payload = """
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

        JacksonException parseError = null;
        try {
            json.readValue(payload, ResultCheckRequest.class);
        } catch (JacksonException e) {
            parseError = e;
        }
        assertThat(parseError).isNotNull();

        ProblemDetail problem = controller.handleUnreadable(
                new HttpMessageNotReadableException("JSON parse error", parseError, null));

        assertThat(problem.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(problem.getDetail())
                .contains("exams[0].items[0].judgment")
                .doesNotContain("ABNORMAL")
                .doesNotContain("131");
    }

    @Test
    @DisplayName("기존 Judgment의 NOT_JUDGED는 API 전용 CenterJudgment에서 허용하지 않는다")
    void rejectsNotJudged() {
        String payload = """
                {
                  "examineeRef": "A-0001",
                  "exams": [
                    {
                      "date": "2026-11-20",
                      "items": [
                        { "code": "CH214", "value": "131", "judgment": "NOT_JUDGED" }
                      ]
                    }
                  ]
                }
                """;

        assertThatThrownBy(() -> json.readValue(payload, ResultCheckRequest.class))
                .isInstanceOf(JacksonException.class);
    }
}
