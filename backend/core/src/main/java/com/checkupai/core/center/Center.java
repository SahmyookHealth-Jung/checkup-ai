package com.checkupai.core.center;

import java.math.BigDecimal;

/** 검진센터 설정 (테이블 center, ADR 0016 결정 4·10). */
public record Center(String id, String name, String brandColor, String language, BigDecimal dailyBudgetUsd) {
}
