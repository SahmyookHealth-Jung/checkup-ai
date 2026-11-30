package com.checkupai.report.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.checkupai.core.center.CenterItemMapping;
import com.checkupai.report.extraction.ItemCode;
import com.checkupai.report.result.ResultCheckRequest.Exam;
import com.checkupai.report.result.ResultCheckRequest.Item;
import com.checkupai.report.result.ResultCheckResponse.ItemStatus;
import com.checkupai.report.result.ResultValidationException.FieldError;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ResultCheckServiceTest {

    private static final String CENTER_ID = "demo-a";

    private static final Map<String, CenterItemMapping> MAPPINGS = Map.of(
            "CH214", new CenterItemMapping("CH214", "공복혈당", "FASTING_GLUCOSE", "mg/dL"),
            "CH214_ALT", new CenterItemMapping("CH214_ALT", "식전혈당", "FASTING_GLUCOSE", "mg/dL"),
            "BM101", new CenterItemMapping("BM101", "신장", "HEIGHT", "cm"),
            "CH233", new CenterItemMapping("CH233", "중성지방", "TRIGLYCERIDES", "mg/dL"),
            "CH252", new CenterItemMapping("CH252", "신사구체여과율", "EGFR", "mL/min/1.73m²"),
            "EY121", new CenterItemMapping("EY121", "시력(좌)", "VISION_LEFT", null),
            "CH241", new CenterItemMapping("CH241", "알부민", "OTHER", "g/dL"),
            "CH242", new CenterItemMapping("CH242", "총빌리루빈", "OTHER", "mg/dL"),
            "BAD01", new CenterItemMapping("BAD01", "알수없는매핑", "NOT_AN_ITEM_CODE", "mg/dL")
    );

    private final ResultCheckService service = new ResultCheckService(null);

    @Test
    @DisplayName("정상 요청은 가장 최근 검진을 current로 표시하고 매핑·단위 보완·범위 검사를 수행한다")
    void checksValidRequestAndResolvesMappings() {
        var request = new ResultCheckRequest(
                "A-0001", "F", 52, "ko",
                List.of(
                        new Exam("2025-11-18", List.of(
                                new Item("CH214", "118", "mg/dL", CenterJudgment.NORMAL_B))),
                        new Exam("2026-11-20", List.of(
                                new Item("CH214", "131", "mg/dL", CenterJudgment.SUSPECT),
                                new Item("BM101", "158.2", null, null),          // 단위 생략 → 매핑 단위 cm
                                new Item("EY121", "1.0", null, null),            // 매핑 단위도 null → null
                                new Item("CH241", "4.3", null, null),            // OTHER
                                new Item("CH242", "0.8", "mg/dL", null),         // OTHER 중복 허용
                                new Item("CH216", "182", null, null),            // PROPOSED만 있는 코드(승인 목록 없음) → UNMAPPED
                                new Item("ZZ999", "99", null, null),             // 표에 없는 코드 → UNMAPPED
                                new Item("BAD01", "12", null, null)              // DB item_code가 ItemCode에 없음 → UNMAPPED
                        ))));

        ResultCheckResponse response = service.check(CENTER_ID, request, MAPPINGS);

        assertThat(response.centerId()).isEqualTo(CENTER_ID);
        assertThat(response.examineeRef()).isEqualTo("A-0001");
        assertThat(response.exams()).hasSize(2);

        // 날짜가 오름차순으로 와도 가장 최근 날짜(2026-11-20)가 current=true다
        assertThat(response.exams().get(0).date()).isEqualTo(LocalDate.of(2025, 11, 18));
        assertThat(response.exams().get(0).current()).isFalse();
        assertThat(response.exams().get(1).date()).isEqualTo(LocalDate.of(2026, 11, 20));
        assertThat(response.exams().get(1).current()).isTrue();

        List<ResultCheckResponse.Item> items = response.exams().get(1).items();
        assertThat(items.get(0)).isEqualTo(new ResultCheckResponse.Item(
                "CH214", "공복혈당", ItemCode.FASTING_GLUCOSE, "131", "mg/dL", CenterJudgment.SUSPECT, ItemStatus.MAPPED));
        assertThat(items.get(1)).isEqualTo(new ResultCheckResponse.Item(
                "BM101", "신장", ItemCode.HEIGHT, "158.2", "cm", null, ItemStatus.MAPPED));
        assertThat(items.get(2)).isEqualTo(new ResultCheckResponse.Item(
                "EY121", "시력(좌)", ItemCode.VISION_LEFT, "1.0", null, null, ItemStatus.MAPPED));
        assertThat(items.get(3)).isEqualTo(new ResultCheckResponse.Item(
                "CH241", "알부민", ItemCode.OTHER, "4.3", "g/dL", null, ItemStatus.OTHER));
        assertThat(items.get(4)).isEqualTo(new ResultCheckResponse.Item(
                "CH242", "총빌리루빈", ItemCode.OTHER, "0.8", "mg/dL", null, ItemStatus.OTHER));
        assertThat(items.get(5)).isEqualTo(new ResultCheckResponse.Item(
                "CH216", null, null, "182", null, null, ItemStatus.UNMAPPED));
        assertThat(items.get(6)).isEqualTo(new ResultCheckResponse.Item(
                "ZZ999", null, null, "99", null, null, ItemStatus.UNMAPPED));
        assertThat(items.get(7)).isEqualTo(new ResultCheckResponse.Item(
                "BAD01", null, null, "12", null, null, ItemStatus.UNMAPPED));
    }

    @Test
    @DisplayName("가능 범위 밖은 OUT_OF_RANGE이고 '64 L' 같은 표시가 붙은 값은 표시를 뗀 숫자로 범위를 본다")
    void checksPlausibleRangeWithNumericValueCleaning() {
        var request = new ResultCheckRequest(
                "A-0002", null, null, null,
                List.of(new Exam("2026-11-20", List.of(
                        new Item("CH233", "64 L", "mg/dL", null),      // 중성지방 [10, 3000] → MAPPED
                        new Item("CH214", "1,120", "mg/dL", null),     // 공복혈당 [20, 800] 밖 → OUT_OF_RANGE
                        new Item("BM101", "50 L", "cm", null),         // 신장 [100, 230] 밖 (표시 뗀 50) → OUT_OF_RANGE
                        new Item("CH252", ">90", null, null)           // 부등호 값 → MAPPED
                ))));

        ResultCheckResponse response = service.check(CENTER_ID, request, MAPPINGS);
        List<ResultCheckResponse.Item> items = response.exams().getFirst().items();

        assertThat(items.get(0).status()).isEqualTo(ItemStatus.MAPPED);
        assertThat(items.get(1).status()).isEqualTo(ItemStatus.OUT_OF_RANGE);
        assertThat(items.get(2).status()).isEqualTo(ItemStatus.OUT_OF_RANGE);
        assertThat(items.get(3).status()).isEqualTo(ItemStatus.MAPPED);
    }

    @Test
    @DisplayName("필수 필드(examineeRef, exams, date, items, code, value) 누락 시 400 검증 예외가 발생한다")
    void rejectsMissingRequiredFields() {
        assertValidationFails(new ResultCheckRequest(null, null, null, null,
                List.of(new Exam("2026-11-20", List.of(new Item("CH214", "100", null, null))))), "examineeRef");
        assertValidationFails(new ResultCheckRequest("A-01", null, null, null, null), "exams");
        assertValidationFails(new ResultCheckRequest("A-01", null, null, null,
                List.of(new Exam(null, List.of(new Item("CH214", "100", null, null))))), "exams[0].date");
        assertValidationFails(new ResultCheckRequest("A-01", null, null, null,
                List.of(new Exam("2026-11-20", List.of()))), "exams[0].items");
        assertValidationFails(new ResultCheckRequest("A-01", null, null, null,
                List.of(new Exam("2026-11-20", List.of(new Item(null, "100", null, null))))), "exams[0].items[0].code");
        assertValidationFails(new ResultCheckRequest("A-01", null, null, null,
                List.of(new Exam("2026-11-20", List.of(new Item("CH214", "   ", null, null))))), "exams[0].items[0].value");
    }

    @Test
    @DisplayName("examineeRef에 한글이 들어가면 거절한다")
    void rejectsKoreanExamineeRef() {
        var request = new ResultCheckRequest("홍길동", "M", 40, "ko",
                List.of(new Exam("2026-11-20", List.of(new Item("CH214", "100", null, null)))));

        assertValidationFails(request, "examineeRef");
    }

    @Test
    @DisplayName("sex가 F/M 밖이거나 age가 0~130 밖이거나 language가 ko가 아니면 거절한다")
    void rejectsInvalidDemographicsAndLanguage() {
        var baseExam = List.of(new Exam("2026-11-20", List.of(new Item("CH214", "100", null, null))));

        assertValidationFails(new ResultCheckRequest("A-01", "X", 40, "ko", baseExam), "sex");
        assertValidationFails(new ResultCheckRequest("A-01", "F", -1, "ko", baseExam), "age");
        assertValidationFails(new ResultCheckRequest("A-01", "F", 131, "ko", baseExam), "age");
        assertValidationFails(new ResultCheckRequest("A-01", "F", 40, "en", baseExam), "language");
    }

    @Test
    @DisplayName("검진 날짜 중복, 잘못된 날짜 형식, exams 11개, items 0개는 거절한다")
    void rejectsInvalidExamsAndDates() {
        var item = List.of(new Item("CH214", "100", null, null));

        assertValidationFails(new ResultCheckRequest("A-01", null, null, null,
                List.of(new Exam("2026-11-20", item), new Exam("2026-11-20", item))), "exams[1].date");

        assertValidationFails(new ResultCheckRequest("A-01", null, null, null,
                List.of(new Exam("2026/11/20", item))), "exams[0].date");

        assertValidationFails(new ResultCheckRequest("A-01", null, null, null,
                List.of(new Exam("2026-02-30", item))), "exams[0].date");

        List<Exam> elevenExams = IntStream.range(0, 11)
                .mapToObj(i -> new Exam(LocalDate.of(2026, 1, 1).plusDays(i).toString(), item))
                .toList();
        assertValidationFails(new ResultCheckRequest("A-01", null, null, null, elevenExams), "exams");

        assertValidationFails(new ResultCheckRequest("A-01", null, null, null,
                List.of(new Exam("2026-11-20", List.of()))), "exams[0].items");
    }

    @Test
    @DisplayName("value가 65자면 거절하고 오류 메시지에 value 내용을 되풀이하지 않는다")
    void rejectsTooLongValueWithoutEchoingValue() {
        String longValue = "V".repeat(65);
        var request = new ResultCheckRequest("A-01", null, null, null,
                List.of(new Exam("2026-11-20", List.of(new Item("CH214", longValue, null, null)))));

        assertThatThrownBy(() -> service.check(CENTER_ID, request, MAPPINGS))
                .isInstanceOfSatisfying(ResultValidationException.class, e -> {
                    assertThat(e.errors()).extracting(FieldError::field).contains("exams[0].items[0].value");
                    assertThat(e.getMessage()).doesNotContain(longValue);
                    assertThat(e.errors()).allSatisfy(err -> assertThat(err.reason()).doesNotContain(longValue));
                });
    }

    @Test
    @DisplayName("한 검진 안에 같은 센터 코드가 두 번 나오면 거절한다")
    void rejectsDuplicateCenterCodeInSameExam() {
        var request = new ResultCheckRequest("A-01", null, null, null,
                List.of(new Exam("2026-11-20", List.of(
                        new Item("CH214", "100", null, null),
                        new Item("CH214", "110", null, null)))));

        assertValidationFails(request, "exams[0].items[1].code");
    }

    @Test
    @DisplayName("서로 다른 센터 코드가 같은 표준 항목(OTHER 제외)으로 매핑되면 거절한다")
    void rejectsDuplicateStandardItemCodeInSameExam() {
        var request = new ResultCheckRequest("A-01", null, null, null,
                List.of(new Exam("2026-11-20", List.of(
                        new Item("CH214", "100", null, null),
                        new Item("CH214_ALT", "105", null, null)))));

        assertValidationFails(request, "exams[0].items[1].code");
    }

    private void assertValidationFails(ResultCheckRequest request, String expectedField) {
        assertThatThrownBy(() -> service.check(CENTER_ID, request, MAPPINGS))
                .isInstanceOfSatisfying(ResultValidationException.class, e ->
                        assertThat(e.errors()).extracting(FieldError::field).contains(expectedField));
    }
}
