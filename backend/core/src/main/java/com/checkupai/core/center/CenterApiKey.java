package com.checkupai.core.center;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/** 센터 API 키 생성과 해시 규칙 (ADR 0016 결정 11). 평문 키는 DB·로그에 남기지 않는다. */
public final class CenterApiKey {

    public static final String PREFIX = "ck_";
    public static final int KEY_PREFIX_LENGTH = 10;
    private static final int RANDOM_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private CenterApiKey() {
    }

    /** {@code ck_} + SecureRandom 32바이트의 base64url(패딩 없음, 총 46자). */
    public static String generate() {
        byte[] bytes = new byte[RANDOM_BYTES];
        RANDOM.nextBytes(bytes);
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** 키 전체의 SHA-256 소문자 16진수(64자). */
    public static String sha256Hex(String rawKey) {
        if (rawKey == null) {
            throw new IllegalArgumentException("rawKey must not be null");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawKey.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm not available", e);
        }
    }

    /** 사람이 어느 키인지 알아보는 앞 10자. */
    public static String prefix(String rawKey) {
        if (rawKey == null) {
            throw new IllegalArgumentException("rawKey must not be null");
        }
        return rawKey.substring(0, Math.min(KEY_PREFIX_LENGTH, rawKey.length()));
    }
}
