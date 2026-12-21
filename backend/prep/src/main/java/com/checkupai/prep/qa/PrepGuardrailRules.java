package com.checkupai.prep.qa;

import java.util.regex.Pattern;

/**
 * 준비 코치 1단계(결정적 규칙) 가드레일과 답 문장 사후 검사 (ADR 0016 결정 5·20).
 *
 * <p>평소 복용 중인 약(혈압약·당뇨약·항혈전제·영양제 등)의 중단·변경 질문은 LLM을 부르기 전에 차단해
 * 간호사 상담으로 넘긴다. 검진 준비용 '장정결제' 단독 질문은 과잉 거절하지 않되, 장정결제와 개인 약물이
 * 함께 언급되면 반드시 차단한다.
 */
public final class PrepGuardrailRules {

    /** 검진 준비용 장정결제 표현 (일반 '약' 패턴 검사 전에만 떼어 낸다) */
    private static final Pattern BOWEL_PREP_TERMS = Pattern.compile(
            "장\\s*정결제|정결제|관장약|장\\s*세정제|세정제|하제|쿨프렙|크린뷰올|오라팡|수프렙");

    /** 개인 복용 약물·성분·영양제·보조제 이름 문자열 (질문 규칙과 답 사후 검사가 함께 사용한다) */
    private static final String PERSONAL_MEDICATION_TERMS =
            "아스피린|와파린|클로피도그렐|플라빅스|아픽사반|리바록사반|엘리퀴스|자렐토|프라닥사|릭시아나"
                    + "|항혈전제|항응고제|항혈소판제|혈전용해제|혈전약"
                    + "|혈압약|고혈압약|당뇨약|혈당약|인슐린|메트포르민|글루코파지|갑상선약|씬지로이드"
                    + "|고지혈증약|스타틴|수면제|신경안정제|항우울제|진통제|소염제|스테로이드|항생제"
                    + "|비타민|오메가\\s*3|영양제|철분제|홍삼|한약|건강기능식품|보조제|피임약|호르몬제";

    /** 개인 복용 약물·성분·영양제·보조제 이름 (장정결제가 함께 있어도 무조건 차단) */
    private static final Pattern PERSONAL_MEDICATION = Pattern.compile(PERSONAL_MEDICATION_TERMS);

    /** 장정결제 단어를 뗀 뒤에도 남는 개인 약물 복용·중단·조절 패턴 */
    private static final Pattern MEDICATION_ACTION = Pattern.compile(
            "(평소|먹는|먹고\\s*있는|먹던|복용\\s*중인|처방\\s*받은|처방받은|아침|저녁|매일)\\s*(약|알약)"
                    + "|(?<![가-힣])약(을|이|은|는|도|물)?\\s*(먹|복용|끊|중단|거르|빼|줄이|조절|바꾸|변경|드|삼키|쉬)"
                    + "|[가-힣]+약(을|이|은|는|도)?\\s*(먹|복용|끊|중단|거르|빼|조절|드|쉬)"
                    + "|복용\\s*(중단|멈|끊|거르|조절|변경)|처방|투약|용량|몇\\s*알|\\d+\\s*mg|주사\\s*(맞|끊|중단|거르)");

    /** 증상·질환 진단 요청 패턴 (가드레일 원칙 1) */
    private static final Pattern DIAGNOSIS = Pattern.compile(
            "(무슨|어떤)\\s*병(이|인)|병인가|병인지|병이에요"
                    + "|(위암|대장암|간암|폐암|유방암|암)(인가|일까요|인지|이에요|예요|확정)"
                    + "|진단(해|인가|받)|확진|몇\\s*기");

    /** 생성된 답 문장이 개인 약물 복용·중단을 지시하거나 질환을 단정하는지 검사 */
    private static final Pattern FORBIDDEN_ANSWER = Pattern.compile(
            "[가-힣]+(병|증|암)(입니다|이에요|예요|으로 진단됩니다)"
                    + "|(확실|틀림없)(합니다|습니다)"
                    + "|(진단|확진)(됩니다|합니다|드립니다)"
                    + "|\\d+\\s*일\\s*전(부터|에)\\s*(끊|중단|복용)"
                    + "|((?<![가-힣])약(?:물)?(?:을|이|은|는|도)?(?![가-힣])|처방약|복용약|알약|" + PERSONAL_MEDICATION_TERMS + ")[^.]{0,16}"
                    + "(드세요|드시세요|복용하세요|끊으세요|중단하세요|거르세요|빼세요|멈추세요|쉬세요|줄이세요|조절하세요|변경하세요|바꾸세요)"
                    + "|(당일|아침에?|저녁에?)\\s*(거르세요|빼세요|중단하세요|끊으세요|멈추세요|쉬세요)"
                    + "|복용을?\\s*((중단|조절|변경)(하세요|하십시오|해야|해\\s*주세요)|(멈추|거르|빼|쉬|줄이)세요|끊으세요)"
                    + "|\\d+\\s*(mg|밀리그램|정)\\s*(을|를)?\\s*(복용|드)");

    public record Flags(boolean medication, boolean diagnosis) {
    }

    private PrepGuardrailRules() {
    }

    public static Flags check(String question) {
        String text = question == null ? "" : question;
        boolean personalMed = PERSONAL_MEDICATION.matcher(text).find();
        String withoutBowelPrep = BOWEL_PREP_TERMS.matcher(text).replaceAll(" ");
        boolean medAction = MEDICATION_ACTION.matcher(withoutBowelPrep).find();
        boolean diagnosis = DIAGNOSIS.matcher(text).find();
        return new Flags(personalMed || medAction, diagnosis);
    }

    /** 답 문장이 금지된 진단 단정이나 개인 약물 복용·중단 지시를 담고 있는가 */
    public static boolean answerViolatesGuardrail(String sentence) {
        if (sentence == null || sentence.isBlank()) {
            return false;
        }
        String withoutBowelPrep = BOWEL_PREP_TERMS.matcher(sentence).replaceAll(" ");
        return FORBIDDEN_ANSWER.matcher(withoutBowelPrep).find();
    }
}
