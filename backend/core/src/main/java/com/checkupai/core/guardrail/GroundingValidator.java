package com.checkupai.core.guardrail;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LLM이 생성한 답 문장의 근거 구절(quote)과 숫자를 허용된 근거 본문과 대조하는 공용 검증기.
 *
 * <p>{@code report}와 {@code prep} 모듈은 서로 참조할 수 없으므로({@code CLAUDE.md} 모듈 의존 규칙),
 * 웹·도메인 의존이 없는 근거 대조 로직을 {@code core}에 두고 두 모듈이 함께 사용한다.
 */
public final class GroundingValidator {

    /** 근거 구절의 기본 최소 길이 (공백·쌍점을 뺀 글자 수) */
    public static final int DEFAULT_MIN_QUOTE_CHARS = 10;

    private static final Pattern NUMBER = Pattern.compile("(?<![\\d.])\\d+(?:\\.\\d+)?");

    private GroundingValidator() {
    }

    /**
     * 근거 구절이 인용한 근거 문단 중 하나에 글자 그대로 있는지 확인한다.
     * 공백, 쌍점(: / ：), 앞뒤 따옴표·문장부호는 무시하고, 숫자·하이픈·빗금은 그대로 비교한다.
     */
    public static boolean quoteSupported(String quote, List<String> sources, Map<String, String> allowedTexts,
                                         int minQuoteChars) {
        String normalizedQuote = normalize(quote);
        if (normalizedQuote.length() < minQuoteChars || sources == null || allowedTexts == null) {
            return false;
        }
        return sources.stream()
                .map(GroundingValidator::normalizeLabel)
                .map(allowedTexts::get)
                .anyMatch(text -> text != null && normalize(text).contains(normalizedQuote));
    }

    /** 후보 문장 속 모든 숫자가 근거 텍스트에 존재하는지 확인한다 ("126"과 "126.0"은 같은 수로 본다). */
    public static boolean numbersGrounded(String candidateText, String groundsText) {
        return numbersOf(groundsText).containsAll(numbersOf(candidateText));
    }

    /** 텍스트 속 숫자를 값 기준으로 모은다 ("126"과 "126.0"은 같다). */
    public static Set<String> numbersOf(String text) {
        if (text == null || text.isEmpty()) {
            return Set.of();
        }
        Set<String> numbers = new HashSet<>();
        Matcher matcher = NUMBER.matcher(text);
        while (matcher.find()) {
            numbers.add(new BigDecimal(matcher.group()).stripTrailingZeros().toPlainString());
        }
        return numbers;
    }

    static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("[\\s:：]+", "").replaceAll("^[\"'“”‘’.,…]+|[\"'“”‘’.,…]+$", "");
    }

    static String normalizeLabel(String source) {
        return source == null ? "" : source.strip().replaceAll("[\\[\\]]", "");
    }
}
