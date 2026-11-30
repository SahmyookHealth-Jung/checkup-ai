package com.checkupai.core.center;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CenterApiKeyTest {

    @Test
    @DisplayName("발급한 키는 ck_ 접두어 뒤에 base64url 43자가 붙는다")
    void generatesKeyWithExpectedShape() {
        String key1 = CenterApiKey.generate();
        String key2 = CenterApiKey.generate();

        assertThat(key1)
                .startsWith("ck_")
                .hasSize(46)
                .matches("^ck_[A-Za-z0-9_-]{43}$");
        assertThat(key1).isNotEqualTo(key2);
        assertThat(CenterApiKey.prefix(key1)).hasSize(10).startsWith("ck_");
    }

    @Test
    @DisplayName("같은 키는 항상 같은 64자 SHA-256 해시를 낸다")
    void hashesConsistently() {
        String key = CenterApiKey.generate();
        String other = CenterApiKey.generate();

        String hash1 = CenterApiKey.sha256Hex(key);
        String hash2 = CenterApiKey.sha256Hex(key);
        String otherHash = CenterApiKey.sha256Hex(other);

        assertThat(hash1)
                .isEqualTo(hash2)
                .hasSize(64)
                .matches("^[0-9a-f]{64}$");
        assertThat(hash1).isNotEqualTo(otherHash);
    }

    @Test
    @DisplayName("CurrentCenter는 현재 스레드의 센터를 저장하고 clear로 비운다")
    void currentCenterSetGetAndClear() {
        Center center = new Center("demo-a", "새온길 검진센터 (가상)", "#2F6F62", "ko", new BigDecimal("0.50"));
        try {
            CurrentCenter.clear();
            assertThat(CurrentCenter.get()).isEmpty();

            CurrentCenter.set(center);
            assertThat(CurrentCenter.get()).contains(center);

            CurrentCenter.clear();
            assertThat(CurrentCenter.get()).isEmpty();
        } finally {
            CurrentCenter.clear();
        }
    }
}
