package com.checkupai.report.result;

import com.checkupai.report.extraction.ItemCode;
import java.time.LocalDate;
import java.util.List;

/**
 * {@code POST /api/v1/results/check} 응답.
 * 받은 결과를 센터 설정 매핑표와 가능 범위로 어떻게 이해했는지 그대로 돌려준다.
 */
public record ResultCheckResponse(String centerId, String examineeRef, List<Exam> exams) {

    public record Exam(LocalDate date, boolean current, List<Item> items) {
    }

    public record Item(
            String code,
            String name,
            ItemCode itemCode,
            String value,
            String unit,
            CenterJudgment judgment,
            ItemStatus status) {
    }

    public enum ItemStatus {
        /** 승인된 매핑으로 표준 항목에 연결됐다 */
        MAPPED,
        /** 승인된 매핑이 OTHER다 (값만 보여 주고 판정·해설하지 않는다) */
        OTHER,
        /** 승인된 매핑이 없거나 DB의 item_code가 표준 항목에 없다 */
        UNMAPPED,
        /** 표준 항목에 매핑됐지만 값이 생리적 가능 범위 밖이다 */
        OUT_OF_RANGE
    }
}
