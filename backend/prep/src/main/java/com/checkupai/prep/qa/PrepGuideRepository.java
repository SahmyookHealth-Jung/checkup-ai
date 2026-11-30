package com.checkupai.prep.qa;

import java.util.Arrays;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** {@code center_prep_guide} 조회. 항상 {@code center_id}로 격리한다. */
@Repository
public class PrepGuideRepository {

    private final JdbcTemplate jdbc;

    public PrepGuideRepository(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
    }

    public List<PrepGuide> findByCenter(String centerId) {
        return jdbc.query("""
                        SELECT guide_key, title, exam_codes, content, source_citation
                        FROM center_prep_guide
                        WHERE center_id = ?
                        ORDER BY id
                        """,
                (rs, rowNum) -> new PrepGuide(
                        rs.getString("guide_key"),
                        rs.getString("title"),
                        parseExamCodes(rs.getString("exam_codes")),
                        rs.getString("content"),
                        rs.getString("source_citation")),
                centerId);
    }

    private static List<String> parseExamCodes(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::strip)
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
