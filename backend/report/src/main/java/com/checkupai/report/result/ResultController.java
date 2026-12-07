package com.checkupai.report.result;

import com.checkupai.core.center.Center;
import com.checkupai.core.center.CenterUnauthorizedException;
import com.checkupai.core.center.CurrentCenter;
import com.checkupai.core.json.JsonFieldErrors;
import com.checkupai.core.llm.LlmBudget;
import com.checkupai.report.care.CareCardResponse;
import com.checkupai.report.care.CareCardService;
import com.checkupai.report.explanation.ExplanationResult;
import com.checkupai.report.explanation.ExplanationService;
import com.checkupai.report.result.ResultValidationException.FieldError;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 센터 결과 확인 API ({@code POST /api/v1/results/check}, ADR 0016 결정 3).
 *
 * <p>LLM을 부르지 않고 결과를 저장하지 않는다. 오류 응답에는 어느 필드가 왜 틀렸는지만 담고
 * 요청 값({@code value})이나 원본 입력을 되풀이하지 않는다.
 */
@RestController
@RequestMapping("/api/v1/results")
public class ResultController {

    private final ResultCheckService checkService;
    private final ExplanationService explanationService;
    private final CareCardService careCardService;
    private final LlmBudget llmBudget;

    public ResultController(ResultCheckService checkService, ExplanationService explanationService,
                            CareCardService careCardService, LlmBudget llmBudget) {
        this.checkService = checkService;
        this.explanationService = explanationService;
        this.careCardService = careCardService;
        this.llmBudget = llmBudget;
    }

    @PostMapping("/check")
    public ResultCheckResponse check(@RequestBody ResultCheckRequest request) {
        Center center = CurrentCenter.get()
                .orElseThrow(CenterUnauthorizedException::new);
        return checkService.check(center, request);
    }

    @PostMapping("/explain")
    public ResultExplainResponse explain(@RequestBody ResultCheckRequest request) {
        Center center = CurrentCenter.get()
                .orElseThrow(CenterUnauthorizedException::new);
        llmBudget.check(center);
        ResultCheckResponse checked = checkService.check(center, request);
        ResultExplanationConverter.Prepared prepared = ResultExplanationConverter.convert(request, checked);
        ExplanationResult explanation = explanationService.explain(prepared.extraction(), prepared.centerJudgments());
        return new ResultExplainResponse(center.id(), checked.examineeRef(), prepared.examDate(), explanation);
    }

    @PostMapping("/care-cards")
    public CareCardResponse careCards(@RequestBody ResultCheckRequest request) {
        Center center = CurrentCenter.get()
                .orElseThrow(CenterUnauthorizedException::new);
        ResultCheckResponse checked = checkService.check(center, request);
        return careCardService.generate(center, request, checked);
    }

    @ExceptionHandler(ResultValidationException.class)
    public ProblemDetail handleValidation(ResultValidationException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
        problem.setTitle("요청 형식이 올바르지 않습니다");
        problem.setProperty("errors", e.errors());
        return problem;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleUnreadable(HttpMessageNotReadableException e) {
        JsonFieldErrors.ErrorInfo info = JsonFieldErrors.describe(e.getCause(), targetType ->
                targetType == CenterJudgment.class
                        ? "허용되지 않은 판정 값입니다 (NORMAL_A, NORMAL_B, SUSPECT, DISEASED)"
                        : null);
        FieldError error = new FieldError(info.field(), info.reason());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST, error.field() + ": " + error.reason());
        problem.setTitle("요청 형식이 올바르지 않습니다");
        problem.setProperty("errors", List.of(error));
        return problem;
    }
}
