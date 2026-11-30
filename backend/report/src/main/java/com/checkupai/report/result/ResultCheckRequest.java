package com.checkupai.report.result;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/**
 * 센터 결과 API 요청 (ADR 0016 결정 3·8).
 * 모르는 필드는 무시해 이후 단계(예: 4단계 {@code findings})에서 기존 센터 요청이 깨지지 않게 한다.
 * 이름·주민번호·연락처는 받지 않고 가명 키({@code examineeRef})만 받는다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ResultCheckRequest(
        String examineeRef,
        String sex,
        Integer age,
        String language,
        List<Exam> exams) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Exam(String date, List<Item> items) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Item(String code, String value, String unit, CenterJudgment judgment) {
    }
}
