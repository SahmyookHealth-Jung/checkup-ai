package com.checkupai.core.center;

/**
 * 센터 API 요청에 유효한 {@link CurrentCenter}가 없을 때 던지는 인증 예외 (HTTP 401).
 *
 * <p>{@code CenterAuthConfig} 인터셉터와 컨트롤러 방어 경로가 같은 {@code ProblemDetail} 형식과
 * 고정 문구를 쓰도록 공통 상수를 함께 둔다. 받은 키 값은 어떤 메시지와 로그에도 담지 않는다.
 */
public class CenterUnauthorizedException extends RuntimeException {

    public static final String TITLE = "센터 키가 없거나 올바르지 않습니다";
    public static final String DETAIL = "X-Center-Key 헤더에 유효한 센터 API 키가 필요합니다.";

    public CenterUnauthorizedException() {
        super(TITLE);
    }
}
