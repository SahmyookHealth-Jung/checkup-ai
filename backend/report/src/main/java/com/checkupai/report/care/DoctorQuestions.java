package com.checkupai.report.care;

import com.checkupai.report.extraction.ItemCode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 진료 연계 카드의 "의사에게 물어볼 질문" 고정 문구 저장소 (ADR 0016 결정 5).
 * LLM이 질문을 생성하면 진단 쪽으로 기울 수 있으므로 항목별 고정 문구를 코드가 조합하고 중복을 제거한다.
 */
@Component
public class DoctorQuestions {

    static final int MAX_QUESTIONS_PER_CARD = 5;
    private static final String RESOURCE_PATH = "care/doctor-questions.json";

    private final List<String> defaultQuestions;
    private final Map<ItemCode, List<String>> byItem;

    public DoctorQuestions() {
        JsonNode root = load(RESOURCE_PATH);
        this.defaultQuestions = readStrings(root.path("default"));
        Map<ItemCode, List<String>> map = new EnumMap<>(ItemCode.class);
        JsonNode items = root.path("items");
        for (ItemCode code : ItemCode.values()) {
            JsonNode list = items.get(code.name());
            if (list != null && list.isArray()) {
                map.put(code, readStrings(list));
            }
        }
        this.byItem = Collections.unmodifiableMap(map);
    }

    /** 여러 항목의 질문을 순서대로 합치고 중복을 제거해 카드 상한({@value #MAX_QUESTIONS_PER_CARD}개)까지 돌려준다. */
    public List<String> forItems(Collection<ItemCode> codes) {
        Set<String> unique = new LinkedHashSet<>();
        for (ItemCode code : codes) {
            List<String> questions = byItem.getOrDefault(code, defaultQuestions);
            for (String q : questions) {
                unique.add(q);
                if (unique.size() >= MAX_QUESTIONS_PER_CARD) {
                    return List.copyOf(unique);
                }
            }
        }
        return List.copyOf(unique);
    }

    /** 모든 고정 질문 문구(가드레일 금지 표현 단위 테스트용). */
    List<String> allQuestions() {
        Set<String> all = new LinkedHashSet<>(defaultQuestions);
        byItem.values().forEach(all::addAll);
        return List.copyOf(all);
    }

    private static List<String> readStrings(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> result = new java.util.ArrayList<>();
        for (JsonNode element : node) {
            if (element.isString() && !element.asString().isBlank()) {
                result.add(element.asString());
            }
        }
        return List.copyOf(result);
    }

    private static JsonNode load(String path) {
        try {
            String json = new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
            return JsonMapper.builder().build().readTree(json);
        } catch (IOException e) {
            throw new UncheckedIOException("진료 질문 파일 로드 실패: " + path, e);
        }
    }
}
