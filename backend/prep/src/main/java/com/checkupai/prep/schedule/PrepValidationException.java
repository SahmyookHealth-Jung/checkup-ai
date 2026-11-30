package com.checkupai.prep.schedule;

import java.util.List;
import java.util.stream.Collectors;

/** 준비 코치 API 요청 검증 실패 (HTTP 400). 원본 입력 값은 포함하지 않는다. */
public class PrepValidationException extends RuntimeException {

    public record FieldError(String field, String reason) {
    }

    private final List<FieldError> errors;

    public PrepValidationException(List<FieldError> errors) {
        super(errors.stream()
                .map(error -> error.field() + ": " + error.reason())
                .collect(Collectors.joining("; ")));
        this.errors = List.copyOf(errors);
    }

    public List<FieldError> errors() {
        return errors;
    }
}
