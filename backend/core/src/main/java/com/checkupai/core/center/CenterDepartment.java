package com.checkupai.core.center;

/** 센터 설정의 진료과 정보 (테이블 center_department, ADR 0016 결정 4·18). */
public record CenterDepartment(
        String code,
        String name,
        String phone,
        String bookingUrl,
        String description,
        int displayOrder) {
}
