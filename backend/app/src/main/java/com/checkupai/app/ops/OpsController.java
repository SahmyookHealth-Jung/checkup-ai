package com.checkupai.app.ops;

import com.checkupai.core.llm.LlmBudget;
import com.checkupai.core.llm.LlmUsage;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 운영 화면 API (ADR 0012 1절): LLM 호출 기록을 기능별·날짜별로 집계한다. 원문 없이 메타데이터만 나간다.
 *
 * <pre>curl 'localhost:8080/api/ops/llm-usage?days=14'</pre>
 */
@RestController
@RestControllerAdvice
public class OpsController {

    /**
     * @param todayCostUsd 오늘 전체 LLM 비용 합계 (메인 데모 + 센터 호출 포함)
     * @param dailyBudgetUsd 메인 데모 하루 예산 상한 (센터별 예산과 분리)
     * @param demoTodayCostUsd 오늘 메인 데모({@code center_id IS NULL}) 비용 합계 ({@code dailyBudgetUsd}와 비교되는 기준)
     */
    public record UsageResponse(int days, Instant since, BigDecimal todayCostUsd, BigDecimal dailyBudgetUsd,
                                List<LlmUsage.FeatureUsage> byFeature, List<LlmUsage.DailyUsage> daily,
                                BigDecimal demoTodayCostUsd) {
    }

    private final LlmUsage usage;
    private final LlmBudget budget;

    public OpsController(LlmUsage usage, LlmBudget budget) {
        this.usage = usage;
        this.budget = budget;
    }

    @GetMapping("/api/ops/llm-usage")
    public UsageResponse llmUsage(@RequestParam(defaultValue = "14") int days) {
        int span = Math.clamp(days, 1, 90);
        Instant since = usage.startOfDaysAgo(span);
        Instant today = usage.startOfToday();
        return new UsageResponse(span, since, usage.costSince(today), budget.dailyLimit(),
                usage.byFeature(since), usage.daily(since), usage.demoCostSince(today));
    }

    /** 데모 하루 예산을 다 쓰면 429로 알린다 (ADR 0012 3절) */
    @ExceptionHandler(LlmBudget.ExceededException.class)
    public ProblemDetail budgetExceeded(LlmBudget.ExceededException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, e.getMessage());
    }
}
