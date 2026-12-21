package com.checkupai.prep.qa;

import com.checkupai.core.llm.LlmBudget;
import com.checkupai.core.llm.LlmCallContext;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.AdvisorParams;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * 준비 코치 2단계(LLM) 질문 의도 분류기 (ADR 0016 결정 20).
 * 호출 실패나 알 수 없는 분류 결과는 안전을 위해 보수적으로 {@link Intent#MEDICATION}으로 처리한다.
 */
@Component
public class PrepIntentClassifier {

    static final String FEATURE = "prep.qa.intent";
    private static final Logger log = LoggerFactory.getLogger(PrepIntentClassifier.class);

    public enum Intent {
        MEDICATION, DIAGNOSIS, PREP_GUIDE
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Draft(String intent, String reason) {
    }

    private final ChatClient chatClient;
    private final String systemPrompt;

    public PrepIntentClassifier(ChatClient.Builder chatClientBuilder) {
        this.chatClient = chatClientBuilder.build();
        this.systemPrompt = loadPrompt("prompts/prep-intent-v1.st");
    }

    public Intent classify(String question) {
        try {
            Draft draft = chatClient.prompt()
                    .system(systemPrompt)
                    .user(user -> user.text("<질문>\n{question}\n</질문>").param("question", question))
                    .options(ChatOptions.builder().maxTokens(120))
                    .advisors(AdvisorParams.ENABLE_NATIVE_STRUCTURED_OUTPUT)
                    .advisors(advisor -> advisor.param(LlmCallContext.FEATURE, FEATURE))
                    .call()
                    .entity(Draft.class);
            if (draft == null || draft.intent() == null) {
                log.warn("준비 질문 분류 응답이 비어 있어 보수적으로 MEDICATION으로 처리한다");
                return Intent.MEDICATION;
            }
            return switch (draft.intent().strip().toUpperCase(Locale.ROOT)) {
                case "PREP_GUIDE" -> Intent.PREP_GUIDE;
                case "DIAGNOSIS" -> Intent.DIAGNOSIS;
                default -> Intent.MEDICATION;
            };
        } catch (LlmBudget.ExceededException e) {
            throw e;
        } catch (RuntimeException e) {
            // 보수적 실패(fail-closed): 분류가 실패하면 약 질문 가능성을 배제하지 않고 간호사 연결로 넘긴다
            log.warn("준비 질문 분류 실패, 보수적으로 MEDICATION으로 처리: {}", e.getClass().getSimpleName());
            return Intent.MEDICATION;
        }
    }

    private static String loadPrompt(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
