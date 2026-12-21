package com.checkupai.core.llm;

import com.checkupai.core.center.Center;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.ZoneId;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 데모 하루 예산 상한 (ADR 0012 3절)과 센터별 하루 예산 상한 (ADR 0016 결정 4).
 * 오늘 LLM 비용 합이 상한 이상이면 호출을 막는다.
 * 확인과 호출 사이에 동시 요청이 들어오면 상한을 조금 넘을 수 있다.
 */
public class LlmBudget {

    /**
     * @param dailyUsd 하루 상한 (달러). 0 이하면 끈다
     * @param zone 하루 예산 초기화와 일별 집계 기준 타임존 (기본값 Asia/Seoul)
     */
    @ConfigurationProperties("checkupai.llm.budget")
    public record Properties(
            @DefaultValue("0.20") BigDecimal dailyUsd,
            @DefaultValue("Asia/Seoul") String zone) {

        public static final String DEFAULT_ZONE = "Asia/Seoul";

        @ConstructorBinding
        public Properties {
            zone = (zone == null || zone.isBlank()) ? DEFAULT_ZONE : zone.strip();
        }

        public Properties(BigDecimal dailyUsd) {
            this(dailyUsd, DEFAULT_ZONE);
        }

        public ZoneId zoneId() {
            return ZoneId.of(zone);
        }
    }

    public static class ExceededException extends RuntimeException {
        public ExceededException(BigDecimal spent, BigDecimal limit) {
            super("오늘 데모 예산($" + limit + ")을 다 썼습니다 (사용 $" + spent + "). 내일 다시 시도해 주세요.");
        }

        public ExceededException(String message) {
            super(message);
        }
    }

    private final Supplier<BigDecimal> spentToday;
    private final Function<String, BigDecimal> centerSpentToday;
    private final Properties properties;

    /** @param spentToday 오늘 쓴 LLM 비용 (운영에서는 {@link LlmUsage}의 오늘 합계) */
    public LlmBudget(Supplier<BigDecimal> spentToday, Properties properties) {
        this(spentToday, centerId -> BigDecimal.ZERO, properties);
    }

    public LlmBudget(Supplier<BigDecimal> spentToday, Function<String, BigDecimal> centerSpentToday,
                     Properties properties) {
        this.spentToday = spentToday;
        this.centerSpentToday = centerSpentToday;
        this.properties = properties;
    }

    public void check() {
        BigDecimal limit = properties.dailyUsd();
        if (limit == null || limit.signum() <= 0) {
            return;
        }
        BigDecimal spent = spentToday.get();
        if (spent.compareTo(limit) >= 0) {
            throw new ExceededException(spent.setScale(4, RoundingMode.HALF_UP), limit);
        }
    }

    /** 센터의 오늘 LLM 비용 합이 {@code center.dailyBudgetUsd()} 이상이면 막는다. 0 이하면 끈다 */
    public void check(Center center) {
        BigDecimal limit = center.dailyBudgetUsd();
        if (limit == null || limit.signum() <= 0) {
            return;
        }
        BigDecimal spent = centerSpentToday.apply(center.id());
        if (spent.compareTo(limit) >= 0) {
            throw new ExceededException("오늘 센터 예산($" + limit + ")을 다 썼습니다 (사용 $"
                    + spent.setScale(4, RoundingMode.HALF_UP) + "). 내일 다시 시도해 주세요.");
        }
    }

    public BigDecimal dailyLimit() {
        return properties.dailyUsd();
    }
}
