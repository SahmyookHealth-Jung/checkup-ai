package com.checkupai.core.center;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 센터 키 조회와 승인된 검사코드 매핑 조회 (ADR 0016 결정 4·10·11).
 * 평문 키는 비교하지 않고 SHA-256 해시로만 조회한다.
 */
public class CenterDirectory {

    private final JdbcTemplate jdbc;

    public CenterDirectory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 키의 SHA-256 해시로 폐기되지 않은 센터를 찾는다. */
    public Optional<Center> findByKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            return Optional.empty();
        }
        String hash = CenterApiKey.sha256Hex(rawKey);
        List<Center> found = jdbc.query("""
                        SELECT c.id, c.name, c.brand_color, c.language, c.daily_budget_usd
                        FROM center_api_key k
                        JOIN center c ON c.id = k.center_id
                        WHERE k.key_hash = ? AND k.revoked_at IS NULL
                        """,
                (rs, rowNum) -> new Center(
                        rs.getString("id"),
                        rs.getString("name"),
                        rs.getString("brand_color"),
                        rs.getString("language"),
                        rs.getBigDecimal("daily_budget_usd")),
                hash);
        return found.stream().findFirst();
    }

    /** 승인(APPROVED)된 매핑만 센터 코드별로 돌려준다. */
    public Map<String, CenterItemMapping> approvedMappings(String centerId) {
        Map<String, CenterItemMapping> mappings = new LinkedHashMap<>();
        jdbc.query("""
                        SELECT center_code, center_name, item_code, unit
                        FROM center_item_mapping
                        WHERE center_id = ? AND status = 'APPROVED'
                        ORDER BY center_code
                        """,
                rs -> {
                    CenterItemMapping mapping = new CenterItemMapping(
                            rs.getString("center_code"),
                            rs.getString("center_name"),
                            rs.getString("item_code"),
                            rs.getString("unit"));
                    mappings.put(mapping.centerCode(), mapping);
                },
                centerId);
        return Collections.unmodifiableMap(mappings);
    }
}
