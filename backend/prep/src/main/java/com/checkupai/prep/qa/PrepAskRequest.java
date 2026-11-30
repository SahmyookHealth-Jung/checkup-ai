package com.checkupai.prep.qa;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/** {@code POST /api/v1/prep/ask} 요청. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PrepAskRequest(
        String examineeRef,
        List<String> examCodes,
        String question) {
}
