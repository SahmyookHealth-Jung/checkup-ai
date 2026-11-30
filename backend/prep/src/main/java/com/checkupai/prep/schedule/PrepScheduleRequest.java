package com.checkupai.prep.schedule;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/** {@code POST /api/v1/prep/schedule} 요청. 모르는 필드는 무시한다. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PrepScheduleRequest(
        String examineeRef,
        String examDateTime,
        List<String> examCodes) {
}
