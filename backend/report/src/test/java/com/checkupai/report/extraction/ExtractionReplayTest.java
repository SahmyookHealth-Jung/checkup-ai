package com.checkupai.report.extraction;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class ExtractionReplayTest {

    @Test
    @DisplayName("재생 입력이 source(ocr.txt)를 지정하면 텍스트 원문으로 검증한다")
    void replaysAgainstOcrTextSource(@TempDir Path tmp) throws Exception {
        Path ocr = tmp.resolve("ocr.txt");
        Files.writeString(ocr, "공복혈당 112 mg/dL 100 미만 정상B(경계)\n", StandardCharsets.UTF_8);

        Path inDir = tmp.resolve("in");
        Path outDir = tmp.resolve("out");
        Files.createDirectories(inDir);

        JsonMapper mapper = JsonMapper.builder().build();
        var input = new ExtractionReplay.Input(
                "doc-001", null, ocr.toString(),
                new ExtractionReplay.Header(null, CheckupReport.ExamType.UNKNOWN, CheckupReport.Sex.FEMALE, 42),
                List.of(
                        new ReportItem(ItemCode.FASTING_GLUCOSE, "공복혈당", "112", "mg/dL", "100 미만", "정상B(경계)"),
                        new ReportItem(ItemCode.AST, "AST", "999", "U/L", null, null)),
                null, null);
        mapper.writeValue(inDir.resolve("doc-001.json").toFile(), input);

        ExtractionReplay.main(new String[] {inDir.toString(), outDir.toString()});

        var output = mapper.readValue(outDir.resolve("doc-001.json").toFile(), ExtractionReplay.Output.class);
        assertThat(output.validatedItems()).hasSize(1);
        assertThat(output.validatedItems().getFirst().code()).isEqualTo(ItemCode.FASTING_GLUCOSE);
        assertThat(output.issues()).extracting(ExtractionValidator.Issue::type)
                .contains(ExtractionValidator.IssueType.UNGROUNDED_VALUE);
    }
}
