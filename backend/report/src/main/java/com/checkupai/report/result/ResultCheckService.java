package com.checkupai.report.result;

import com.checkupai.core.center.Center;
import com.checkupai.core.center.CenterDirectory;
import com.checkupai.core.center.CenterItemMapping;
import com.checkupai.report.extraction.ExtractionValidator;
import com.checkupai.report.extraction.ItemCode;
import com.checkupai.report.result.ResultCheckResponse.ItemStatus;
import com.checkupai.report.result.ResultValidationException.FieldError;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 결과 API 요청 검증과 센터 검사코드 매핑·범위 확인 (ADR 0016 결정 3·8·10).
 *
 * <p>LLM을 부르지 않고 결과도 저장하지 않는다. 요청 값({@code value})은 오류 응답과 로그에 남기지 않는다.
 */
@Service
public class ResultCheckService {

    private static final Logger log = LoggerFactory.getLogger(ResultCheckService.class);

    private static final Pattern EXAMINEE_REF = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final Pattern ISO_DATE = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    private static final int MIN_AGE = 0;
    private static final int MAX_AGE = 130;
    private static final int MAX_EXAMS = 10;
    private static final int MAX_ITEMS = 200;
    private static final int MAX_CODE_LENGTH = 32;
    private static final int MAX_VALUE_LENGTH = 64;
    private static final int MAX_UNIT_LENGTH = 32;

    private final CenterDirectory centerDirectory;

    public ResultCheckService(CenterDirectory centerDirectory) {
        this.centerDirectory = centerDirectory;
    }

    /** 요청을 검증하고 현재 센터의 승인된 매핑표로 항목을 매핑해 확인 응답을 만든다. */
    public ResultCheckResponse check(Center center, ResultCheckRequest request) {
        List<LocalDate> examDates = validateStructure(request);
        Map<String, CenterItemMapping> mappings = centerDirectory.approvedMappings(center.id());
        return mapAndCheck(center.id(), request, examDates, mappings);
    }

    /** DB 없이 매핑표를 직접 넘겨 검증과 매핑을 수행한다 (단위 테스트·재사용용). */
    public ResultCheckResponse check(String centerId, ResultCheckRequest request,
                                     Map<String, CenterItemMapping> approvedMappings) {
        List<LocalDate> examDates = validateStructure(request);
        return mapAndCheck(centerId, request, examDates, approvedMappings == null ? Map.of() : approvedMappings);
    }

    private List<LocalDate> validateStructure(ResultCheckRequest request) {
        List<FieldError> errors = new ArrayList<>();
        if (request == null) {
            errors.add(new FieldError("request", "요청 본문이 없습니다"));
            throw new ResultValidationException(errors);
        }

        if (request.examineeRef() == null || request.examineeRef().isBlank()) {
            errors.add(new FieldError("examineeRef", "필수 항목입니다"));
        } else if (!EXAMINEE_REF.matcher(request.examineeRef()).matches()) {
            errors.add(new FieldError("examineeRef", "1~64자의 영문, 숫자, '-', '_'만 허용합니다"));
        }

        if (request.sex() != null && !request.sex().equals("F") && !request.sex().equals("M")) {
            errors.add(new FieldError("sex", "F 또는 M만 허용합니다"));
        }

        if (request.age() != null && (request.age() < MIN_AGE || request.age() > MAX_AGE)) {
            errors.add(new FieldError("age", "0~130 사이의 정수여야 합니다"));
        }

        if (request.language() != null && !request.language().equals("ko")) {
            errors.add(new FieldError("language", "현재 ko만 지원합니다"));
        }

        List<LocalDate> parsedDates = new ArrayList<>();
        List<ResultCheckRequest.Exam> exams = request.exams();
        if (exams == null || exams.isEmpty() || exams.size() > MAX_EXAMS) {
            errors.add(new FieldError("exams", "1~10개여야 합니다"));
        } else {
            Set<LocalDate> seenDates = new HashSet<>();
            for (int i = 0; i < exams.size(); i++) {
                String examPath = "exams[" + i + "]";
                ResultCheckRequest.Exam exam = exams.get(i);
                if (exam == null) {
                    errors.add(new FieldError(examPath, "비어 있을 수 없습니다"));
                    parsedDates.add(null);
                    continue;
                }
                LocalDate date = parseDate(exam.date(), examPath + ".date", errors);
                parsedDates.add(date);
                if (date != null && !seenDates.add(date)) {
                    errors.add(new FieldError(examPath + ".date", "검진 날짜가 중복되었습니다"));
                }
                validateItems(exam.items(), examPath + ".items", errors);
            }
        }

        if (!errors.isEmpty()) {
            throw new ResultValidationException(errors);
        }
        return parsedDates;
    }

    private LocalDate parseDate(String rawDate, String field, List<FieldError> errors) {
        if (rawDate == null || rawDate.isBlank()) {
            errors.add(new FieldError(field, "필수 항목입니다"));
            return null;
        }
        if (!ISO_DATE.matcher(rawDate).matches()) {
            errors.add(new FieldError(field, "YYYY-MM-DD 형식이어야 합니다"));
            return null;
        }
        try {
            return LocalDate.parse(rawDate);
        } catch (DateTimeParseException e) {
            errors.add(new FieldError(field, "유효한 날짜가 아닙니다"));
            return null;
        }
    }

    private void validateItems(List<ResultCheckRequest.Item> items, String path, List<FieldError> errors) {
        if (items == null || items.isEmpty() || items.size() > MAX_ITEMS) {
            errors.add(new FieldError(path, "1~200개여야 합니다"));
            return;
        }
        Set<String> seenCodes = new HashSet<>();
        for (int j = 0; j < items.size(); j++) {
            String itemPath = path + "[" + j + "]";
            ResultCheckRequest.Item item = items.get(j);
            if (item == null) {
                errors.add(new FieldError(itemPath, "비어 있을 수 없습니다"));
                continue;
            }
            if (item.code() == null || item.code().isBlank()) {
                errors.add(new FieldError(itemPath + ".code", "필수 항목입니다"));
            } else if (item.code().length() > MAX_CODE_LENGTH) {
                errors.add(new FieldError(itemPath + ".code", "1~32자여야 합니다"));
            } else if (!seenCodes.add(item.code())) {
                errors.add(new FieldError(itemPath + ".code", "같은 검진 안에 중복된 센터 코드가 있습니다"));
            }

            if (item.value() == null || item.value().isBlank()) {
                errors.add(new FieldError(itemPath + ".value", "필수 항목입니다"));
            } else if (item.value().length() > MAX_VALUE_LENGTH) {
                errors.add(new FieldError(itemPath + ".value", "1~64자여야 합니다"));
            }

            if (item.unit() != null && (item.unit().isBlank() || item.unit().length() > MAX_UNIT_LENGTH)) {
                errors.add(new FieldError(itemPath + ".unit", "1~32자여야 합니다"));
            }
        }
    }

    private ResultCheckResponse mapAndCheck(String centerId, ResultCheckRequest request, List<LocalDate> examDates,
                                            Map<String, CenterItemMapping> mappings) {
        LocalDate latestDate = examDates.stream()
                .max(Comparator.naturalOrder())
                .orElseThrow();

        List<FieldError> mappingErrors = new ArrayList<>();
        List<ResultCheckResponse.Exam> responseExams = new ArrayList<>(request.exams().size());

        for (int i = 0; i < request.exams().size(); i++) {
            ResultCheckRequest.Exam exam = request.exams().get(i);
            LocalDate date = examDates.get(i);
            boolean current = date.equals(latestDate);

            Set<ItemCode> seenStandardCodes = EnumSet.noneOf(ItemCode.class);
            List<ResultCheckResponse.Item> responseItems = new ArrayList<>(exam.items().size());

            for (int j = 0; j < exam.items().size(); j++) {
                ResultCheckRequest.Item item = exam.items().get(j);
                CenterItemMapping mapping = mappings.get(item.code());
                if (mapping == null) {
                    responseItems.add(unmapped(item));
                    continue;
                }

                ItemCode itemCode = parseItemCode(centerId, item.code(), mapping.itemCode());
                if (itemCode == null) {
                    responseItems.add(unmapped(item));
                    continue;
                }

                String resolvedUnit = item.unit() != null ? item.unit() : mapping.unit();
                if (itemCode == ItemCode.OTHER) {
                    responseItems.add(new ResultCheckResponse.Item(
                            item.code(), mapping.centerName(), ItemCode.OTHER,
                            item.value(), resolvedUnit, item.judgment(), ItemStatus.OTHER));
                    continue;
                }

                if (!seenStandardCodes.add(itemCode)) {
                    mappingErrors.add(new FieldError(
                            "exams[" + i + "].items[" + j + "].code",
                            "같은 표준 항목(" + itemCode.name() + ")으로 매핑되는 코드가 중복되었습니다"));
                    continue;
                }

                ItemStatus status = ExtractionValidator.isOutOfRange(itemCode, item.value())
                        ? ItemStatus.OUT_OF_RANGE
                        : ItemStatus.MAPPED;
                responseItems.add(new ResultCheckResponse.Item(
                        item.code(), mapping.centerName(), itemCode,
                        item.value(), resolvedUnit, item.judgment(), status));
            }
            responseExams.add(new ResultCheckResponse.Exam(date, current, List.copyOf(responseItems)));
        }

        if (!mappingErrors.isEmpty()) {
            throw new ResultValidationException(mappingErrors);
        }
        return new ResultCheckResponse(centerId, request.examineeRef(), List.copyOf(responseExams));
    }

    private ResultCheckResponse.Item unmapped(ResultCheckRequest.Item item) {
        return new ResultCheckResponse.Item(
                item.code(), null, null, item.value(), item.unit(), item.judgment(), ItemStatus.UNMAPPED);
    }

    private ItemCode parseItemCode(String centerId, String centerCode, String rawItemCode) {
        if (rawItemCode == null || rawItemCode.isBlank()) {
            log.warn("센터 {} 코드 {}의 매핑 item_code가 비어 있습니다", centerId, centerCode);
            return null;
        }
        try {
            return ItemCode.valueOf(rawItemCode);
        } catch (IllegalArgumentException e) {
            log.warn("센터 {} 코드 {}의 매핑 item_code '{}'이(가) ItemCode에 없습니다", centerId, centerCode, rawItemCode);
            return null;
        }
    }
}
