package com.checkupai.app;

import com.checkupai.core.center.CenterApiKey;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * 센터 API 키 발급 명령 (ADR 0016 결정 11).
 *
 * <p>Spring 컨텍스트를 띄우지 않고 JDBC로 DB에 직접 접속해 SHA-256 해시와 앞 10자만 저장하고,
 * 평문 키는 표준 출력에 한 번만 출력한다. 로그 프레임워크를 쓰지 않는다.
 *
 * <pre>./gradlew :app:issueCenterKey --args="demo-a"</pre>
 */
public final class CenterKeyIssuer {

    private CenterKeyIssuer() {
    }

    public static void main(String[] args) {
        if (args.length != 1 || args[0].isBlank()) {
            System.err.println("사용법: ./gradlew :app:issueCenterKey --args=\"<centerId>\"");
            System.exit(1);
        }
        String centerId = args[0].strip();
        String port = envOrDefault("POSTGRES_PORT", "5433");
        String db = envOrDefault("POSTGRES_DB", "checkup");
        String user = envOrDefault("POSTGRES_USER", "checkup");
        String password = System.getenv("POSTGRES_PASSWORD");
        if (password == null || password.isBlank()) {
            System.err.println("환경변수 POSTGRES_PASSWORD가 비어 있습니다 (.env를 확인하세요).");
            System.exit(1);
        }

        String url = "jdbc:postgresql://localhost:" + port + "/" + db;
        try (Connection connection = DriverManager.getConnection(url, user, password)) {
            String rawKey = issue(connection, centerId);
            System.out.println(rawKey);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.exit(1);
        } catch (SQLException e) {
            System.err.println("DB 오류: " + e.getMessage());
            System.exit(1);
        }
    }

    /** 센터가 존재하면 새 API 키를 발급해 해시만 DB에 저장하고 평문을 돌려준다. */
    public static String issue(Connection connection, String centerId) throws SQLException {
        try (PreparedStatement check = connection.prepareStatement("SELECT 1 FROM center WHERE id = ?")) {
            check.setString(1, centerId);
            try (ResultSet rs = check.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalArgumentException("센터를 찾을 수 없습니다: " + centerId);
                }
            }
        }

        String rawKey = CenterApiKey.generate();
        String keyHash = CenterApiKey.sha256Hex(rawKey);
        String keyPrefix = CenterApiKey.prefix(rawKey);

        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO center_api_key (center_id, key_hash, key_prefix) VALUES (?, ?, ?)")) {
            insert.setString(1, centerId);
            insert.setString(2, keyHash);
            insert.setString(3, keyPrefix);
            insert.executeUpdate();
        }
        return rawKey;
    }

    private static String envOrDefault(String name, String defaultValue) {
        String value = System.getenv(name);
        return (value == null || value.isBlank()) ? defaultValue : value;
    }
}
