package com.checkupai.report.extraction;

import com.checkupai.core.privacy.PersonalInfoRedactor;
import com.checkupai.core.privacy.PersonalInfoRedactor.Span;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * 스캔 결과지 로컬 OCR과 식별정보 마스킹 실행기 (ADR 0018, 지시서 015).
 *
 * <p>보고서마다:
 * <ol>
 *   <li>각 페이지 PNG 바이트를 표준 입력으로 로컬 Tesseract 컨테이너에 넘겨 TSV 낱말·상자를 얻는다.</li>
 *   <li>줄 단위로 글자를 모아 대조용 원문({@code ocr.txt})을 만든다.</li>
 *   <li>{@link PersonalInfoRedactor#findSpans(String)}로 식별정보 글자 범위를 찾고,
 *       겹치는 낱말 상자를 여백 4px로 넓혀 검게 칠한 {@code masked-p<n>.png}를 쓴다.</li>
 *   <li>칠한 PNG를 다시 OCR해 잔존 확인용 {@code masked-ocr.txt}를 남긴다.</li>
 * </ol>
 *
 * <p>실행 (backend/에서): {@code ./gradlew :report:scanMask --args="<스캔셋 폴더> <출력 폴더>"}
 */
public final class ScanMaskRun {

    static final String DEFAULT_TESSERACT_CMD = "docker exec -i checkup-ocr tesseract";
    static final int MASK_PADDING_PX = 4;
    private static final Pattern PAGE_PNG = Pattern.compile("^(.+)-p(\\d+)\\.png$");

    private ScanMaskRun() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            System.err.println("사용법: ScanMaskRun <스캔셋 폴더> <출력 폴더>");
            System.exit(2);
        }
        Path inDir = Path.of(args[0]).toAbsolutePath().normalize();
        Path outDir = Path.of(args[1]).toAbsolutePath().normalize();
        Files.createDirectories(outDir);

        List<String> cmdPrefix = tesseractCommandPrefix(System.getenv("TESSERACT_CMD"));
        JsonMapper mapper = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
        PersonalInfoRedactor redactor = new PersonalInfoRedactor();

        List<String> reportIds = loadReportIds(inDir, mapper);
        long totalOcrMs = 0;
        int totalBoxes = 0;

        for (int idx = 0; idx < reportIds.size(); idx++) {
            String reportId = reportIds.get(idx);
            List<PageFile> pageFiles = findPages(inDir, reportId);
            if (pageFiles.isEmpty()) {
                throw new IllegalStateException("페이지 PNG 없음: " + reportId + " in " + inDir);
            }

            List<byte[]> rawPngs = new ArrayList<>();
            List<PageOcr> pageOcrs = new ArrayList<>();
            List<Long> ocrLatencies = new ArrayList<>();
            for (PageFile pf : pageFiles) {
                byte[] pngBytes = Files.readAllBytes(pf.path());
                rawPngs.add(pngBytes);
                OcrOutput tsv = runTesseractTsv(cmdPrefix, pngBytes);
                ocrLatencies.add(tsv.latencyMs());
                pageOcrs.add(parseTsv(tsv.tsv()));
            }

            DocumentOcr docOcr = assembleDocument(pageOcrs);
            List<Span> spans = redactor.findSpans(docOcr.text());

            Map<String, Integer> redactionCounts = new TreeMap<>();
            for (Span span : spans) {
                redactionCounts.merge(span.type().name(), 1, Integer::sum);
            }

            Path reportOut = outDir.resolve(reportId);
            Files.createDirectories(reportOut);
            Files.writeString(reportOut.resolve("ocr.txt"), docOcr.text(), StandardCharsets.UTF_8);

            List<PageMeta> pageMetas = new ArrayList<>();
            List<String> maskedPageTexts = new ArrayList<>();
            int reportBoxes = 0;
            long reportOcrMs = 0;
            long reportMaskedOcrMs = 0;

            for (int p = 0; p < pageFiles.size(); p++) {
                PageFile pf = pageFiles.get(p);
                List<WordBox> toMask = matchingBoxes(docOcr.wordsByPage().get(p), spans);
                byte[] maskedPng = paintBlackBoxes(rawPngs.get(p), toMask, MASK_PADDING_PX);
                Files.write(reportOut.resolve("masked-p" + pf.pageNo() + ".png"), maskedPng);

                OcrOutput maskedTsv = runTesseractTsv(cmdPrefix, maskedPng);
                PageOcr maskedOcr = parseTsv(maskedTsv.tsv());
                maskedPageTexts.add(maskedOcr.text());

                long ocrMs = ocrLatencies.get(p);
                reportOcrMs += ocrMs;
                reportMaskedOcrMs += maskedTsv.latencyMs();
                reportBoxes += toMask.size();
                pageMetas.add(new PageMeta(pf.pageNo(), ocrMs, maskedTsv.latencyMs(),
                        pageOcrs.get(p).words().size(), toMask.size()));
            }

            String maskedText = String.join("\n", maskedPageTexts);
            Files.writeString(reportOut.resolve("masked-ocr.txt"), maskedText, StandardCharsets.UTF_8);

            ReportMeta meta = new ReportMeta(reportId, pageMetas, reportOcrMs, reportMaskedOcrMs,
                    reportBoxes, redactionCounts);
            mapper.writeValue(reportOut.resolve("meta.json").toFile(), meta);

            totalOcrMs += reportOcrMs;
            totalBoxes += reportBoxes;
            System.out.printf("[%d/%d] %s | pages=%d | ocr=%dms | maskedBoxes=%d | redactions=%s%n",
                    idx + 1, reportIds.size(), reportId, pageFiles.size(), reportOcrMs, reportBoxes, redactionCounts);
        }

        System.out.printf("완료: 보고서 %d개 → %s (총 OCR %dms, 칠한 상자 %d개)%n",
                reportIds.size(), outDir, totalOcrMs, totalBoxes);
    }

    static List<String> tesseractCommandPrefix(String envValue) {
        String raw = (envValue == null || envValue.isBlank()) ? DEFAULT_TESSERACT_CMD : envValue.trim();
        return Arrays.asList(raw.split("\\s+"));
    }

    static OcrOutput runTesseractTsv(List<String> cmdPrefix, byte[] pngBytes) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(cmdPrefix);
        command.addAll(List.of("stdin", "stdout", "-l", "kor+eng", "tsv"));

        long started = System.nanoTime();
        Process process = new ProcessBuilder(command).start();

        // stdin 쓰기와 stdout/stderr 읽기를 동시에 진행해 파이프 데드락을 막는다
        Thread writer = new Thread(() -> {
            try (OutputStream os = process.getOutputStream()) {
                os.write(pngBytes);
                os.flush();
            } catch (IOException ignored) {
                // 프로세스가 먼저 종료되면 아래 exitCode 검사에서 실패로 처리한다
            }
        }, "tesseract-stdin");
        ByteArrayOutputStream stderrBuf = new ByteArrayOutputStream();
        Thread errReader = new Thread(() -> {
            try (InputStream es = process.getErrorStream()) {
                es.transferTo(stderrBuf);
            } catch (IOException ignored) {
            }
        }, "tesseract-stderr");

        writer.start();
        errReader.start();
        byte[] stdoutBytes;
        try (InputStream is = process.getInputStream()) {
            stdoutBytes = is.readAllBytes();
        }
        int exitCode = process.waitFor();
        writer.join();
        errReader.join();
        long latencyMs = (System.nanoTime() - started) / 1_000_000;

        if (exitCode != 0) {
            String stderr = stderrBuf.toString(StandardCharsets.UTF_8).strip();
            throw new IllegalStateException("Tesseract 실패 (exit=" + exitCode + "): " + stderr);
        }
        return new OcrOutput(new String(stdoutBytes, StandardCharsets.UTF_8), latencyMs);
    }

    /**
     * Tesseract TSV 출력을 줄 단위 글자와 각 낱말의 상자·글자 위치로 바꾼다.
     *
     * <p>한국어(kor) 모델은 공백이 없는 음절도 별도 TSV 낱말로 쪼갠다(예: "강", "*", "지").
     * 한글/CJK가 맞닿아 있고 가로 간격이 줄 높이의 40% 이하이면 공백 없이 이어 붙이고,
     * 그 밖에는 공백 하나를 넣는다. 이렇게 해야 정규식(식별정보 탐지)과 원문 대조가 정상 동작한다.
     */
    static PageOcr parseTsv(String tsv) {
        Map<LineKey, List<RawWord>> lines = new LinkedHashMap<>();
        String[] rows = tsv.split("\\R");
        for (int i = 1; i < rows.length; i++) {
            String row = rows[i];
            if (row.isEmpty()) {
                continue;
            }
            String[] cols = row.split("\t", -1);
            if (cols.length < 12) {
                continue;
            }
            if (!"5".equals(cols[0].trim())) {
                continue;
            }
            String text = cols[11].trim();
            if (text.isEmpty()) {
                continue;
            }
            int block = parseInt(cols[2]);
            int par = parseInt(cols[3]);
            int line = parseInt(cols[4]);
            int left = parseInt(cols[6]);
            int top = parseInt(cols[7]);
            int width = parseInt(cols[8]);
            int height = parseInt(cols[9]);
            lines.computeIfAbsent(new LineKey(block, par, line), k -> new ArrayList<>())
                    .add(new RawWord(text, left, top, width, height));
        }

        StringBuilder pageText = new StringBuilder();
        List<WordBox> words = new ArrayList<>();
        boolean firstLine = true;
        for (List<RawWord> lineWords : lines.values()) {
            if (!firstLine) {
                pageText.append('\n');
            }
            firstLine = false;
            int lineHeight = medianHeight(lineWords);
            RawWord prev = null;
            for (RawWord curr : lineWords) {
                if (prev != null && needsSpace(prev, curr, lineHeight)) {
                    pageText.append(' ');
                }
                int start = pageText.length();
                pageText.append(curr.text());
                int end = pageText.length();
                words.add(new WordBox(curr.text(), curr.left(), curr.top(), curr.width(), curr.height(), start, end));
                prev = curr;
            }
        }
        return new PageOcr(pageText.toString(), List.copyOf(words));
    }

    static DocumentOcr assembleDocument(List<PageOcr> pages) {
        StringBuilder full = new StringBuilder();
        List<List<WordBox>> shiftedByPage = new ArrayList<>();
        for (int i = 0; i < pages.size(); i++) {
            if (i > 0) {
                full.append('\n');
            }
            int offset = full.length();
            PageOcr page = pages.get(i);
            full.append(page.text());
            List<WordBox> shifted = new ArrayList<>(page.words().size());
            for (WordBox w : page.words()) {
                shifted.add(new WordBox(w.text(), w.left(), w.top(), w.width(), w.height(),
                        w.start() + offset, w.end() + offset));
            }
            shiftedByPage.add(List.copyOf(shifted));
        }
        return new DocumentOcr(full.toString(), List.copyOf(shiftedByPage));
    }

    /** 식별정보 범위({@code spans})와 한 글자라도 겹치는 낱말 상자를 돌려준다. */
    static List<WordBox> matchingBoxes(List<WordBox> pageWords, List<Span> spans) {
        if (spans.isEmpty() || pageWords.isEmpty()) {
            return List.of();
        }
        List<WordBox> matched = new ArrayList<>();
        for (WordBox word : pageWords) {
            for (Span span : spans) {
                if (word.start() < span.end() && span.start() < word.end()) {
                    matched.add(word);
                    break;
                }
            }
        }
        return List.copyOf(matched);
    }

    /** 지정한 상자들을 사방 {@code paddingPx}px만큼 넓혀 검게 칠한 PNG 바이트를 돌려준다. */
    static byte[] paintBlackBoxes(byte[] pngBytes, List<WordBox> boxes, int paddingPx) throws IOException {
        BufferedImage source = ImageIO.read(new ByteArrayInputStream(pngBytes));
        if (source == null) {
            throw new IOException("PNG 이미지를 읽지 못함");
        }
        BufferedImage canvas = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        try {
            g.drawImage(source, 0, 0, null);
            g.setColor(Color.BLACK);
            int maxW = canvas.getWidth();
            int maxH = canvas.getHeight();
            for (WordBox box : boxes) {
                if (box.width() <= 0 || box.height() <= 0) {
                    continue;
                }
                int x1 = Math.max(0, box.left() - paddingPx);
                int y1 = Math.max(0, box.top() - paddingPx);
                int x2 = Math.min(maxW, box.left() + box.width() + paddingPx);
                int y2 = Math.min(maxH, box.top() + box.height() + paddingPx);
                if (x2 > x1 && y2 > y1) {
                    g.fillRect(x1, y1, x2 - x1, y2 - y1);
                }
            }
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(canvas, "png", out);
        return out.toByteArray();
    }

    private static boolean needsSpace(RawWord prev, RawWord curr, int lineHeight) {
        int gap = curr.left() - (prev.left() + prev.width());
        if (gap > lineHeight * 0.40) {
            return true;
        }
        char leftEnd = prev.text().charAt(prev.text().length() - 1);
        char rightStart = curr.text().charAt(0);
        // 한글이 어느 한쪽에도 닿아 있지 않으면(영문·숫자 낱말끼리) 공백을 둔다
        boolean touchesHangul = isHangul(leftEnd) || isHangul(rightStart);
        if (!touchesHangul) {
            return true;
        }
        // 한글과 괄호/가림표/음절 사이는 간격이 좁으면 붙여 쓴다
        return false;
    }

    private static boolean isHangul(char ch) {
        return (ch >= 0xAC00 && ch <= 0xD7A3) || (ch >= 0x3131 && ch <= 0x318E);
    }

    private static int medianHeight(List<RawWord> words) {
        int[] heights = words.stream().mapToInt(RawWord::height).filter(h -> h > 0).sorted().toArray();
        if (heights.length == 0) {
            return 18;
        }
        return heights[heights.length / 2];
    }

    private static int parseInt(String s) {
        return Integer.parseInt(s.trim());
    }

    private static List<String> loadReportIds(Path inDir, JsonMapper mapper) throws IOException {
        Path manifest = inDir.resolve("manifest.jsonl");
        if (Files.exists(manifest)) {
            List<String> ids = new ArrayList<>();
            for (String line : Files.readAllLines(manifest, StandardCharsets.UTF_8)) {
                if (line.isBlank()) {
                    continue;
                }
                Map<String, Object> row = mapper.readValue(line, new TypeReference<>() {});
                ids.add(String.valueOf(row.get("id")));
            }
            return ids;
        }
        try (Stream<Path> files = Files.list(inDir)) {
            return files.map(p -> PAGE_PNG.matcher(p.getFileName().toString()))
                    .filter(Matcher::matches)
                    .map(m -> m.group(1))
                    .distinct()
                    .sorted()
                    .toList();
        }
    }

    private static List<PageFile> findPages(Path inDir, String reportId) {
        try (Stream<Path> files = Files.list(inDir)) {
            return files.map(p -> {
                        Matcher m = PAGE_PNG.matcher(p.getFileName().toString());
                        return m.matches() && m.group(1).equals(reportId)
                                ? new PageFile(Integer.parseInt(m.group(2)), p) : null;
                    })
                    .filter(pf -> pf != null)
                    .sorted(Comparator.comparingInt(PageFile::pageNo))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private record LineKey(int block, int par, int line) {
    }

    private record RawWord(String text, int left, int top, int width, int height) {
    }

    private record PageFile(int pageNo, Path path) {
    }

    record OcrOutput(String tsv, long latencyMs) {
    }

    record WordBox(String text, int left, int top, int width, int height, int start, int end) {
    }

    record PageOcr(String text, List<WordBox> words) {
    }

    record DocumentOcr(String text, List<List<WordBox>> wordsByPage) {
    }

    record PageMeta(int page, long ocrMs, long maskedOcrMs, int wordCount, int maskedBoxes) {
    }

    record ReportMeta(String id, List<PageMeta> pages, long totalOcrMs, long totalMaskedOcrMs,
                      int totalMaskedBoxes, Map<String, Integer> redactionCounts) {
    }
}
