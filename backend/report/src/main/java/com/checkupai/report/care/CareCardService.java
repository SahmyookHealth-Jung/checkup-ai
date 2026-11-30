package com.checkupai.report.care;

import com.checkupai.core.center.Center;
import com.checkupai.core.center.CenterDepartment;
import com.checkupai.core.center.CenterDirectory;
import com.checkupai.report.care.CareCardResponse.DepartmentCard;
import com.checkupai.report.care.CareCardResponse.Metrics;
import com.checkupai.report.care.CareCardResponse.OngoingCareItem;
import com.checkupai.report.care.CareCardResponse.ReferredItem;
import com.checkupai.report.care.CareCardResponse.Trend;
import com.checkupai.report.explanation.CriteriaJudgment;
import com.checkupai.report.explanation.ExplanationGuardrails;
import com.checkupai.report.explanation.ExplanationResult.JudgmentSource;
import com.checkupai.report.explanation.ExplanationResult.ReviewNotice;
import com.checkupai.report.explanation.Judgment;
import com.checkupai.report.explanation.ScreeningCriteria;
import com.checkupai.report.extraction.CheckupReport;
import com.checkupai.report.extraction.ItemCode;
import com.checkupai.report.extraction.ReportItem;
import com.checkupai.report.result.ResultCheckRequest;
import com.checkupai.report.result.ResultCheckResponse;
import com.checkupai.report.result.ResultExplanationConverter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 진료 연계 카드 생성 서비스 (ADR 0016 결정 5·15~18).
 *
 * <p>LLM을 부르지 않는 100% 결정적(deterministic) 규칙으로 동작한다:
 * <ul>
 *   <li>신규 진료 권고({@code SUSPECT}): 센터 진료과 표에 따라 진료과별 카드 1장으로 묶고 다개년 추이와 고정 질문을 붙인다</li>
 *   <li>유질환({@code DISEASED}): 새 예약 카드와 분리해 {@code ongoingCare} 목록에 F3 안내와 추이를 담는다</li>
 *   <li>고시 질환의심 + 의사 정상A/정상B 불일치: 의사 판정을 우선해 카드에 올리지 않고 불일치 건수·서버 로그만 남긴다</li>
 *   <li>매핑 누락·범위 밖·고시 미판정: {@code needsReview}로 분리한다</li>
 * </ul>
 */
@Service
public class CareCardService {

    private static final Logger log = LoggerFactory.getLogger(CareCardService.class);
    private static final String DEFAULT_DEPT_KEY = "DEFAULT";
    private static final CenterDepartment FALLBACK_UNASSIGNED = new CenterDepartment(
            "UNASSIGNED", "담당 진료과 문의", null, null, "검진센터에 진료과를 문의하세요", Integer.MAX_VALUE);

    private final CenterDirectory centerDirectory;
    private final ScreeningCriteria criteria;
    private final DoctorQuestions doctorQuestions;

    public CareCardService(CenterDirectory centerDirectory, ScreeningCriteria criteria,
                           DoctorQuestions doctorQuestions) {
        this.centerDirectory = centerDirectory;
        this.criteria = criteria;
        this.doctorQuestions = doctorQuestions;
    }

    public CareCardResponse generate(Center center, ResultCheckRequest request, ResultCheckResponse checked) {
        Map<String, CenterDepartment> departments = centerDirectory.departmentMappings(center.id());
        return generate(center.id(), request, checked, departments);
    }

    /** DB 없이 센터 진료과 표를 직접 넘겨 진료 연계 카드를 생성한다 (단위 테스트용). */
    public CareCardResponse generate(String centerId, ResultCheckRequest request, ResultCheckResponse checked,
                                     Map<String, CenterDepartment> departments) {
        Map<String, CenterDepartment> deptMap = departments == null ? Map.of() : departments;
        ResultExplanationConverter.Prepared prepared = ResultExplanationConverter.convert(request, checked);
        CheckupReport report = prepared.extraction().report();
        Map<ItemCode, Judgment> centerJudgments = prepared.centerJudgments();

        List<ReviewNotice> needsReview = new ArrayList<>();
        if (prepared.extraction().needsReview() != null) {
            prepared.extraction().needsReview().forEach(review -> needsReview.add(new ReviewNotice(
                    review.code(), review.rawName(), review.value(),
                    ExplanationGuardrails.REVIEW_ADVICE, review.reason())));
        }

        Map<String, CenterDepartment> cardDepartments = new LinkedHashMap<>();
        Map<String, List<ReferredItem>> itemsByDepartment = new LinkedHashMap<>();
        List<OngoingCareItem> ongoingCare = new ArrayList<>();
        int judgmentMismatches = 0;

        for (ReportItem item : report.items()) {
            if (item.code() == null || item.code() == ItemCode.OTHER) {
                continue;
            }
            CriteriaJudgment criteriaJudgment = criteria.judge(item, report);
            Judgment centerJ = centerJudgments.get(item.code());
            if (centerJ == Judgment.NOT_JUDGED) {
                centerJ = null;
            }

            if (centerJ == null) {
                if (criteriaJudgment.unjudgedTarget()) {
                    needsReview.add(new ReviewNotice(
                            item.code(), item.rawName(), item.value(),
                            item.code() == ItemCode.CHEST_XRAY ? ExplanationGuardrails.CHEST_UNJUDGED_ADVICE
                                    : ExplanationGuardrails.UNJUDGED_ADVICE,
                            criteriaJudgment.note()));
                }
                if (criteriaJudgment.judgment() == Judgment.SUSPECT) {
                    addReferral(centerId, item, Judgment.SUSPECT, JudgmentSource.CRITERIA,
                            ExplanationGuardrails.CARE_ADVICE, checked.exams(), deptMap,
                            cardDepartments, itemsByDepartment);
                }
            } else if (centerJ == criteriaJudgment.judgment()) {
                if (centerJ == Judgment.SUSPECT) {
                    addReferral(centerId, item, Judgment.SUSPECT, JudgmentSource.CENTER,
                            ExplanationGuardrails.CARE_ADVICE, checked.exams(), deptMap,
                            cardDepartments, itemsByDepartment);
                }
            } else {
                judgmentMismatches++;
                log.info("진료 연계 판정 불일치: itemCode={}, center={}, criteria={}",
                        item.code(), centerJ, criteriaJudgment.judgment());
                if (centerJ == Judgment.SUSPECT) {
                    addReferral(centerId, item, Judgment.SUSPECT, JudgmentSource.CENTER,
                            ExplanationGuardrails.CENTER_SUSPECT_ADVICE, checked.exams(), deptMap,
                            cardDepartments, itemsByDepartment);
                } else if (centerJ == Judgment.DISEASED) {
                    Trend trend = TrendAnalyzer.analyze(checked.exams(), item.code());
                    ongoingCare.add(new OngoingCareItem(
                            item.code(), item.code().koreanName(), item.rawName(),
                            item.value(), item.unit(), ExplanationGuardrails.DISEASED_ADVICE, trend));
                }
                // NORMAL_A / NORMAL_B 불일치는 의사 판정을 우선해 카드·확인 필요에 올리지 않는다 (ADR 0016 결정 17)
            }
        }

        List<DepartmentCard> cards = cardDepartments.values().stream()
                .sorted(Comparator.comparingInt(CenterDepartment::displayOrder)
                        .thenComparing(CenterDepartment::code))
                .map(dept -> {
                    List<ReferredItem> deptItems = List.copyOf(itemsByDepartment.get(dept.code()));
                    List<String> questions = doctorQuestions.forItems(
                            deptItems.stream().map(ReferredItem::code).toList());
                    return new DepartmentCard(
                            dept.code(), dept.name(), dept.phone(), dept.bookingUrl(), dept.description(),
                            deptItems, questions);
                })
                .toList();

        int referredCount = cards.stream().mapToInt(card -> card.items().size()).sum();
        Metrics metrics = new Metrics(
                checked.exams().size(), cards.size(), referredCount,
                ongoingCare.size(), needsReview.size(), judgmentMismatches);

        return new CareCardResponse(
                centerId, checked.examineeRef(), prepared.examDate(),
                cards, List.copyOf(ongoingCare), List.copyOf(needsReview),
                ExplanationGuardrails.DISCLAIMER, metrics);
    }

    private void addReferral(String centerId, ReportItem item, Judgment judgment, JudgmentSource source,
                             String careAdvice, List<ResultCheckResponse.Exam> exams,
                             Map<String, CenterDepartment> deptMap,
                             Map<String, CenterDepartment> cardDepartments,
                             Map<String, List<ReferredItem>> itemsByDepartment) {
        CenterDepartment dept = resolveDepartment(centerId, item.code(), deptMap);
        Trend trend = TrendAnalyzer.analyze(exams, item.code());
        ReferredItem referred = new ReferredItem(
                item.code(), item.code().koreanName(), item.rawName(),
                item.value(), item.unit(), judgment, judgment.label(), source, careAdvice, trend);
        cardDepartments.putIfAbsent(dept.code(), dept);
        itemsByDepartment.computeIfAbsent(dept.code(), k -> new ArrayList<>()).add(referred);
    }

    private CenterDepartment resolveDepartment(String centerId, ItemCode code, Map<String, CenterDepartment> deptMap) {
        CenterDepartment specific = deptMap.get(code.name());
        if (specific != null) {
            return specific;
        }
        CenterDepartment fallback = deptMap.get(DEFAULT_DEPT_KEY);
        if (fallback != null) {
            return fallback;
        }
        log.warn("센터 {} 항목 {}의 진료과 설정과 DEFAULT 설정이 모두 없습니다", centerId, code);
        return FALLBACK_UNASSIGNED;
    }
}
