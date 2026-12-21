package com.checkupai.report.followup;

import com.checkupai.report.explanation.EvalProperties;
import com.checkupai.report.extraction.CheckupReport;
import com.checkupai.report.extraction.ItemCode;
import com.checkupai.report.followup.FollowupContextBuilder.FollowupContext;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 후속 질문 평가 API (ADR 0011 5절). 고정한 추출 결과와 질문으로
 * 문맥만 만들거나(/context, LLM 호출 없음) 답까지 만든다(/answer, Haiku 1회).
 *
 * <pre>
 * curl -X POST -H 'Content-Type: application/json' localhost:8080/api/eval/followup/context \
 *   -d '{"report": {...}, "question": "eGFR 44면 무슨 뜻이에요?", "itemCodes": ["EGFR"], "budgetChars": 8000}'
 * </pre>
 */
@RestController
@RequestMapping("/api/eval/followup")
@EnableConfigurationProperties(FollowupProperties.class)
public class EvalFollowupController {

    /**
     * @param report 고정한 추출 결과의 report (평가 API와 같은 모양)
     * @param itemCodes 화면에서 고른 항목. 비우면 질문과 결과지로 정한다
     * @param budgetChars 비우면 설정값
     * @param ranking 범위 안 순위 방식. 비우면 서비스와 같은 BM25 (벡터는 비교 평가용)
     */
    public record ContextRequest(CheckupReport report, String question, List<ItemCode> itemCodes, Integer budgetChars,
                                 FollowupContextBuilder.Ranking ranking) {
    }

    private final FollowupContextBuilder builder;
    private final FollowupService service;
    private final EvalProperties evalProperties;
    private final FollowupProperties properties;

    public EvalFollowupController(FollowupContextBuilder builder, FollowupService service, EvalProperties evalProperties,
                                  FollowupProperties properties) {
        this.builder = builder;
        this.service = service;
        this.evalProperties = evalProperties;
        this.properties = properties;
    }

    @PostMapping("/context")
    public FollowupContext context(@RequestBody ContextRequest request) {
        check(request);
        int budget = request.budgetChars() == null ? properties.budgetChars() : request.budgetChars();
        return builder.build(request.report(), request.question(), request.itemCodes(), budget,
                request.ranking() == null ? FollowupContextBuilder.Ranking.BM25 : request.ranking());
    }

    /** 답까지 만든다 (Haiku 1회). 예산과 순위는 서비스 설정 그대로며, 평가용으로 llmDecision 비교를 유지한다 */
    @PostMapping("/answer")
    public FollowupService.FollowupResult answer(@RequestBody ContextRequest request) {
        check(request);
        return service.answerForEval(request.report(), request.question(), request.itemCodes());
    }

    /** @param diagnosis 분류 호출이 실패하면 null (서비스는 이때 진단 질문으로 본다) */
    public record IntentResponse(Boolean diagnosis, String error) {
    }

    /** 질문 분류만 (Haiku 1회). 분류 흔들림 측정용이라 report와 itemCodes는 쓰지 않는다 */
    @PostMapping("/intent")
    public IntentResponse intent(@RequestBody ContextRequest request) {
        check(request);
        try {
            return new IntentResponse(service.classify(request.question()), null);
        } catch (RuntimeException e) {
            return new IntentResponse(null, e.getClass().getSimpleName());
        }
    }

    private void check(ContextRequest request) {
        if (!evalProperties.endpointsEnabled()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (request == null || request.question() == null || request.question().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "question이 없다");
        }
    }
}
