package com.checkupai.prep.schedule;

import com.checkupai.core.center.Center;
import com.checkupai.prep.schedule.PrepRule.MergeStrategy;
import com.checkupai.prep.schedule.PrepScheduleResponse.ResolvedExam;
import com.checkupai.prep.schedule.PrepScheduleResponse.TimelineStep;
import com.checkupai.prep.schedule.PrepValidationException.FieldError;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * 예약 검사 목록과 센터 준비 규칙으로 수검자 맞춤 준비 타임라인을 생성한다 (ADR 0016 결정 19).
 *
 * <p>LLM을 부르지 않고 결과를 저장하지 않는다. 같은 성격의 규칙({@link MergeStrategy#EARLIEST})이 여러 검사에
 * 겹치면 더 이른(엄격한) 시작 시각 하나로 병합하고 적용 검사 목록을 합친다.
 */
@Service
public class PrepScheduleService {

    public static final String PREP_DISCLAIMER =
            "이 내용은 의료 진단이 아니며, 개인 병력이나 복용 중인 약물에 따른 준비 조정은 반드시 의료진 및 검진센터 간호사와 상담하세요.";

    private static final Pattern EXAMINEE_REF = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final int MAX_EXAM_CODES = 20;

    private final PrepRuleRepository ruleRepository;

    public PrepScheduleService(PrepRuleRepository ruleRepository) {
        this.ruleRepository = ruleRepository;
    }

    public PrepScheduleResponse build(Center center, PrepScheduleRequest request) {
        LocalDateTime examDateTime = validate(request);
        List<PrepRule> centerRules = ruleRepository.findByCenter(center.id());
        return build(center, request, examDateTime, centerRules);
    }

    /** DB 없이 규칙 목록을 직접 넘겨 준비 일정을 계산한다 (단위 테스트용). */
    public PrepScheduleResponse build(Center center, PrepScheduleRequest request, List<PrepRule> centerRules) {
        LocalDateTime examDateTime = validate(request);
        return build(center, request, examDateTime, centerRules == null ? List.of() : centerRules);
    }

    private PrepScheduleResponse build(Center center, PrepScheduleRequest request, LocalDateTime examDateTime,
                                       List<PrepRule> centerRules) {
        Map<String, List<PrepRule>> rulesByExam = new LinkedHashMap<>();
        for (PrepRule rule : centerRules) {
            rulesByExam.computeIfAbsent(rule.examCode(), k -> new ArrayList<>()).add(rule);
        }

        List<ResolvedExam> resolvedExams = new ArrayList<>();
        List<String> unknownCodes = new ArrayList<>();
        List<PrepRule> matchedRules = new ArrayList<>();

        for (String code : request.examCodes()) {
            List<PrepRule> rules = rulesByExam.get(code);
            if (rules == null || rules.isEmpty()) {
                unknownCodes.add(code);
                continue;
            }
            resolvedExams.add(new ResolvedExam(code, rules.getFirst().examName()));
            matchedRules.addAll(rules);
        }

        List<TimelineStep> timeline = mergeAndSort(matchedRules, examDateTime);
        return new PrepScheduleResponse(
                center.id(),
                request.examineeRef(),
                examDateTime,
                List.copyOf(resolvedExams),
                List.copyOf(unknownCodes),
                timeline,
                center.nursePhone(),
                PREP_DISCLAIMER);
    }

    private LocalDateTime validate(PrepScheduleRequest request) {
        List<FieldError> errors = new ArrayList<>();
        if (request == null) {
            errors.add(new FieldError("request", "요청 본문이 없습니다"));
            throw new PrepValidationException(errors);
        }

        if (request.examineeRef() == null || request.examineeRef().isBlank()) {
            errors.add(new FieldError("examineeRef", "필수 항목입니다"));
        } else if (!EXAMINEE_REF.matcher(request.examineeRef()).matches()) {
            errors.add(new FieldError("examineeRef", "1~64자의 영문, 숫자, '-', '_'만 허용합니다"));
        }

        LocalDateTime parsedDateTime = null;
        if (request.examDateTime() == null || request.examDateTime().isBlank()) {
            errors.add(new FieldError("examDateTime", "필수 항목입니다"));
        } else {
            try {
                parsedDateTime = LocalDateTime.parse(request.examDateTime());
            } catch (DateTimeParseException e) {
                errors.add(new FieldError("examDateTime", "YYYY-MM-DDTHH:mm 형식의 유효한 날짜·시각이어야 합니다"));
            }
        }

        List<String> codes = request.examCodes();
        if (codes == null || codes.isEmpty() || codes.size() > MAX_EXAM_CODES) {
            errors.add(new FieldError("examCodes", "1~20개여야 합니다"));
        } else {
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < codes.size(); i++) {
                String code = codes.get(i);
                if (code == null || code.isBlank() || code.length() > 32) {
                    errors.add(new FieldError("examCodes[" + i + "]", "1~32자의 검사 코드여야 합니다"));
                } else if (!seen.add(code)) {
                    errors.add(new FieldError("examCodes[" + i + "]", "검사 코드가 중복되었습니다"));
                }
            }
        }

        if (!errors.isEmpty()) {
            throw new PrepValidationException(errors);
        }
        return parsedDateTime;
    }

    private List<TimelineStep> mergeAndSort(List<PrepRule> rules, LocalDateTime examDateTime) {
        // EARLIEST: ruleGroup별로 가장 이른(작은) offsetHours 규칙을 대표로 선택하고 적용 검사명을 합친다
        Map<String, MergedRule> merged = new LinkedHashMap<>();

        for (PrepRule rule : rules) {
            String key = rule.mergeStrategy() == MergeStrategy.EARLIEST
                    ? "E|" + rule.ruleGroup()
                    : "K|" + rule.ruleGroup() + "|" + rule.offsetHours() + "|" + rule.title();

            MergedRule existing = merged.get(key);
            if (existing == null) {
                Set<String> exams = new LinkedHashSet<>();
                exams.add(rule.examName());
                merged.put(key, new MergedRule(rule, exams));
            } else {
                existing.examNames.add(rule.examName());
                // 더 이른 시작 시각(더 엄격한 기준)이 오면 대표 규칙을 교체한다
                if (rule.offsetHours() < existing.representative.offsetHours()) {
                    existing.representative = rule;
                }
            }
        }

        return merged.values().stream()
                .map(entry -> toStep(entry.representative, List.copyOf(entry.examNames), examDateTime))
                .sorted(Comparator.comparing(TimelineStep::scheduledAt)
                        .thenComparing(step -> step.category().ordinal())
                        .thenComparing(TimelineStep::ruleGroup))
                .toList();
    }

    private static TimelineStep toStep(PrepRule rule, List<String> examNames, LocalDateTime examDateTime) {
        LocalDateTime scheduledAt = examDateTime.plusHours(rule.offsetHours());
        String dDayLabel = formatDDay(examDateTime, scheduledAt);
        return new TimelineStep(
                scheduledAt,
                dDayLabel,
                rule.offsetHours(),
                rule.ruleGroup(),
                rule.category(),
                rule.title(),
                rule.instruction(),
                examNames,
                rule.sourceCitation());
    }

    static String formatDDay(LocalDateTime examDateTime, LocalDateTime scheduledAt) {
        long days = ChronoUnit.DAYS.between(examDateTime.toLocalDate(), scheduledAt.toLocalDate());
        if (days == 0) {
            return "검진 당일";
        }
        if (days < 0) {
            return "D" + days; // 예: D-7, D-3, D-1
        }
        return "D+" + days;
    }

    private static final class MergedRule {
        PrepRule representative;
        final Set<String> examNames;

        MergedRule(PrepRule representative, Set<String> examNames) {
            this.representative = representative;
            this.examNames = examNames;
        }
    }
}
