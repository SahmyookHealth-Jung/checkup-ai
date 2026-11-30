package com.checkupai.prep.schedule;

import com.checkupai.prep.schedule.PrepRule.Category;
import com.checkupai.prep.schedule.PrepRule.MergeStrategy;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** {@code center_prep_rule} 조회. 항상 {@code center_id}로 격리한다. */
@Repository
public class PrepRuleRepository {

    private final JdbcTemplate jdbc;

    public PrepRuleRepository(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
    }

    public List<PrepRule> findByCenter(String centerId) {
        return jdbc.query("""
                        SELECT exam_code, exam_name, rule_group, offset_hours, title, instruction,
                               category, merge_strategy, source_citation
                        FROM center_prep_rule
                        WHERE center_id = ?
                        ORDER BY id
                        """,
                (rs, rowNum) -> new PrepRule(
                        rs.getString("exam_code"),
                        rs.getString("exam_name"),
                        rs.getString("rule_group"),
                        rs.getInt("offset_hours"),
                        rs.getString("title"),
                        rs.getString("instruction"),
                        Category.valueOf(rs.getString("category")),
                        MergeStrategy.valueOf(rs.getString("merge_strategy")),
                        rs.getString("source_citation")),
                centerId);
    }
}
