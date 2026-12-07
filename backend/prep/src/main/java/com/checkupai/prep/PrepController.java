package com.checkupai.prep;

import com.checkupai.core.center.Center;
import com.checkupai.core.center.CenterUnauthorizedException;
import com.checkupai.core.center.CurrentCenter;
import com.checkupai.core.json.JsonFieldErrors;
import com.checkupai.prep.qa.PrepAskRequest;
import com.checkupai.prep.qa.PrepAskResponse;
import com.checkupai.prep.qa.PrepQaService;
import com.checkupai.prep.schedule.PrepScheduleRequest;
import com.checkupai.prep.schedule.PrepScheduleResponse;
import com.checkupai.prep.schedule.PrepScheduleService;
import com.checkupai.prep.schedule.PrepValidationException;
import com.checkupai.prep.schedule.PrepValidationException.FieldError;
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
 * 검진 전 준비 코치 API (ADR 0016 결정 22).
 * <ul>
 *   <li>{@code POST /api/v1/prep/schedule}: 예약 맞춤 준비 일정 (LLM 호출 0회)</li>
 *   <li>{@code POST /api/v1/prep/ask}: 2중 약물 가드레일 + 센터 안내문 근거 답변</li>
 * </ul>
 * 공개 프로필에서는 {@code PublicDemoConfig}가 404로 차단한다.
 */
@RestController
@RequestMapping("/api/v1/prep")
public class PrepController {

    private final PrepScheduleService scheduleService;
    private final PrepQaService qaService;

    public PrepController(PrepScheduleService scheduleService, PrepQaService qaService) {
        this.scheduleService = scheduleService;
        this.qaService = qaService;
    }

    @PostMapping("/schedule")
    public PrepScheduleResponse schedule(@RequestBody PrepScheduleRequest request) {
        Center center = CurrentCenter.get()
                .orElseThrow(CenterUnauthorizedException::new);
        return scheduleService.build(center, request);
    }

    @PostMapping("/ask")
    public PrepAskResponse ask(@RequestBody PrepAskRequest request) {
        Center center = CurrentCenter.get()
                .orElseThrow(CenterUnauthorizedException::new);
        return qaService.ask(center, request);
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
}
