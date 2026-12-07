package com.checkupai.app.web;

import com.checkupai.core.center.Center;
import com.checkupai.core.center.CenterDemoSample;
import com.checkupai.core.center.CenterDirectory;
import com.checkupai.core.center.CurrentCenter;
import com.checkupai.core.json.JsonFieldErrors;
import com.checkupai.core.llm.LlmBudget;
import com.checkupai.prep.qa.PrepAskRequest;
import com.checkupai.prep.qa.PrepAskResponse;
import com.checkupai.prep.qa.PrepQaService;
import com.checkupai.prep.schedule.PrepRule;
import com.checkupai.prep.schedule.PrepRuleRepository;
import com.checkupai.prep.schedule.PrepScheduleRequest;
import com.checkupai.prep.schedule.PrepScheduleResponse;
import com.checkupai.prep.schedule.PrepScheduleService;
import com.checkupai.prep.schedule.PrepValidationException;
import com.checkupai.prep.schedule.PrepValidationException.FieldError;
import com.checkupai.report.care.CareCardResponse;
import com.checkupai.report.care.CareCardResponse.DepartmentCard;
import com.checkupai.report.care.CareCardResponse.Metrics;
import com.checkupai.report.care.CareCardResponse.OngoingCareItem;
import com.checkupai.report.care.CareCardService;
import com.checkupai.report.explanation.ExplanationResult.ReviewNotice;
import com.checkupai.report.result.ResultCheckRequest;
import com.checkupai.report.result.ResultCheckResponse;
import com.checkupai.report.result.ResultCheckService;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/**
 * 센터 이름 웹(데모 전용) API ({@code /api/web/**}, ADR 0016 결정 25·28·29·30, 지시서 009).
 *
 * <p>센터 키 헤더({@code X-Center-Key})를 읽지 않고 경로의 {@code centerId}로 센터를 결정한다.
 * 요청 동안 {@link CurrentCenter}를 설정해 {@code llm_call_log.center_id}와 센터 하루 예산을 적용하고,
 * 종료 시 반드시 해제한다. 진료 연계 카드는 DB에 저장된 합성 샘플({@code center_demo_sample})로만 계산한다.
 */
@RestController
@RequestMapping("/api/web")
public class CenterWebController {

    private static final String WEB_EXAMINEE_REF = "WEB-DEMO";
    private static final int MAX_WEB_QUESTION_CHARS = 200;

    public record CenterSummary(String id, String name, String brandColor) {
    }

    public record ExamOption(String code, String name) {
    }

    public record SampleSummary(String key, String label) {
    }

    public record CenterProfileResponse(
            String id,
            String name,
            String brandColor,
            String nursePhone,
            List<ExamOption> exams,
            List<SampleSummary> samples) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WebPrepScheduleRequest(String examDateTime, List<String> examCodes) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WebPrepAskRequest(List<String> examCodes, String question) {
    }

    /** {@code /api/v1/results/care-cards} 응답에 {@code sample: {key, label}}을 더한 웹 응답. */
    public record WebCareCardResponse(
            SampleSummary sample,
            String centerId,
            String examineeRef,
            LocalDate examDate,
            List<DepartmentCard> cards,
            List<OngoingCareItem> ongoingCare,
            List<ReviewNotice> needsReview,
            String disclaimer,
            Metrics metrics) {

        static WebCareCardResponse of(CenterDemoSample sample, CareCardResponse care) {
            return new WebCareCardResponse(
                    new SampleSummary(sample.sampleKey(), sample.label()),
                    care.centerId(),
                    care.examineeRef(),
                    care.examDate(),
                    care.cards(),
                    care.ongoingCare(),
                    care.needsReview(),
                    care.disclaimer(),
                    care.metrics());
        }
    }

    private final CenterDirectory centerDirectory;
    private final PrepRuleRepository prepRuleRepository;
    private final PrepScheduleService prepScheduleService;
    private final PrepQaService prepQaService;
    private final ResultCheckService resultCheckService;
    private final CareCardService careCardService;
    private final LlmBudget llmBudget;
    private final ObjectMapper objectMapper;

    public CenterWebController(
            CenterDirectory centerDirectory,
            PrepRuleRepository prepRuleRepository,
            PrepScheduleService prepScheduleService,
            PrepQaService prepQaService,
            ResultCheckService resultCheckService,
            CareCardService careCardService,
            LlmBudget llmBudget,
            ObjectMapper objectMapper) {
        this.centerDirectory = centerDirectory;
        this.prepRuleRepository = prepRuleRepository;
        this.prepScheduleService = prepScheduleService;
        this.prepQaService = prepQaService;
        this.resultCheckService = resultCheckService;
        this.careCardService = careCardService;
        this.llmBudget = llmBudget;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/centers")
    public List<CenterSummary> listCenters() {
        return centerDirectory.findAll().stream()
                .map(c -> new CenterSummary(c.id(), c.name(), c.brandColor()))
                .toList();
    }

    @GetMapping("/{centerId}/profile")
    public CenterProfileResponse profile(@PathVariable String centerId) {
        Center center = requireCenter(centerId);
        List<ExamOption> exams = distinctExams(center.id());
        List<SampleSummary> samples = centerDirectory.demoSamples(center.id()).stream()
                .map(s -> new SampleSummary(s.sampleKey(), s.label()))
                .toList();
        return new CenterProfileResponse(
                center.id(),
                center.name(),
                center.brandColor(),
                center.nursePhone(),
                exams,
                samples);
    }

    @PostMapping("/{centerId}/prep/schedule")
    public PrepScheduleResponse schedule(
            @PathVariable String centerId,
            @RequestBody WebPrepScheduleRequest request) {
        Center center = requireCenter(centerId);
        if (request == null) {
            throw new PrepValidationException(List.of(new FieldError("request", "요청 본문이 없습니다")));
        }
        CurrentCenter.set(center);
        try {
            PrepScheduleRequest serviceRequest = new PrepScheduleRequest(
                    WEB_EXAMINEE_REF,
                    request.examDateTime(),
                    request.examCodes());
            return prepScheduleService.build(center, serviceRequest);
        } finally {
            CurrentCenter.clear();
        }
    }

    @PostMapping("/{centerId}/prep/ask")
    public PrepAskResponse ask(
            @PathVariable String centerId,
            @RequestBody WebPrepAskRequest request) {
        Center center = requireCenter(centerId);
        validateWebAsk(center, request);

        CurrentCenter.set(center);
        try {
            llmBudget.check(center);
            PrepAskRequest serviceRequest = new PrepAskRequest(
                    WEB_EXAMINEE_REF,
                    request.examCodes(),
                    request.question());
            return prepQaService.ask(center, serviceRequest);
        } finally {
            CurrentCenter.clear();
        }
    }

    @GetMapping("/{centerId}/samples/{sampleKey}/care-cards")
    public WebCareCardResponse sampleCareCards(
            @PathVariable String centerId,
            @PathVariable String sampleKey) {
        Center center = requireCenter(centerId);
        CenterDemoSample sample = centerDirectory.findDemoSample(center.id(), sampleKey)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));

        ResultCheckRequest checkRequest = objectMapper.readValue(sample.requestJson(), ResultCheckRequest.class);
        CurrentCenter.set(center);
        try {
            ResultCheckResponse checked = resultCheckService.check(center, checkRequest);
            CareCardResponse care = careCardService.generate(center, checkRequest, checked);
            return WebCareCardResponse.of(sample, care);
        } finally {
            CurrentCenter.clear();
        }
    }

    @ExceptionHandler(PrepValidationException.class)
    public ProblemDetail handleValidation(PrepValidationException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
        problem.setTitle("요청 형식이 올바르지 않습니다");
        problem.setProperty("errors", e.errors());
        return problem;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleUnreadable(HttpMessageNotReadableException e) {
        JsonFieldErrors.ErrorInfo info = JsonFieldErrors.describe(e.getCause());
        FieldError error = new FieldError(info.field(), info.reason());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST, error.field() + ": " + error.reason());
        problem.setTitle("요청 형식이 올바르지 않습니다");
        problem.setProperty("errors", List.of(error));
        return problem;
    }

    private Center requireCenter(String centerId) {
        return centerDirectory.findById(centerId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private List<ExamOption> distinctExams(String centerId) {
        Map<String, String> byCode = new LinkedHashMap<>();
        for (PrepRule rule : prepRuleRepository.findByCenter(centerId)) {
            byCode.putIfAbsent(rule.examCode(), rule.examName());
        }
        return byCode.entrySet().stream()
                .map(e -> new ExamOption(e.getKey(), e.getValue()))
                .toList();
    }

    private void validateWebAsk(Center center, WebPrepAskRequest request) {
        List<FieldError> errors = new ArrayList<>();
        if (request == null) {
            errors.add(new FieldError("request", "요청 본문이 없습니다"));
            throw new PrepValidationException(errors);
        }
        String question = request.question();
        if (question == null || question.isBlank()) {
            errors.add(new FieldError("question", "질문이 비어 있습니다"));
        } else if (question.length() > MAX_WEB_QUESTION_CHARS) {
            errors.add(new FieldError("question", "질문은 " + MAX_WEB_QUESTION_CHARS + "자까지 받습니다"));
        }

        List<String> examCodes = request.examCodes();
        if (examCodes == null || examCodes.isEmpty()) {
            errors.add(new FieldError("examCodes", "검사를 하나 이상 선택해 주세요"));
        } else {
            Set<String> validCodes = distinctExams(center.id()).stream()
                    .map(ExamOption::code)
                    .collect(java.util.stream.Collectors.toSet());
            boolean hasInvalid = examCodes.stream()
                    .anyMatch(code -> code == null || code.isBlank() || !validCodes.contains(code));
            if (hasInvalid) {
                errors.add(new FieldError("examCodes", "이 센터에 등록되지 않은 검사 코드가 포함되어 있습니다"));
            }
        }

        if (!errors.isEmpty()) {
            throw new PrepValidationException(errors);
        }
    }
}
