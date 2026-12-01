package com.checkupai.core.center;

/**
 * 센터 이름 웹 데모용 합성 샘플 수검자 요청 ({@code center_demo_sample}, ADR 0016 결정 28).
 * 실제 수검자 데이터가 아니라 센터 시연용 합성 데이터다.
 */
public record CenterDemoSample(
        String sampleKey,
        String label,
        String requestJson,
        int displayOrder) {
}
