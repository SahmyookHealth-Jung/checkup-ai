package com.checkupai.prep.qa;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 센터 안내문({@link PrepGuide}) 검색기.
 * 한국어 어미 변화를 흡수하는 문자 2-gram BM25로 해당 센터의 안내문만 검색한다 (테넌트 격리).
 */
@Component
public class PrepGuideSearch {

    private static final double K1 = 1.2;
    private static final double B = 0.75;
    private static final double EXAM_CODE_BOOST = 1.15;
    private static final double MIN_SCORE = 0.5;

    public List<PrepGuide> search(List<PrepGuide> guides, String question, List<String> examCodes, int topK) {
        if (guides == null || guides.isEmpty() || question == null || question.isBlank()) {
            return List.of();
        }
        List<String> queryTerms = bigrams(question);
        if (queryTerms.isEmpty()) {
            return List.of();
        }
        Set<String> examSet = examCodes == null ? Set.of() : new HashSet<>(examCodes);

        List<Map<String, Integer>> docTermFreqs = new ArrayList<>(guides.size());
        List<Integer> docLengths = new ArrayList<>(guides.size());
        Map<String, Integer> docFreq = new HashMap<>();
        int totalLength = 0;

        for (PrepGuide guide : guides) {
            // 제목에 가중치를 두기 위해 제목을 2번 포함
            List<String> terms = bigrams(guide.title() + " " + guide.title() + " " + guide.content());
            Map<String, Integer> tf = new HashMap<>();
            for (String term : terms) {
                tf.merge(term, 1, Integer::sum);
            }
            docTermFreqs.add(tf);
            docLengths.add(terms.size());
            totalLength += terms.size();
            for (String uniqueTerm : tf.keySet()) {
                docFreq.merge(uniqueTerm, 1, Integer::sum);
            }
        }

        double avgLen = totalLength / (double) Math.max(1, guides.size());
        int n = guides.size();
        Set<String> uniqueQuery = new HashSet<>(queryTerms);

        record Scored(PrepGuide guide, double score) {
        }

        List<Scored> scored = new ArrayList<>();
        for (int i = 0; i < guides.size(); i++) {
            Map<String, Integer> tf = docTermFreqs.get(i);
            int dl = docLengths.get(i);
            double score = 0.0;
            for (String term : uniqueQuery) {
                int freq = tf.getOrDefault(term, 0);
                if (freq == 0) {
                    continue;
                }
                int df = docFreq.getOrDefault(term, 0);
                double idf = Math.log(1.0 + (n - df + 0.5) / (df + 0.5));
                double norm = freq * (K1 + 1.0) / (freq + K1 * (1.0 - B + B * (dl / avgLen)));
                score += idf * norm;
            }
            if (score >= MIN_SCORE) {
                PrepGuide guide = guides.get(i);
                boolean examMatch = !examSet.isEmpty()
                        && guide.examCodes().stream().anyMatch(examSet::contains);
                scored.add(new Scored(guide, examMatch ? score * EXAM_CODE_BOOST : score));
            }
        }

        return scored.stream()
                .sorted(Comparator.comparingDouble(Scored::score).reversed())
                .limit(topK)
                .map(Scored::guide)
                .toList();
    }

    static List<String> bigrams(String text) {
        String normalized = text.toLowerCase(Locale.ROOT).replaceAll("[^가-힣a-z0-9\\s]", " ");
        List<String> terms = new ArrayList<>();
        for (String token : normalized.split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            if (token.length() <= 2) {
                terms.add(token);
            } else {
                for (int i = 0; i < token.length() - 1; i++) {
                    terms.add(token.substring(i, i + 2));
                }
            }
        }
        return terms;
    }
}
