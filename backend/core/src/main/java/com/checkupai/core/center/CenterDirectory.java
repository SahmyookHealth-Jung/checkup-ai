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
                        SELECT c.id, c.name, c.brand_color, c.language, c.daily_budget_usd, c.nurse_phone
                        FROM center_api_key k
                        JOIN center c ON c.id = k.center_id
                        WHERE k.key_hash = ? AND k.revoked_at IS NULL
                        """,
                CenterDirectory::mapCenter,
                hash);
        return found.stream().findFirst();
    }

    /** 등록된 모든 센터를 {@code id} 순으로 돌려준다. */
    public List<Center> findAll() {
        return jdbc.query("""
                        SELECT id, name, brand_color, language, daily_budget_usd, nurse_phone
                        FROM center
                        ORDER BY id
                        """,
                CenterDirectory::mapCenter);
    }

    /** 센터 ID로 센터를 찾는다. */
    public Optional<Center> findById(String centerId) {
        if (centerId == null || centerId.isBlank()) {
            return Optional.empty();
        }
        List<Center> found = jdbc.query("""
                        SELECT id, name, brand_color, language, daily_budget_usd, nurse_phone
                        FROM center
                        WHERE id = ?
                        """,
                CenterDirectory::mapCenter,
                centerId);
        return found.stream().findFirst();
    }

    /** 센터의 데모 합성 샘플 목록을 {@code display_order} 순으로 돌려준다. */
    public List<CenterDemoSample> demoSamples(String centerId) {
        return jdbc.query("""
                        SELECT sample_key, label, request::text AS request_json, display_order
                        FROM center_demo_sample
                        WHERE center_id = ?
                        ORDER BY display_order, sample_key
                        """,
                (rs, rowNum) -> new CenterDemoSample(
                        rs.getString("sample_key"),
                        rs.getString("label"),
                        rs.getString("request_json"),
                        rs.getInt("display_order")),
                centerId);
    }

    /** 센터의 데모 합성 샘플 한 건을 찾는다. */
    public Optional<CenterDemoSample> findDemoSample(String centerId, String sampleKey) {
        if (centerId == null || centerId.isBlank() || sampleKey == null || sampleKey.isBlank()) {
            return Optional.empty();
        }
        List<CenterDemoSample> found = jdbc.query("""
                        SELECT sample_key, label, request::text AS request_json, display_order
                        FROM center_demo_sample
                        WHERE center_id = ? AND sample_key = ?
                        """,
                (rs, rowNum) -> new CenterDemoSample(
                        rs.getString("sample_key"),
                        rs.getString("label"),
                        rs.getString("request_json"),
                        rs.getInt("display_order")),
                centerId,
                sampleKey);
        return found.stream().findFirst();
    }

    private static Center mapCenter(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new Center(
                rs.getString("id"),
                rs.getString("name"),
                rs.getString("brand_color"),
                rs.getString("language"),
                rs.getBigDecimal("daily_budget_usd"),
                rs.getString("nurse_phone"));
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

    /** 센터의 항목별 진료과 매핑표({@code item_code} 또는 {@code DEFAULT} → 진료과)를 돌려준다. */
    public Map<String, CenterDepartment> departmentMappings(String centerId) {
        Map<String, CenterDepartment> mappings = new LinkedHashMap<>();
        jdbc.query("""
                        SELECT m.item_code, d.code, d.name, d.phone, d.booking_url, d.description, d.display_order
                        FROM center_item_department m
                        JOIN center_department d ON d.center_id = m.center_id AND d.code = m.department_code
                        WHERE m.center_id = ?
                        ORDER BY d.display_order, d.code, m.item_code
                        """,
                rs -> {
                    CenterDepartment dept = new CenterDepartment(
                            rs.getString("code"),
                            rs.getString("name"),
                            rs.getString("phone"),
                            rs.getString("booking_url"),
                            rs.getString("description"),
                            rs.getInt("display_order"));
                    mappings.put(rs.getString("item_code"), dept);
                },
                centerId);
        return Collections.unmodifiableMap(mappings);
    }
}
