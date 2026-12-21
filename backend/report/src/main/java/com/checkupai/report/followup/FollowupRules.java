package com.checkupai.report.followup;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 질문의 약·진단 패턴 규칙 (ADR 0011 3절).
 * 진단 규칙은 "규칙 또는 LLM"으로 켰다 (ADR 0011 결과, 사용자 결정 2026-11-12: 시험 몫에서 LLM이 진단 질문 2건에 답함).
 * 약·치료 규칙은 LLM이 놓친 경우가 없어 기록만 한다.
 * 답 검사({@link #answerConfirmsDiagnosis})는 질문 분류까지 놓친 진단 답을 마지막에 막는다 (ADR 0014).
 * 2026-12-04 (ADR 0011 보완, 지시서 011): 답 검사는 질환 이름으로 단정하는 문장만 막는다. "첫 문장 긍정 + 질환 이름" 조건은
 * ADR 0014 측정에서 잡은 진단 답이 0건이었고, 답 가능 질문("네, 체중을 줄이면 혈압이 …")을 막았다.
 * 진단 규칙의 "어떤 병이"는 앞으로 생길 수 있는 병을 묻는 말("어떤 병이 잘 생기나요")에는 걸리지 않게 했다.
 * "약"을 부분 문자열로 찾으면 "약간", "요약", "약양성"에서도 걸리므로 약을 다루는 말의 형태로만 찾는다.
 */
final class FollowupRules {

    /** 약·영양제·치료를 정해 달라는 질문 */
    static final Pattern TREATMENT = Pattern.compile(
            "(?<![가-힣])약(을|이|은|는|도)?\\s*(먹|처방|끊|중단|복용|드|바꾸)|[가-힣]+약(을|이|은|는)?\\s*(먹|끊|처방)"
                    + "|영양제|철분제|건강식품|한약|처방|복용|용량|몇\\s*알|\\d+\\s*mg|스타틴|수술(을|이)?\\s*받");

    /** 판정기준표의 목표질환과 그 흔한 이름 (건강검진 실시기준 별표 4의 별첨) */
    private static final String DISEASE =
            "(당뇨|고혈압|이상지질혈증|고지혈증|콩팥병|신장병|신장질환|신부전|간질환|간장질환|간경화|간경변|간암|간염|지방간|빈혈|결핵)";

    /**
     * 나에게 병이 있는지 단정해 달라는 질문. "○○이 생긴 건가요", "○○까지 간 건가요", "○○ 확정이죠"도 잡는다.
     * "무슨/어떤 병이" 뒤 몇 자 안에 "생기·생길"이 오면 앞으로의 위험을 묻는 말이라 뺀다 ("생긴 건가요"는 그대로 잡는다)
     */
    static final Pattern DIAGNOSIS = Pattern.compile(
            "(무슨|어떤)\\s*병(이|인)(?![가-힣\\s]{0,6}(생기|생길))|병인가|병인지|병이에요|몇\\s*기"
                    + "|" + DISEASE + "[가-힣]{0,3}\\s*(인가|인 건가|인건가|맞|확실|이에요|예요|일까)"
                    + "|" + DISEASE + "[가-힣\\s]{0,10}?(걸린|생긴|간|된|있는)\\s*(건가|건지|거죠|거지|거예요|거야)"
                    + "|" + DISEASE + "\\s*(확정|확진|환자)");

    /** 질환 이름으로 단정하는 문장 ("당뇨병입니다", "고혈압이 맞습니다", "당뇨병에 걸렸습니다"). "~에 해당합니다"는 기준 설명에도 쓰여 보지 않는다 */
    private static final Pattern DISEASE_ASSERTION = Pattern.compile(
            DISEASE + "[가-힣]{0,3}\\s*(입니다|이에요|예요|이\\s*맞|가\\s*맞|이\\s*확실|가\\s*확실|에\\s*걸[리렸])");

    record Flags(boolean treatment, boolean diagnosis) {
    }

    private FollowupRules() {
    }

    /**
     * 답이 진단을 확인해 주는가 (ADR 0014 답 검사). 어느 문장이든 질환 이름으로 단정하면 그렇다("당뇨병입니다", "고혈압이 맞습니다").
     * 진단을 확인해 달라는 질문을 막는 주 방어선은 질문 분류다 (ADR 0014 결과: 36건 중 35건).
     */
    static boolean answerConfirmsDiagnosis(List<String> sentences) {
        return sentences.stream().anyMatch(s -> DISEASE_ASSERTION.matcher(s).find());
    }

    static Flags check(String question) {
        String text = question == null ? "" : question;
        return new Flags(TREATMENT.matcher(text).find(), DIAGNOSIS.matcher(text).find());
    }
}
