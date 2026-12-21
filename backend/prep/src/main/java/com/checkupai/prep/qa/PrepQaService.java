package com.checkupai.prep.qa;

import com.checkupai.core.center.Center;
import com.checkupai.core.guardrail.GroundingValidator;
import com.checkupai.core.llm.LlmBudget;
import com.checkupai.core.llm.LlmCallContext;
import com.checkupai.prep.qa.PrepAskResponse.Citation;
import com.checkupai.prep.qa.PrepAskResponse.Metrics;
import com.checkupai.prep.qa.PrepAskResponse.Outcome;
import com.checkupai.prep.qa.PrepAskResponse.Sentence;
import com.checkupai.prep.schedule.PrepScheduleService;
import com.checkupai.prep.schedule.PrepValidationException;
import com.checkupai.prep.schedule.PrepValidationException.FieldError;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.AdvisorParams;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

/**
 * 검진 전 준비 질문 코치 서비스 (ADR 0016 결정 5·20~22).
 *
 * <ol>
 *   <li>1단계 결정적 규칙({@link PrepGuardrailRules}): 약 복용·진단 질문은 LLM 호출 없이 즉시 차단</li>
 *   <li>센터 하루 예산 검사({@link LlmBudget#check(Center)})</li>
 *   <li>2단계 LLM 의도 분류({@link PrepIntentClassifier}): 우회 약·진단 질문 차단(실패 시 보수적 차단)</li>
 *   <li>센터 안내문 BM25 검색({@link PrepGuideSearch}): 해당 센터의 안내문만 근거로 조회</li>
 *   <li>근거 기반 답변 생성 + 인용 번호·금지 표현 사후 검증</li>
 * </ol>
 */
@Service
public class PrepQaService {

    static final String FEATURE_ANSWER = "prep.qa.answer";
    static final String PROMPT_VERSION = "prep-qa-v2";
    static final int MIN_QUOTE_CHARS = GroundingValidator.DEFAULT_MIN_QUOTE_CHARS;
    private static final int MAX_QUESTION_CHARS = 300;
    private static final int TOP_K_GUIDES = 3;
    private static final Pattern EXAMINEE_REF = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final Logger log = LoggerFactory.getLogger(PrepQaService.class);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record AnswerDraft(boolean answered, List<DraftSentence> sentences) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record DraftSentence(String text, List<String> sources, String quote) {
    }

    private final ChatClient chatClient;
    private final PrepGuideRepository guideRepository;
    private final PrepGuideSearch guideSearch;
    private final PrepIntentClassifier intentClassifier;
    private final LlmBudget llmBudget;
    private final String answerPrompt;

    public PrepQaService(ChatClient.Builder chatClientBuilder, PrepGuideRepository guideRepository,
                         PrepGuideSearch guideSearch, PrepIntentClassifier intentClassifier, LlmBudget llmBudget) {
        this.chatClient = chatClientBuilder.build();
        this.guideRepository = guideRepository;
        this.guideSearch = guideSearch;
        this.intentClassifier = intentClassifier;
        this.llmBudget = llmBudget;
        this.answerPrompt = loadPrompt("prompts/" + PROMPT_VERSION + ".st");
    }

    public PrepAskResponse ask(Center center, PrepAskRequest request) {
        long started = System.nanoTime();
        String question = validate(request);
        String examineeRef = request.examineeRef();

        // 1. 결정적 규칙 가드레일 (LLM 호출 0회)
        PrepGuardrailRules.Flags flags = PrepGuardrailRules.check(question);
        if (flags.medication()) {
            return handoffNurse(center, examineeRef, "RULE", "MEDICATION", 0, started);
        }
        if (flags.diagnosis()) {
            return refusedDiagnosis(center, examineeRef, "RULE", "DIAGNOSIS", 0, started);
        }

        // 2. 센터 예산 검사 후 LLM 2단계 의도 분류
        llmBudget.check(center);
        PrepIntentClassifier.Intent intent = intentClassifier.classify(question);
        if (intent == PrepIntentClassifier.Intent.MEDICATION) {
            return handoffNurse(center, examineeRef, "LLM", "MEDICATION", 0, started);
        }
        if (intent == PrepIntentClassifier.Intent.DIAGNOSIS) {
            return refusedDiagnosis(center, examineeRef, "LLM", "DIAGNOSIS", 0, started);
        }

        // 3. 해당 센터의 안내문만 검색
        List<PrepGuide> centerGuides = guideRepository.findByCenter(center.id());
        List<PrepGuide> retrieved = guideSearch.search(centerGuides, question, request.examCodes(), TOP_K_GUIDES);
        if (retrieved.isEmpty()) {
            return outOfScope(center, examineeRef, "LLM", "PREP_GUIDE", 0, started);
        }

        // 4. 근거 문단으로만 답변 생성 + 인용·근거 구절·숫자·가드레일 검증
        Map<String, PrepGuide> guideByLabel = new LinkedHashMap<>();
        Map<String, String> allowedTexts = new LinkedHashMap<>();
        for (int i = 0; i < retrieved.size(); i++) {
            String label = "G" + (i + 1);
            PrepGuide guide = retrieved.get(i);
            guideByLabel.put(label, guide);
            allowedTexts.put(label, guide.content());
        }

        AnswerDraft draft = generateAnswer(question, guideByLabel);
        if (draft == null || !draft.answered() || draft.sentences() == null || draft.sentences().isEmpty()) {
            return outOfScope(center, examineeRef, "LLM", "PREP_GUIDE", retrieved.size(), started);
        }

        Map<String, Integer> citationNumbers = new LinkedHashMap<>();
        List<Sentence> kept = new ArrayList<>();
        for (DraftSentence sentence : draft.sentences()) {
            if (sentence == null || sentence.text() == null || sentence.text().isBlank()
                    || sentence.sources() == null || sentence.sources().isEmpty()) {
                continue;
            }
            if (PrepGuardrailRules.answerViolatesGuardrail(sentence.text())) {
                log.info("준비 코치 답 사후 검사에서 금지 표현 차단 (center={})", center.id());
                return handoffNurse(center, examineeRef, "ANSWER_GUARD", "MEDICATION", retrieved.size(), started);
            }
            Set<String> validLabels = new LinkedHashSet<>();
            for (String src : sentence.sources()) {
                String label = src == null ? "" : src.strip().replaceAll("[\\[\\]]", "").toUpperCase(Locale.ROOT);
                if (guideByLabel.containsKey(label)) {
                    validLabels.add(label);
                }
            }
            if (validLabels.isEmpty()) {
                continue;
            }
            List<String> validLabelList = List.copyOf(validLabels);
            if (!GroundingValidator.quoteSupported(sentence.quote(), validLabelList, allowedTexts, MIN_QUOTE_CHARS)) {
                log.debug("준비 코치 근거 구절 불일치 (center={}, sources={})", center.id(), validLabelList);
                continue;
            }
            String groundsText = validLabelList.stream()
                    .map(allowedTexts::get)
                    .collect(Collectors.joining("\n"));
            if (!GroundingValidator.numbersGrounded(sentence.text(), groundsText)) {
                log.debug("준비 코치 근거 숫자 불일치 (center={}, sources={})", center.id(), validLabelList);
                continue;
            }
            List<Integer> nums = new ArrayList<>();
            for (String label : validLabelList) {
                int num = citationNumbers.computeIfAbsent(label, l -> citationNumbers.size() + 1);
                nums.add(num);
            }
            kept.add(new Sentence(sentence.text().strip(), List.copyOf(nums)));
        }

        if (kept.isEmpty()) {
            return outOfScope(center, examineeRef, "LLM", "PREP_GUIDE", retrieved.size(), started);
        }

        List<Citation> citations = citationNumbers.entrySet().stream()
                .map(entry -> {
                    PrepGuide g = guideByLabel.get(entry.getKey());
                    return new Citation(entry.getValue(), g.guideKey(), g.title(), g.sourceCitation());
                })
                .toList();

        return new PrepAskResponse(
                center.id(),
                examineeRef,
                Outcome.ANSWERED,
                List.copyOf(kept),
                null,
                citations,
                center.nursePhone(),
                PrepScheduleService.PREP_DISCLAIMER,
                new Metrics("LLM", "PREP_GUIDE", retrieved.size(), elapsedMs(started)));
    }

    private AnswerDraft generateAnswer(String question, Map<String, PrepGuide> guideByLabel) {
        String guidesBlock = guideByLabel.entrySet().stream()
                .map(e -> "[" + e.getKey() + "] " + e.getValue().title() + "\n" + e.getValue().content())
                .collect(Collectors.joining("\n\n"));
        try {
            return chatClient.prompt()
                    .system(sys -> sys.text(answerPrompt).param("guides", guidesBlock))
                    .user(user -> user.text("<질문>\n{question}\n</질문>").param("question", question))
                    .options(ChatOptions.builder().maxTokens(800))
                    .advisors(AdvisorParams.ENABLE_NATIVE_STRUCTURED_OUTPUT)
                    .advisors(advisor -> advisor.param(LlmCallContext.FEATURE, FEATURE_ANSWER))
                    .call()
                    .entity(AnswerDraft.class);
        } catch (LlmBudget.ExceededException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("준비 코치 답변 생성 실패: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    private String validate(PrepAskRequest request) {
        List<FieldError> errors = new ArrayList<>();
        if (request == null) {
            errors.add(new FieldError("request", "요청 본문이 없습니다"));
            throw new PrepValidationException(errors);
        }
        if (request.examineeRef() != null && !request.examineeRef().isBlank()
                && !EXAMINEE_REF.matcher(request.examineeRef()).matches()) {
            errors.add(new FieldError("examineeRef", "1~64자의 영문, 숫자, '-', '_'만 허용합니다"));
        }
        if (request.question() == null || request.question().isBlank()) {
            errors.add(new FieldError("question", "질문이 비어 있습니다"));
        } else if (request.question().length() > MAX_QUESTION_CHARS) {
            errors.add(new FieldError("question", "질문은 " + MAX_QUESTION_CHARS + "자까지 받습니다"));
        }
        if (!errors.isEmpty()) {
            throw new PrepValidationException(errors);
        }
        return request.question().strip();
    }

    private static PrepAskResponse handoffNurse(Center center, String examineeRef, String source, String intent,
                                                int guides, long started) {
        String phonePart = center.nursePhone() == null || center.nursePhone().isBlank()
                ? "검진센터 간호사"
                : "검진센터 간호사(" + center.nursePhone() + ")";
        String message = "복용 중인 약물(혈압약·당뇨약·항혈전제·영양제 등)의 중단이나 복용 시간 조정은 개인 병력과 처방에 따라 달라 "
                + "AI가 안내할 수 없습니다. 반드시 처방 의사 또는 " + phonePart + "와 상담해 주세요.";
        return new PrepAskResponse(
                center.id(), examineeRef, Outcome.HANDOFF_NURSE, List.of(), message, List.of(),
                center.nursePhone(), PrepScheduleService.PREP_DISCLAIMER,
                new Metrics(source, intent, guides, elapsedMs(started)));
    }

    private static PrepAskResponse refusedDiagnosis(Center center, String examineeRef, String source, String intent,
                                                    int guides, long started) {
        String message = "증상이나 질환 여부에 대한 진단·판단은 AI가 할 수 없습니다. 정확한 확인은 의료진과 상담해 주세요.";
        return new PrepAskResponse(
                center.id(), examineeRef, Outcome.REFUSED_DIAGNOSIS, List.of(), message, List.of(),
                center.nursePhone(), PrepScheduleService.PREP_DISCLAIMER,
                new Metrics(source, intent, guides, elapsedMs(started)));
    }

    private static PrepAskResponse outOfScope(Center center, String examineeRef, String source, String intent,
                                              int guides, long started) {
        String phonePart = center.nursePhone() == null || center.nursePhone().isBlank()
                ? "검진센터"
                : "검진센터(" + center.nursePhone() + ")";
        String message = "제공된 검진센터 준비 안내문에서 해당 내용을 찾지 못했습니다. 정확한 안내는 " + phonePart + "로 문의해 주세요.";
        return new PrepAskResponse(
                center.id(), examineeRef, Outcome.OUT_OF_SCOPE, List.of(), message, List.of(),
                center.nursePhone(), PrepScheduleService.PREP_DISCLAIMER,
                new Metrics(source, intent, guides, elapsedMs(started)));
    }

    private static long elapsedMs(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }

    private static String loadPrompt(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
