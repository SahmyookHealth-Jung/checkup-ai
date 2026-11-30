package com.checkupai.core.llm;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.checkupai.core.center.Center;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LlmBudgetTest {

    @Test
    @DisplayName("오늘 쓴 비용이 상한 이상이면 막고, 아래면 통과한다. 상한이 0이면 끈다")
    void blocksAtLimit() {
        var limit = new LlmBudget.Properties(new BigDecimal("0.20"));
        assertThatCode(() -> new LlmBudget(() -> new BigDecimal("0.1999"), limit).check()).doesNotThrowAnyException();
        assertThatThrownBy(() -> new LlmBudget(() -> new BigDecimal("0.20"), limit).check())
                .isInstanceOf(LlmBudget.ExceededException.class).hasMessageContaining("0.20");
        assertThatCode(() -> new LlmBudget(() -> new BigDecimal("5"), new LlmBudget.Properties(BigDecimal.ZERO)).check())
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("센터별 오늘 비용이 센터 예산 이상이면 막고, 0 이하면 끈다")
    void blocksCenterAtLimit() {
        var props = new LlmBudget.Properties(new BigDecimal("0.20"));
        var centerA = new Center("demo-a", "새온길 (가상)", "#2F6F62", "ko", new BigDecimal("0.50"));
        var unlimited = new Center("demo-z", "무제한 (가상)", "#2F6F62", "ko", BigDecimal.ZERO);

        var under = new LlmBudget(() -> BigDecimal.ZERO, id -> new BigDecimal("0.4999"), props);
        assertThatCode(() -> under.check(centerA)).doesNotThrowAnyException();

        var over = new LlmBudget(() -> BigDecimal.ZERO, id -> new BigDecimal("0.5000"), props);
        assertThatThrownBy(() -> over.check(centerA))
                .isInstanceOf(LlmBudget.ExceededException.class).hasMessageContaining("0.50");
        assertThatCode(() -> over.check(unlimited)).doesNotThrowAnyException();
    }
}
