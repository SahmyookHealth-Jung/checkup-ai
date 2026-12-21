package com.checkupai.core.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.checkupai.core.llm.LlmPricingProperties.Price;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LlmPricingPropertiesTest {

    private static final Map<String, Price> PRICES = Map.of(
            "claude-haiku-5-5", new Price(new BigDecimal("0.10"), new BigDecimal("0.50")),
            "qwen3:4b", new Price(BigDecimal.ZERO, BigDecimal.ZERO));

    @Test
    @DisplayName("등록 모델은 정확 일치·최장 접두어로 계산하고, 로컬 모델은 0으로 산정한다")
    void calculatesRegisteredAndLocalModels() {
        var props = new LlmPricingProperties(PRICES, new Price(new BigDecimal("2.00"), new BigDecimal("10.00")));

        assertThat(props.isKnown("claude-haiku-5-5")).isTrue();
        assertThat(props.isKnown("claude-haiku-5-5-20261101")).isTrue();
        assertThat(props.cost("claude-haiku-5-5-20261101", 1_000_000, 100_000)).isEqualByComparingTo("0.15");

        assertThat(props.isKnown("qwen3:4b")).isTrue();
        assertThat(props.cost("qwen3:4b", 500_000, 100_000)).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("미등록 모델은 보수적 기본 단가(fallback)가 있으면 그 단가로 산정해 예산 우회를 막는다 (지시서 020)")
    void appliesConservativeFallbackForUnregisteredModel() {
        var withFallback = new LlmPricingProperties(PRICES, new Price(new BigDecimal("2.00"), new BigDecimal("10.00")));

        assertThat(withFallback.isKnown("claude-sonnet-9-0")).isFalse();
        // (500_000 * 2.00 + 100_000 * 10.00) / 1_000_000 = 2.00
        assertThat(withFallback.cost("claude-sonnet-9-0", 500_000, 100_000)).isEqualByComparingTo("2.00");
        assertThat(withFallback.cost("claude-sonnet-9-0", null, 100)).isNull();
        assertThat(withFallback.cost(null, 100, 100)).isNull();
    }

    @Test
    @DisplayName("보수적 기본 단가가 없으면 미등록 모델 비용은 null을 반환한다")
    void returnsNullWithoutFallbackForUnregisteredModel() {
        var withoutFallback = new LlmPricingProperties(PRICES);

        assertThat(withoutFallback.isKnown("unknown-model")).isFalse();
        assertThat(withoutFallback.cost("unknown-model", 1000, 200)).isNull();
    }
}
