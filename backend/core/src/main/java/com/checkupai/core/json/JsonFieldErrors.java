package com.checkupai.core.json;

import java.util.List;
import java.util.function.Function;
import tools.jackson.core.JacksonException.Reference;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.exc.InvalidFormatException;

/**
 * Jackson 3 역직렬화 예외({@link DatabindException})에서 오류 필드 경로와 이유를 뽑아낸다.
 *
 * <p>원본 입력 값은 절대 포함하지 않는다 (의료 가드레일 원칙 7).
 */
public final class JsonFieldErrors {

    public record ErrorInfo(String field, String reason) {
    }

    private JsonFieldErrors() {
    }

    public static ErrorInfo describe(Throwable cause) {
        return describe(cause, null);
    }

    public static ErrorInfo describe(Throwable cause, Function<Class<?>, String> customTypeMessage) {
        if (cause instanceof InvalidFormatException ife) {
            String field = formatPath(ife.getPath());
            Class<?> targetType = ife.getTargetType();
            if (customTypeMessage != null && targetType != null) {
                String custom = customTypeMessage.apply(targetType);
                if (custom != null) {
                    return new ErrorInfo(field, custom);
                }
            }
            if (targetType == Integer.class || targetType == int.class) {
                return new ErrorInfo(field, "정수여야 합니다");
            }
            return new ErrorInfo(field, "형식이 올바르지 않습니다");
        }
        if (cause instanceof DatabindException dbe) {
            String field = formatPath(dbe.getPath());
            return new ErrorInfo(field, "형식이 올바르지 않습니다");
        }
        return new ErrorInfo("request", "JSON 형식이 올바르지 않거나 비어 있습니다");
    }

    static String formatPath(List<Reference> path) {
        if (path == null || path.isEmpty()) {
            return "request";
        }
        StringBuilder sb = new StringBuilder();
        for (Reference ref : path) {
            if (ref.getPropertyName() != null) {
                if (!sb.isEmpty()) {
                    sb.append('.');
                }
                sb.append(ref.getPropertyName());
            } else if (ref.getIndex() >= 0) {
                sb.append('[').append(ref.getIndex()).append(']');
            }
        }
        return sb.isEmpty() ? "request" : sb.toString();
    }
}
