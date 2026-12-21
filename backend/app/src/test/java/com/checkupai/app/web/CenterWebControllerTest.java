package com.checkupai.app.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.checkupai.app.ops.OpsController;
import com.checkupai.app.web.CenterWebController.WebPrepAskRequest;
import com.checkupai.core.center.Center;
import com.checkupai.core.center.CenterDirectory;
import com.checkupai.core.center.CurrentCenter;
import com.checkupai.core.llm.LlmBudget;
import com.checkupai.core.llm.LlmUsage;
import com.checkupai.prep.qa.PrepAskResponse;
import com.checkupai.prep.qa.PrepAskResponse.Outcome;
import com.checkupai.prep.qa.PrepGuideRepository;
import com.checkupai.prep.qa.PrepGuideSearch;
import com.checkupai.prep.qa.PrepIntentClassifier;
import com.checkupai.prep.qa.PrepQaService;
import com.checkupai.prep.schedule.PrepRule;
import com.checkupai.prep.schedule.PrepRuleRepository;
import com.checkupai.prep.schedule.PrepScheduleService;
import com.checkupai.report.care.CareCardService;
import com.checkupai.report.result.ResultCheckService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import tools.jackson.databind.ObjectMapper;

class CenterWebControllerTest {

    @Test
    @DisplayName("CenterWebController.ask는 예산이 소진돼도 RULE 약물 안전 안내는 반환하고 LLM이 필요한 일반 질문만 예산 초과로 막는다 (지시서 020)")
    void exhaustedBudgetAllowsRuleGuardrailAndBlocksLlmAsk() {
        Center center = new Center("demo-b", "바름들 (가상)", "#3D5A99", "ko", new BigDecimal("0.30"), "02-0000-0299");
        CenterDirectory directory = mock(CenterDirectory.class);
        when(directory.findById("demo-b")).thenReturn(Optional.of(center));

        PrepRuleRepository ruleRepo = mock(PrepRuleRepository.class);
        when(ruleRepo.findByCenter("demo-b")).thenReturn(List.of(
                new PrepRule("chk_basic", "일반건강검진", "FASTING_FOOD", -8, "금식", "금식",
                        PrepRule.Category.FASTING, PrepRule.MergeStrategy.EARLIEST, "공단")));

        // demo-b 예산($0.30)이 이미 소진된 상태
        LlmBudget exhausted = new LlmBudget(
                () -> BigDecimal.ZERO,
                id -> new BigDecimal("0.30"),
                new LlmBudget.Properties(new BigDecimal("0.20")));
        ChatModel unusedModel = mock(ChatModel.class);
        ChatClient.Builder builder = ChatClient.builder(unusedModel);
        PrepQaService qaService = new PrepQaService(
                builder, mock(PrepGuideRepository.class), new PrepGuideSearch(), new PrepIntentClassifier(builder), exhausted);

        var controller = new CenterWebController(
                directory, ruleRepo, mock(PrepScheduleService.class), qaService,
                mock(ResultCheckService.class), mock(CareCardService.class), mock(ObjectMapper.class));

        // 1. RULE 차단 질문: 예산 소진 시에도 정상 안전 안내(HANDOFF_NURSE) 반환
        PrepAskResponse med = controller.ask("demo-b",
                new WebPrepAskRequest(List.of("chk_basic"), "아스피린 며칠 전부터 끊어야 하나요?"));
        assertThat(med.outcome()).isEqualTo(Outcome.HANDOFF_NURSE);
        assertThat(med.metrics().intentSource()).isEqualTo("RULE");
        assertThat(CurrentCenter.get()).isEmpty();

        // 2. LLM이 필요한 일반 준비 질문: LlmBudget.ExceededException(→ 429) 전파
        assertThatThrownBy(() -> controller.ask("demo-b",
                new WebPrepAskRequest(List.of("chk_basic"), "검사 몇 시간 전부터 물을 마시면 안 되나요?")))
                .isInstanceOf(LlmBudget.ExceededException.class);
        assertThat(CurrentCenter.get()).isEmpty();
    }

    @Test
    @DisplayName("OpsController는 기존 todayCostUsd(전체)를 유지하면서 demoTodayCostUsd(메인 데모)를 분리해 내려준다 (지시서 020)")
    void opsUsageReportsTotalAndDemoTodayCosts() {
        LlmUsage usage = mock(LlmUsage.class);
        Instant since = Instant.parse("2026-12-07T15:00:00Z");
        Instant today = Instant.parse("2026-12-20T15:00:00Z");
        when(usage.startOfDaysAgo(14)).thenReturn(since);
        when(usage.startOfToday()).thenReturn(today);
        when(usage.costSince(today)).thenReturn(new BigDecimal("0.45"));
        when(usage.demoCostSince(today)).thenReturn(new BigDecimal("0.15"));
        when(usage.byFeature(since)).thenReturn(List.of());
        when(usage.daily(since)).thenReturn(List.of());

        LlmBudget budget = new LlmBudget(() -> BigDecimal.ZERO, new LlmBudget.Properties(new BigDecimal("0.20")));
        OpsController.UsageResponse response = new OpsController(usage, budget).llmUsage(14);

        assertThat(response.todayCostUsd()).isEqualByComparingTo("0.45");
        assertThat(response.demoTodayCostUsd()).isEqualByComparingTo("0.15");
        assertThat(response.dailyBudgetUsd()).isEqualByComparingTo("0.20");
    }
}
