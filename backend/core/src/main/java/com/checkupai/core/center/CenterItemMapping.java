package com.checkupai.core.center;

/** 승인된 센터 검사코드 매핑 행 (테이블 center_item_mapping). */
public record CenterItemMapping(String centerCode, String centerName, String itemCode, String unit) {
}
