package com.checkupai.report.result;

import com.checkupai.core.center.Center;
import com.checkupai.core.center.CurrentCenter;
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
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException.Reference;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.exc.InvalidFormatException;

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
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        return checkService.check(center, request);
    }

    @PostMapping("/explain")
    public ResultExplainResponse explain(@RequestBody ResultCheckRequest request) {
        Center center = CurrentCenter.get()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        llmBudget.check(center);
        ResultCheckResponse checked = checkService.check(center, request);
        ResultExplanationConverter.Prepared prepared = ResultExplanationConverter.convert(request, checked);
        ExplanationResult explanation = explanationService.explain(prepared.extraction(), prepared.centerJudgments());
        return new ResultExplainResponse(center.id(), checked.examineeRef(), prepared.examDate(), explanation);
    }

    @PostMapping("/care-cards")
    public CareCardResponse careCards(@RequestBody ResultCheckRequest request) {
        Center center = CurrentCenter.get()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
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
        FieldError error = describeJsonError(e.getCause());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST, error.field() + ": " + error.reason());
        problem.setTitle("요청 형식이 올바르지 않습니다");
        problem.setProperty("errors", List.of(error));
        return problem;
    }

    private FieldError describeJsonError(Throwable cause) {
        if (cause instanceof InvalidFormatException ife) {
            String field = formatPath(ife.getPath());
            Class<?> targetType = ife.getTargetType();
            if (targetType == CenterJudgment.class) {
                return new FieldError(field, "허용되지 않은 판정 값입니다 (NORMAL_A, NORMAL_B, SUSPECT, DISEASED)");
            }
            if (targetType == Integer.class || targetType == int.class) {
                return new FieldError(field, "정수여야 합니다");
            }
            return new FieldError(field, "형식이 올바르지 않습니다");
        }
        if (cause instanceof DatabindException dbe) {
            String field = formatPath(dbe.getPath());
            return new FieldError(field, "형식이 올바르지 않습니다");
        }
        return new FieldError("request", "JSON 형식이 올바르지 않거나 비어 있습니다");
    }

    private String formatPath(List<Reference> path) {
        if (path == null || path.isEmpty()) {
            return "request";
        }
        StringBuilder sb = new StringBuilder();
        for (Reference ref : path) {
            if (ref.getPropertyName() != null) {
                if (!sb.isEmpty()) {
                    sb.append('.');
                }
                sb.append(ref.getPropertyName());
            } else if (ref.getIndex() >= 0) {
                sb.append('[').append(ref.getIndex()).append(']');
            }
        }
        return sb.isEmpty() ? "request" : sb.toString();
    }
}
