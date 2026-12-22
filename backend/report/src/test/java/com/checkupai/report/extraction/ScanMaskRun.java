package com.checkupai.report.extraction;

import com.checkupai.core.privacy.PersonalInfoRedactor;
import com.checkupai.core.privacy.PersonalInfoRedactor.Span;
import com.checkupai.core.privacy.PersonalInfoType;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.NoninvertibleTransformException;
import java.awt.geom.Point2D;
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
import java.util.Locale;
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
 * 스캔 결과지 로컬 OCR과 식별정보 마스킹 실행기 (ADR 0018, 지시서 015·017).
 *
 * <p>OCR 변형({@code --variant=O0|O1|O2|O3} 또는 환경변수 {@code OCR_VARIANT}, 기본 {@code O0}):
 * <ul>
 *   <li>{@code O0}: 015 기준선 그대로 (원본 이미지 + 기본 tessdata)</li>
 *   <li>{@code O1}: 2배 Lanczos 확대 + 흑백 + 기본 tessdata</li>
 *   <li>{@code O2}: {@code O1} + {@code tessdata_best}</li>
 *   <li>{@code O3}: {@code O2} + 기울기 바로잡기(투영 분산) + 국소 이진화(Sauvola)</li>
 * </ul>
 *
 * <p>전처리 이미지에서 얻은 낱말 상자 좌표는 역변환({@link AffineTransform#createInverse()})으로
 * 원본 이미지 좌표로 되돌린 뒤 원본 PNG 위에 검게 칠한다.
 *
 * <p>실행 (backend/에서):
 * {@code ./gradlew :report:scanMask --args="<스캔셋 폴더> <출력 폴더> [--variant=O0] [--extra-code] [--split=dev|test|all] [--o2-check]"}
 */
public final class ScanMaskRun {

    static final String DEFAULT_TESSERACT_CMD = "docker exec -i checkup-ocr tesseract";
    static final String DEFAULT_TESSDATA_BEST_DIR = "/usr/share/tesseract-ocr/5/tessdata_best";
    static final int MASK_PADDING_PX = 4;
    static final int UPSCALE_FACTOR = 2;

    private static final Pattern PAGE_PNG = Pattern.compile("^(.+)-p(\\d+)\\.png$");
    private static final Pattern REPORT_SEQ = Pattern.compile("-(\\d+)$");

    /**
     * 이미지 칠하기 전용 규칙 (지시서 017 할 일 4-1): 라벨이 없어도 영문자와 숫자가 섞이고 숫자가 4개 이상인
     * 하이픈 코드(예: SYN-50520, C-461725, ABC-2026-1234)를 찾는다.
     * 날짜(2026-07-19), 수치 범위(150-450), 짧은 검사 약어(hs-CRP, 25-OH)는 걸리지 않는다.
     */
    private static final Pattern UNLABELED_HYPHEN_CODE = Pattern.compile(
            "(?<![A-Za-z0-9-])(?=[A-Za-z0-9-]*[A-Za-z])(?=(?:[A-Za-z0-9-]*\\d){4})"
                    + "[A-Za-z0-9]+(?:-[A-Za-z0-9]+)+(?![A-Za-z0-9-])");

    public enum Variant {
        O0(false, false, false),
        O1(true, false, false),
        O2(true, true, false),
        O3(true, true, true);

        private final boolean upscaleGray;
        private final boolean useBestData;
        private final boolean deskewBinarize;

        Variant(boolean upscaleGray, boolean useBestData, boolean deskewBinarize) {
            this.upscaleGray = upscaleGray;
            this.useBestData = useBestData;
            this.deskewBinarize = deskewBinarize;
        }

        public boolean upscaleGray() {
            return upscaleGray;
        }

        public boolean useBestData() {
            return useBestData;
        }

        public boolean deskewBinarize() {
            return deskewBinarize;
        }

        static Variant parse(String value) {
            if (value == null || value.isBlank()) {
                return O0;
            }
            return Variant.valueOf(value.trim().toUpperCase(Locale.ROOT));
        }
    }

    private ScanMaskRun() {
    }

    public static void main(String[] args) throws Exception {
        CliOptions opt = parseArgs(args);
        Files.createDirectories(opt.outDir());

        List<String> cmdPrefix = tesseractCommandPrefix(System.getenv("TESSERACT_CMD"));
        String bestDir = resolveBestDir(System.getenv("TESSDATA_BEST_DIR"));
        JsonMapper mapper = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
        PersonalInfoRedactor redactor = new PersonalInfoRedactor();

        List<String> reportIds = filterBySplit(loadReportIds(opt.inDir(), mapper), opt.split());
        long totalOcrMs = 0;
        int totalBoxes = 0;

        System.out.printf("scanMask 시작: variant=%s extraCode=%s split=%s o2Check=%s reports=%d%n",
                opt.variant(), opt.extraCode(), opt.split(), opt.o2Check(), reportIds.size());

        for (int idx = 0; idx < reportIds.size(); idx++) {
            String reportId = reportIds.get(idx);
            List<PageFile> pageFiles = findPages(opt.inDir(), reportId);
            if (pageFiles.isEmpty()) {
                throw new IllegalStateException("페이지 PNG 없음: " + reportId + " in " + opt.inDir());
            }

            List<byte[]> rawPngs = new ArrayList<>();
            List<BufferedImage> rawImages = new ArrayList<>();
            List<PreprocessedPage> preprocessedPages = new ArrayList<>();
            List<PageOcr> pageOcrs = new ArrayList<>();
            List<Long> ocrLatencies = new ArrayList<>();
            List<Long> preprocessLatencies = new ArrayList<>();

            for (PageFile pf : pageFiles) {
                byte[] pngBytes = Files.readAllBytes(pf.path());
                BufferedImage orig = readImage(pngBytes);
                rawPngs.add(pngBytes);
                rawImages.add(orig);

                long prepStarted = System.nanoTime();
                PreprocessedPage prep = preprocess(orig, pngBytes, opt.variant());
                long prepMs = (System.nanoTime() - prepStarted) / 1_000_000;
                preprocessedPages.add(prep);
                preprocessLatencies.add(prepMs);

                OcrOutput tsv = runTesseractTsv(cmdPrefix, prep.pngBytes(), opt.variant().useBestData() ? bestDir : null);
                ocrLatencies.add(prepMs + tsv.latencyMs());
                pageOcrs.add(parseTsv(tsv.tsv()));
            }

            DocumentOcr docOcr = assembleDocument(pageOcrs);
            List<Span> spans = findMaskSpans(redactor, docOcr.text(), opt.extraCode());

            Map<String, Integer> redactionCounts = new TreeMap<>();
            for (Span span : spans) {
                redactionCounts.merge(span.type().name(), 1, Integer::sum);
            }

            Path reportOut = opt.outDir().resolve(reportId);
            Files.createDirectories(reportOut);
            Files.writeString(reportOut.resolve("ocr.txt"), docOcr.text(), StandardCharsets.UTF_8);

            List<PageMeta> pageMetas = new ArrayList<>();
            List<String> maskedPageTexts = new ArrayList<>();
            List<String> maskedO2PageTexts = new ArrayList<>();
            int reportBoxes = 0;
            long reportOcrMs = 0;
            long reportMaskedOcrMs = 0;

            for (int p = 0; p < pageFiles.size(); p++) {
                PageFile pf = pageFiles.get(p);
                BufferedImage orig = rawImages.get(p);
                PreprocessedPage prep = preprocessedPages.get(p);

                List<WordBox> matchedInPrep = matchingBoxes(docOcr.wordsByPage().get(p), spans);
                List<WordBox> boxesInOrig = matchedInPrep.stream()
                        .map(b -> mapBoxToOriginal(b, prep.inverseToOriginal(), orig.getWidth(), orig.getHeight()))
                        .toList();

                byte[] maskedPng = paintBlackBoxes(rawPngs.get(p), boxesInOrig, MASK_PADDING_PX);
                Files.write(reportOut.resolve("masked-p" + pf.pageNo() + ".png"), maskedPng);

                BufferedImage maskedImg = readImage(maskedPng);
                PreprocessedPage maskedPrep = preprocess(maskedImg, maskedPng, opt.variant());
                OcrOutput maskedTsv = runTesseractTsv(cmdPrefix, maskedPrep.pngBytes(),
                        opt.variant().useBestData() ? bestDir : null);
                PageOcr maskedOcr = parseTsv(maskedTsv.tsv());
                maskedPageTexts.add(maskedOcr.text());

                if (opt.o2Check()) {
                    if (opt.variant() == Variant.O2) {
                        maskedO2PageTexts.add(maskedOcr.text());
                    } else {
                        PreprocessedPage o2Prep = preprocess(maskedImg, maskedPng, Variant.O2);
                        OcrOutput o2Tsv = runTesseractTsv(cmdPrefix, o2Prep.pngBytes(), bestDir);
                        maskedO2PageTexts.add(parseTsv(o2Tsv.tsv()).text());
                    }
                }

                long ocrMs = ocrLatencies.get(p);
                reportOcrMs += ocrMs;
                reportMaskedOcrMs += maskedTsv.latencyMs();
                reportBoxes += boxesInOrig.size();
                pageMetas.add(new PageMeta(pf.pageNo(), ocrMs, preprocessLatencies.get(p), maskedTsv.latencyMs(),
                        pageOcrs.get(p).words().size(), boxesInOrig.size(),
                        Math.round(prep.deskewAngleDeg() * 100.0) / 100.0));
            }

            Files.writeString(reportOut.resolve("masked-ocr.txt"),
                    String.join("\n", maskedPageTexts), StandardCharsets.UTF_8);
            if (opt.o2Check()) {
                Files.writeString(reportOut.resolve("masked-ocr-o2.txt"),
                        String.join("\n", maskedO2PageTexts), StandardCharsets.UTF_8);
            }

            ReportMeta meta = new ReportMeta(reportId, opt.variant().name(), opt.extraCode(), pageMetas,
                    reportOcrMs, reportMaskedOcrMs, reportBoxes, redactionCounts);
            mapper.writeValue(reportOut.resolve("meta.json").toFile(), meta);

            totalOcrMs += reportOcrMs;
            totalBoxes += reportBoxes;
            System.out.printf("[%d/%d] %s | variant=%s | ocr=%dms | boxes=%d | redactions=%s%n",
                    idx + 1, reportIds.size(), reportId, opt.variant(), reportOcrMs, reportBoxes, redactionCounts);
        }

        System.out.printf("완료: variant=%s 보고서 %d개 → %s (총 OCR %dms, 평균 %dms, 칠한 상자 %d개)%n",
                opt.variant(), reportIds.size(), opt.outDir(), totalOcrMs,
                reportIds.isEmpty() ? 0 : totalOcrMs / reportIds.size(), totalBoxes);
    }

    static CliOptions parseArgs(String[] args) {
        List<String> positional = new ArrayList<>();
        Variant variant = Variant.parse(System.getenv("OCR_VARIANT"));
        boolean extraCode = "true".equalsIgnoreCase(System.getenv("MASK_EXTRA_CODE"));
        String split = "all";
        boolean o2Check = false;

        for (String arg : args) {
            if (arg.startsWith("--variant=")) {
                variant = Variant.parse(arg.substring("--variant=".length()));
            } else if (arg.equals("--extra-code")) {
                extraCode = true;
            } else if (arg.startsWith("--extra-code=")) {
                extraCode = Boolean.parseBoolean(arg.substring("--extra-code=".length()));
            } else if (arg.startsWith("--split=")) {
                split = arg.substring("--split=".length()).trim().toLowerCase(Locale.ROOT);
            } else if (arg.equals("--o2-check")) {
                o2Check = true;
            } else if (arg.startsWith("--")) {
                throw new IllegalArgumentException("알 수 없는 옵션: " + arg);
            } else {
                positional.add(arg);
            }
        }
        if (positional.size() != 2) {
            throw new IllegalArgumentException(
                    "사용법: ScanMaskRun <스캔셋 폴더> <출력 폴더> [--variant=O0|O1|O2|O3] [--extra-code] [--split=dev|test|all] [--o2-check]");
        }
        return new CliOptions(
                Path.of(positional.get(0)).toAbsolutePath().normalize(),
                Path.of(positional.get(1)).toAbsolutePath().normalize(),
                variant, extraCode, split, o2Check);
    }

    static List<String> filterBySplit(List<String> ids, String split) {
        if ("all".equals(split)) {
            return ids;
        }
        return ids.stream().filter(id -> {
            Matcher m = REPORT_SEQ.matcher(id);
            if (!m.find()) {
                return false;
            }
            int seq = Integer.parseInt(m.group(1));
            return switch (split) {
                case "dev" -> seq >= 1 && seq <= 5;
                case "test" -> seq >= 6 && seq <= 10;
                default -> throw new IllegalArgumentException("지원하지 않는 split: " + split);
            };
        }).toList();
    }

    static List<Span> findMaskSpans(PersonalInfoRedactor redactor, String text, boolean includeUnlabeledCode) {
        List<Span> base = redactor.findSpans(text);
        if (!includeUnlabeledCode) {
            return base;
        }
        List<Span> extra = findUnlabeledCodeSpans(text);
        if (extra.isEmpty()) {
            return base;
        }
        List<Span> merged = new ArrayList<>(base);
        for (Span candidate : extra) {
            boolean overlaps = base.stream()
                    .anyMatch(b -> b.start() < candidate.end() && candidate.start() < b.end());
            if (!overlaps) {
                merged.add(candidate);
            }
        }
        merged.sort(Comparator.comparingInt(Span::start).thenComparingInt(Span::end));
        return List.copyOf(merged);
    }

    /** 이미지 칠하기 전용: 라벨 없이 글자+숫자(4개 이상)가 섞인 하이픈 코드를 찾는다. */
    static List<Span> findUnlabeledCodeSpans(String text) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        List<Span> spans = new ArrayList<>();
        Matcher matcher = UNLABELED_HYPHEN_CODE.matcher(text);
        while (matcher.find()) {
            spans.add(new Span(PersonalInfoType.RECORD_NUMBER, matcher.start(), matcher.end()));
        }
        return List.copyOf(spans);
    }

    static PreprocessedPage preprocess(BufferedImage orig, byte[] origPngBytes, Variant variant) throws IOException {
        if (!variant.upscaleGray()) {
            return new PreprocessedPage(origPngBytes, new AffineTransform(), 0.0);
        }
        BufferedImage gray2x = upscaleLanczosGrayscale(orig, UPSCALE_FACTOR);
        AffineTransform forward = AffineTransform.getScaleInstance(UPSCALE_FACTOR, UPSCALE_FACTOR);
        double deskewAngle = 0.0;
        BufferedImage target = gray2x;

        if (variant.deskewBinarize()) {
            double skewDeg = estimateSkewAngleDeg(gray2x);
            deskewAngle = -skewDeg;
            RotatedResult rotated = rotateGrayscale(gray2x, deskewAngle);
            AffineTransform combined = new AffineTransform(rotated.transform());
            combined.concatenate(forward);
            forward = combined;
            target = sauvolaBinarize(rotated.image(), 31, 0.2);
        }

        AffineTransform inverse;
        try {
            inverse = forward.createInverse();
        } catch (NoninvertibleTransformException e) {
            throw new IllegalStateException("전처리 좌표 역변환 실패", e);
        }
        return new PreprocessedPage(encodePng(target), inverse, deskewAngle);
    }

    /** 분리형 2-패스 Lanczos-3 확대 + 흑백 변환. */
    static BufferedImage upscaleLanczosGrayscale(BufferedImage src, int scale) {
        int sw = src.getWidth();
        int sh = src.getHeight();
        int dw = sw * scale;
        int dh = sh * scale;

        float[] gray = new float[sw * sh];
        for (int y = 0; y < sh; y++) {
            int row = y * sw;
            for (int x = 0; x < sw; x++) {
                int rgb = src.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;
                gray[row + x] = 0.299f * r + 0.587f * g + 0.114f * b;
            }
        }

        // 1패스: 가로 Lanczos-3 (a=3)
        float[] horiz = new float[dw * sh];
        int[][] xIndices = new int[dw][6];
        float[][] xWeights = new float[dw][6];
        precomputeLanczos3(sw, dw, xIndices, xWeights);
        for (int y = 0; y < sh; y++) {
            int srcRow = y * sw;
            int dstRow = y * dw;
            for (int x = 0; x < dw; x++) {
                float acc = 0f;
                int[] idx = xIndices[x];
                float[] w = xWeights[x];
                for (int k = 0; k < 6; k++) {
                    acc += gray[srcRow + idx[k]] * w[k];
                }
                horiz[dstRow + x] = acc;
            }
        }

        // 2패스: 세로 Lanczos-3 (a=3)
        BufferedImage out = new BufferedImage(dw, dh, BufferedImage.TYPE_BYTE_GRAY);
        int[][] yIndices = new int[dh][6];
        float[][] yWeights = new float[dh][6];
        precomputeLanczos3(sh, dh, yIndices, yWeights);
        var raster = out.getRaster();
        byte[] rowBuf = new byte[dw];
        for (int y = 0; y < dh; y++) {
            int[] idx = yIndices[y];
            float[] w = yWeights[y];
            for (int x = 0; x < dw; x++) {
                float acc = 0f;
                for (int k = 0; k < 6; k++) {
                    acc += horiz[idx[k] * dw + x] * w[k];
                }
                int clamped = Math.max(0, Math.min(255, Math.round(acc)));
                rowBuf[x] = (byte) clamped;
            }
            raster.setDataElements(0, y, dw, 1, rowBuf);
        }
        return out;
    }

    private static void precomputeLanczos3(int srcLen, int dstLen, int[][] indices, float[][] weights) {
        double ratio = (double) srcLen / dstLen;
        for (int i = 0; i < dstLen; i++) {
            double center = (i + 0.5) * ratio - 0.5;
            int start = (int) Math.floor(center) - 2;
            double sum = 0.0;
            double[] raw = new double[6];
            for (int k = 0; k < 6; k++) {
                int s = start + k;
                indices[i][k] = Math.max(0, Math.min(srcLen - 1, s));
                raw[k] = lanczos3(center - s);
                sum += raw[k];
            }
            for (int k = 0; k < 6; k++) {
                weights[i][k] = (float) (sum == 0.0 ? 0.0 : raw[k] / sum);
            }
        }
    }

    private static double lanczos3(double x) {
        double ax = Math.abs(x);
        if (ax < 1e-9) {
            return 1.0;
        }
        if (ax >= 3.0) {
            return 0.0;
        }
        double px = Math.PI * ax;
        return (Math.sin(px) / px) * (Math.sin(px / 3.0) / (px / 3.0));
    }

    /**
     * 문서 기울기 각도(도)를 수평 투영 프로파일 분산으로 추정한다 (범위 -5°~+5°).
     * 반환값은 문서가 시계방향(+)으로 기운 각도이며, 바로잡으려면 {@code -skewDeg}만큼 회전한다.
     */
    static double estimateSkewAngleDeg(BufferedImage gray) {
        int step = Math.max(1, Math.min(gray.getWidth(), gray.getHeight()) / 600);
        int sw = gray.getWidth() / step;
        int sh = gray.getHeight() / step;
        int[] samples = new int[sw * sh];
        var raster = gray.getRaster();
        long sum = 0;
        for (int y = 0; y < sh; y++) {
            for (int x = 0; x < sw; x++) {
                int v = raster.getSample(x * step, y * step, 0);
                samples[y * sw + x] = v;
                sum += v;
            }
        }
        double mean = (double) sum / Math.max(1, samples.length);
        int thresh = (int) Math.round(mean - 25.0);
        // 잉크 좌표 목록만 모아두면 각도별 투영이 매우 빠르다
        int[] inkX = new int[samples.length];
        int[] inkY = new int[samples.length];
        int inkCount = 0;
        int cx = sw / 2;
        int cy = sh / 2;
        for (int y = 0; y < sh; y++) {
            int row = y * sw;
            for (int x = 0; x < sw; x++) {
                if (samples[row + x] < thresh) {
                    inkX[inkCount] = x - cx;
                    inkY[inkCount] = y - cy;
                    inkCount++;
                }
            }
        }
        if (inkCount < 50) {
            return 0.0;
        }

        double bestAngle = 0.0;
        double bestScore = -1.0;
        // 1단계: 0.25° 간격으로 -5°~+5° 탐색
        for (int k = -20; k <= 20; k++) {
            double deg = k * 0.25;
            double score = projectionVariance(inkX, inkY, inkCount, sh, deg);
            if (score > bestScore) {
                bestScore = score;
                bestAngle = deg;
            }
        }
        // 2단계: 최댓값 주변 ±0.4°를 0.05° 간격으로 정밀 탐색
        double refinedBest = bestAngle;
        for (int k = -8; k <= 8; k++) {
            double deg = bestAngle + k * 0.05;
            double score = projectionVariance(inkX, inkY, inkCount, sh, deg);
            if (score > bestScore) {
                bestScore = score;
                refinedBest = deg;
            }
        }
        return refinedBest;
    }

    private static double projectionVariance(int[] inkX, int[] inkY, int count, int sh, double skewDeg) {
        // 문서가 시계방향(+skewDeg)으로 기울어 있으면 -skewDeg 회전해 수평 투영한다
        double rad = Math.toRadians(-skewDeg);
        double sin = Math.sin(rad);
        double cos = Math.cos(rad);
        int bins = sh + 40;
        int offset = bins / 2;
        int[] hist = new int[bins];
        for (int i = 0; i < count; i++) {
            int ry = (int) Math.round(inkX[i] * sin + inkY[i] * cos) + offset;
            if (ry >= 0 && ry < bins) {
                hist[ry]++;
            }
        }
        double sumSq = 0.0;
        for (int h : hist) {
            sumSq += (double) h * h;
        }
        return sumSq;
    }

    static RotatedResult rotateGrayscale(BufferedImage src, double angleDeg) {
        int w = src.getWidth();
        int h = src.getHeight();
        if (Math.abs(angleDeg) < 0.05) {
            return new RotatedResult(src, new AffineTransform());
        }
        double rad = Math.toRadians(angleDeg);
        double absCos = Math.abs(Math.cos(rad));
        double absSin = Math.abs(Math.sin(rad));
        int nw = (int) Math.ceil(w * absCos + h * absSin);
        int nh = (int) Math.ceil(h * absCos + w * absSin);

        AffineTransform tx = new AffineTransform();
        tx.translate(nw / 2.0, nh / 2.0);
        tx.rotate(rad);
        tx.translate(-w / 2.0, -h / 2.0);

        BufferedImage dst = new BufferedImage(nw, nh, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = dst.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, nw, nh);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(src, tx, null);
        } finally {
            g.dispose();
        }
        return new RotatedResult(dst, tx);
    }

    /** 적분 이미지 기반 Sauvola 국소 적응 이진화 (밝기 불균일·잡음 대응). */
    static BufferedImage sauvolaBinarize(BufferedImage gray, int radius, double k) {
        int w = gray.getWidth();
        int h = gray.getHeight();
        int stride = w + 1;
        long[] sum = new long[stride * (h + 1)];
        long[] sumSq = new long[stride * (h + 1)];
        var raster = gray.getRaster();
        int[] pixels = new int[w * h];

        for (int y = 0; y < h; y++) {
            long rowSum = 0;
            long rowSumSq = 0;
            int prevRow = y * stride;
            int currRow = (y + 1) * stride;
            for (int x = 0; x < w; x++) {
                int v = raster.getSample(x, y, 0);
                pixels[y * w + x] = v;
                rowSum += v;
                rowSumSq += (long) v * v;
                sum[currRow + x + 1] = sum[prevRow + x + 1] + rowSum;
                sumSq[currRow + x + 1] = sumSq[prevRow + x + 1] + rowSumSq;
            }
        }

        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        var outRaster = out.getRaster();
        byte[] rowBuf = new byte[w];
        for (int y = 0; y < h; y++) {
            int y1 = Math.max(0, y - radius);
            int y2 = Math.min(h - 1, y + radius);
            int r1 = y1 * stride;
            int r2 = (y2 + 1) * stride;
            for (int x = 0; x < w; x++) {
                int x1 = Math.max(0, x - radius);
                int x2 = Math.min(w - 1, x + radius);
                int area = (x2 - x1 + 1) * (y2 - y1 + 1);
                long s = sum[r2 + x2 + 1] - sum[r1 + x2 + 1] - sum[r2 + x1] + sum[r1 + x1];
                long sq = sumSq[r2 + x2 + 1] - sumSq[r1 + x2 + 1] - sumSq[r2 + x1] + sumSq[r1 + x1];
                double mean = (double) s / area;
                double variance = Math.max(0.0, (double) sq / area - mean * mean);
                double std = Math.sqrt(variance);
                double threshold = mean * (1.0 + k * (std / 128.0 - 1.0));
                rowBuf[x] = pixels[y * w + x] < threshold ? (byte) 0 : (byte) 255;
            }
            outRaster.setDataElements(0, y, w, 1, rowBuf);
        }
        return out;
    }

    /** 전처리 이미지의 낱말 상자 네 꼭짓점을 역변환해 원본 이미지 좌표의 바운딩 박스로 되돌린다. */
    static WordBox mapBoxToOriginal(WordBox box, AffineTransform inverse, int origW, int origH) {
        if (inverse.isIdentity()) {
            return box;
        }
        double x1 = box.left();
        double y1 = box.top();
        double x2 = box.left() + box.width();
        double y2 = box.top() + box.height();
        Point2D[] corners = {
                new Point2D.Double(x1, y1),
                new Point2D.Double(x2, y1),
                new Point2D.Double(x1, y2),
                new Point2D.Double(x2, y2)
        };
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        for (Point2D corner : corners) {
            Point2D mapped = inverse.transform(corner, null);
            minX = Math.min(minX, mapped.getX());
            minY = Math.min(minY, mapped.getY());
            maxX = Math.max(maxX, mapped.getX());
            maxY = Math.max(maxY, mapped.getY());
        }
        int left = Math.max(0, Math.min(origW, (int) Math.floor(minX)));
        int top = Math.max(0, Math.min(origH, (int) Math.floor(minY)));
        int right = Math.max(left, Math.min(origW, (int) Math.ceil(maxX)));
        int bottom = Math.max(top, Math.min(origH, (int) Math.ceil(maxY)));
        return new WordBox(box.text(), left, top, right - left, bottom - top, box.start(), box.end());
    }

    static List<String> tesseractCommandPrefix(String envValue) {
        String raw = (envValue == null || envValue.isBlank()) ? DEFAULT_TESSERACT_CMD : envValue.trim();
        return Arrays.asList(raw.split("\\s+"));
    }

    private static String resolveBestDir(String envValue) {
        return (envValue == null || envValue.isBlank()) ? DEFAULT_TESSDATA_BEST_DIR : envValue.trim();
    }

    static OcrOutput runTesseractTsv(List<String> cmdPrefix, byte[] pngBytes, String tessdataDir)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(cmdPrefix);
        if (tessdataDir != null && !tessdataDir.isBlank()) {
            command.add("--tessdata-dir");
            command.add(tessdataDir);
        }
        command.addAll(List.of("stdin", "stdout", "-l", "kor+eng", "tsv"));

        long started = System.nanoTime();
        Process process = new ProcessBuilder(command).start();

        Thread writer = new Thread(() -> {
            try (OutputStream os = process.getOutputStream()) {
                os.write(pngBytes);
                os.flush();
            } catch (IOException ignored) {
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

    static byte[] paintBlackBoxes(byte[] pngBytes, List<WordBox> boxes, int paddingPx) throws IOException {
        BufferedImage source = readImage(pngBytes);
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
        return encodePng(canvas);
    }

    private static BufferedImage readImage(byte[] pngBytes) throws IOException {
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(pngBytes));
        if (img == null) {
            throw new IOException("PNG 이미지를 읽지 못함");
        }
        return img;
    }

    private static byte[] encodePng(BufferedImage img) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static boolean needsSpace(RawWord prev, RawWord curr, int lineHeight) {
        int gap = curr.left() - (prev.left() + prev.width());
        if (gap > lineHeight * 0.40) {
            return true;
        }
        char leftEnd = prev.text().charAt(prev.text().length() - 1);
        char rightStart = curr.text().charAt(0);
        boolean touchesHangul = isHangul(leftEnd) || isHangul(rightStart);
        return !touchesHangul;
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

    record CliOptions(Path inDir, Path outDir, Variant variant, boolean extraCode, String split, boolean o2Check) {
    }

    record PreprocessedPage(byte[] pngBytes, AffineTransform inverseToOriginal, double deskewAngleDeg) {
    }

    record RotatedResult(BufferedImage image, AffineTransform transform) {
    }

    record OcrOutput(String tsv, long latencyMs) {
    }

    record WordBox(String text, int left, int top, int width, int height, int start, int end) {
    }

    record PageOcr(String text, List<WordBox> words) {
    }

    record DocumentOcr(String text, List<List<WordBox>> wordsByPage) {
    }

    record PageMeta(int page, long ocrMs, long preprocessMs, long maskedOcrMs, int wordCount, int maskedBoxes,
                    double deskewAngleDeg) {
    }

    record ReportMeta(String id, String variant, boolean extraCode, List<PageMeta> pages,
                      long totalOcrMs, long totalMaskedOcrMs, int totalMaskedBoxes,
                      Map<String, Integer> redactionCounts) {
    }
}
