package com.checkupai.report.result;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 결과 API 요청 검증 실패 (HTTP 400).
 * 어느 필드가 왜 틀렸는지만 담고, 요청 값({@code value})은 절대 포함하지 않는다.
 */
public class ResultValidationException extends RuntimeException {

    public record FieldError(String field, String reason) {
    }

    private final List<FieldError> errors;

    public ResultValidationException(List<FieldError> errors) {
        super(errors.stream()
                .map(error -> error.field() + ": " + error.reason())
                .collect(Collectors.joining("; ")));
        this.errors = List.copyOf(errors);
    }

    public List<FieldError> errors() {
        return errors;
    }
}
