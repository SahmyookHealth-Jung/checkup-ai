package com.checkupai.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.checkupai.core.center.Center;
import com.checkupai.core.llm.LlmBudget;
import com.checkupai.core.llm.LlmUsage;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CoreConfigurationTest {

    @Test
    @DisplayName("CoreConfiguration.llmUsage는 시스템 기본 타임존이 아니라 Properties.zone을 주입한다 (지시서 020)")
    void injectsConfiguredZoneIntoLlmUsage() {
        var config = new CoreConfiguration();
        LlmUsage seoul = config.llmUsage(mock(DataSource.class), new LlmBudget.Properties(new BigDecimal("0.20")));
        LlmUsage utc = config.llmUsage(mock(DataSource.class), new LlmBudget.Properties(new BigDecimal("0.20"), "UTC"));

        assertThat(seoul.zone()).isEqualTo(ZoneId.of("Asia/Seoul"));
        assertThat(utc.zone()).isEqualTo(ZoneId.of("UTC"));
    }

    @Test
    @DisplayName("CoreConfiguration.llmBudget은 메인 데모에 demoCostSince만 쓰고 센터 예산과 분리한다 (지시서 020)")
    void separatesDemoAndCenterBudgetAggregation() {
        LlmUsage usage = mock(LlmUsage.class);
        Instant today = Instant.parse("2026-12-20T15:00:00Z");
        when(usage.startOfToday()).thenReturn(today);
        when(usage.demoCostSince(today)).thenReturn(new BigDecimal("0.10"));
        when(usage.costSince("demo-a", today)).thenReturn(new BigDecimal("0.50"));

        var props = new LlmBudget.Properties(new BigDecimal("0.20"), "Asia/Seoul");
        var centerA = new Center("demo-a", "새온길 (가상)", "#2F6F62", "ko", new BigDecimal("0.50"));
        LlmBudget budget = new CoreConfiguration().llmBudget(usage, props);

        assertThatCode(budget::check).doesNotThrowAnyException();
        verify(usage).demoCostSince(today);
        verify(usage, never()).costSince(any(Instant.class));

        assertThatThrownBy(() -> budget.check(centerA)).isInstanceOf(LlmBudget.ExceededException.class);
        verify(usage).costSince(eq("demo-a"), eq(today));
    }
}
