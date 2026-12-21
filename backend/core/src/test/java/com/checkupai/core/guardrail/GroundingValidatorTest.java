package com.checkupai.core.guardrail;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class GroundingValidatorTest {

    private static final Map<String, String> ALLOWED = Map.of(
            "S1", "검사항목별 판정기준 — 혈색소 / 정상B(경계): 남 12.0-12.9, 여 10.0-11.9 / 질환의심: 남 12.0 미만, 여 10.0 미만",
            "G1", "검사 8시간 전부터 음식과 커피를 삼가세요. 맑은 생수는 검사 2시간 전까지 소량 가능합니다."
    );

    @Test
    @DisplayName("구절 대조: 공백·쌍점·앞뒤 문장부호는 무시하고, 숫자·하이픈·빗금은 그대로 비교한다")
    void quoteIgnoresWhitespaceAndColonButChecksNumbers() {
        assertThat(GroundingValidator.quoteSupported(
                "\"정상B(경계) 남 12.0-12.9, 여 10.0-11.9 / 질환의심 남 12.0 미만\"",
                List.of("[S1]"), ALLOWED, 10)).isTrue();
        assertThat(GroundingValidator.quoteSupported(
                "검사 8시간 전부터 음식과 커피를 삼가세요",
                List.of("G1"), ALLOWED, 10)).isTrue();
        assertThat(GroundingValidator.quoteSupported(
                "질환의심 남 13.0 미만, 여 10.0 미만",
                List.of("S1"), ALLOWED, 10)).isFalse();
        assertThat(GroundingValidator.quoteSupported(
                "검사 8시간 전부터 음식과 커피를 삼가세요",
                List.of("S1"), ALLOWED, 10)).isFalse();
    }

    @Test
    @DisplayName("구절 대조: 공백·쌍점을 뺀 길이가 최소 길이 미만이면 차단한다")
    void quoteRejectsTooShortQuotes() {
        assertThat(GroundingValidator.quoteSupported("질환의심: 남 12.0", List.of("S1"), ALLOWED, 10)).isFalse();
        assertThat(GroundingValidator.quoteSupported("", List.of("S1"), ALLOWED, 10)).isFalse();
        assertThat(GroundingValidator.quoteSupported(null, List.of("S1"), ALLOWED, 10)).isFalse();
    }

    @Test
    @DisplayName("숫자 대조: 근거에 없는 숫자는 차단하고 소수점 표기('126' == '126.0')는 같은 수로 본다")
    void numbersGroundedNormalizesDecimalsAndBlocksHallucinatedNumbers() {
        assertThat(GroundingValidator.numbersGrounded(
                "공복혈당 126.0 mg/dL 이상은 기준에 해당합니다.",
                "공복혈당 126 이상은 질환의심 구간입니다.")).isTrue();
        assertThat(GroundingValidator.numbersGrounded(
                "검사 8.0시간 전부터 금식하고 2시간 전까지 물이 가능합니다.",
                ALLOWED.get("G1"))).isTrue();
        assertThat(GroundingValidator.numbersGrounded(
                "검사 4시간 전부터 음식과 커피를 삼가세요.",
                ALLOWED.get("G1"))).isFalse();
        assertThat(GroundingValidator.numbersGrounded(
                "숫자가 없는 안내 문장입니다.",
                ALLOWED.get("G1"))).isTrue();
    }
}
