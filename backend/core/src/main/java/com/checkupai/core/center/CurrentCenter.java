package com.checkupai.core.center;

import java.util.Optional;

/**
 * 요청을 처리하는 동안 현재 인증된 센터를 보관하는 ThreadLocal.
 * 인터셉터가 preHandle에서 넣고 afterCompletion에서 반드시 지운다.
 */
public final class CurrentCenter {

    private static final ThreadLocal<Center> CURRENT = new ThreadLocal<>();

    private CurrentCenter() {
    }

    public static void set(Center center) {
        if (center == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(center);
        }
    }

    public static Optional<Center> get() {
        return Optional.ofNullable(CURRENT.get());
    }

    public static void clear() {
        CURRENT.remove();
    }
}
