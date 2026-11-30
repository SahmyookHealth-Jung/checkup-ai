package com.checkupai.app;

import com.checkupai.core.center.Center;
import com.checkupai.core.center.CenterDirectory;
import com.checkupai.core.center.CurrentCenter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 센터 API({@code /api/v1/**})의 {@code X-Center-Key} 헤더 인증 인터셉터 (ADR 0016 결정 11).
 *
 * <p>키가 없거나 조회되지 않거나 폐기된 경우를 구분하지 않고 모두 401을 돌려준다.
 * 공개 프로필에서는 {@link PublicDemoConfig}가 먼저 실행되어 404를 돌려준다.
 * 키 값은 어떤 로그에도 남기지 않는다.
 */
@Configuration
public class CenterAuthConfig implements WebMvcConfigurer, HandlerInterceptor {

    public static final String HEADER_NAME = "X-Center-Key";

    private final CenterDirectory centerDirectory;

    public CenterAuthConfig(CenterDirectory centerDirectory) {
        this.centerDirectory = centerDirectory;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this)
                .addPathPatterns("/api/v1/**")
                .order(0);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        CurrentCenter.clear();
        // 이 저장소는 RouterFunction을 쓰지 않으므로 컨트롤러 API는 모두 HandlerMethod다.
        // 매핑 없는 /api/v1/ 경로(정적 리소스 처리기)는 통과시켜 404가 나가게 한다.
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }
        String rawKey = request.getHeader(HEADER_NAME);
        Optional<Center> center = centerDirectory.findByKey(rawKey);
        if (center.isEmpty()) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return false;
        }
        CurrentCenter.set(center.get());
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        CurrentCenter.clear();
    }
}
