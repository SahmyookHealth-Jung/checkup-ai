package com.checkupai.report.extraction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.checkupai.core.privacy.PersonalInfoRedactor;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ScanMaskRunTest {

    private final PersonalInfoRedactor redactor = new PersonalInfoRedactor();

    @Test
    @DisplayName("TSV에서 쪼개진 한글 음절은 간격에 따라 붙이고 단어 사이는 공백을 둔다")
    void parsesTsvAndReconstructsKoreanSpacing() {
        String tsv = """
                level\tpage_num\tblock_num\tpar_num\tline_num\tword_num\tleft\ttop\twidth\theight\tconf\ttext
                5\t1\t1\t1\t1\t1\t105\t195\t17\t17\t92.4\t강
                5\t1\t1\t1\t1\t2\t124\t195\t6\t7\t93.1\t*
                5\t1\t1\t1\t1\t3\t135\t194\t13\t18\t93.3\t지
                5\t1\t1\t1\t1\t4\t158\t194\t14\t17\t93.3\t님
                5\t1\t2\t1\t1\t1\t123\t230\t40\t17\t93.1\t등록
                5\t1\t2\t1\t1\t2\t165\t230\t39\t17\t93.3\t번호:
                5\t1\t2\t1\t1\t3\t214\t230\t111\t17\t90.5\tSYN-50520
                """;

        var page = ScanMaskRun.parseTsv(tsv);
        assertThat(page.text()).isEqualTo("강*지 님\n등록번호: SYN-50520");

        var doc = ScanMaskRun.assembleDocument(List.of(page));
        var spans = redactor.findSpans(doc.text());
        var boxes = ScanMaskRun.matchingBoxes(doc.wordsByPage().getFirst(), spans);

        assertThat(boxes).extracting(ScanMaskRun.WordBox::text)
                .containsExactly("강", "*", "지", "SYN-50520");
    }

    @Test
    @DisplayName("걸린 낱말 상자를 여백 4px로 넓혀 검게 칠하고 바깥 픽셀은 유지한다")
    void paintsBlackBoxWithPadding() throws Exception {
        BufferedImage img = new BufferedImage(100, 60, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 60; y++) {
            for (int x = 0; x < 100; x++) {
                img.setRGB(x, y, Color.WHITE.getRGB());
            }
        }
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        ImageIO.write(img, "png", raw);

        var box = new ScanMaskRun.WordBox("강*지", 20, 15, 30, 10, 0, 3);
        byte[] masked = ScanMaskRun.paintBlackBoxes(raw.toByteArray(), List.of(box), ScanMaskRun.MASK_PADDING_PX);
        BufferedImage out = ImageIO.read(new ByteArrayInputStream(masked));

        assertThat(out.getRGB(16, 11)).isEqualTo(Color.BLACK.getRGB());
        assertThat(out.getRGB(53, 28)).isEqualTo(Color.BLACK.getRGB());
        assertThat(out.getRGB(15, 11)).isEqualTo(Color.WHITE.getRGB());
        assertThat(out.getRGB(54, 28)).isEqualTo(Color.WHITE.getRGB());
        assertThat(out.getRGB(0, 0)).isEqualTo(Color.WHITE.getRGB());
    }

    @Test
    @DisplayName("TESSERACT_CMD 환경변수가 비어 있으면 기본 docker exec 명령을 쓴다")
    void resolvesTesseractCommandPrefix() {
        assertThat(ScanMaskRun.tesseractCommandPrefix(null))
                .containsExactly("docker", "exec", "-i", "checkup-ocr", "tesseract");
        assertThat(ScanMaskRun.tesseractCommandPrefix("  "))
                .containsExactly("docker", "exec", "-i", "checkup-ocr", "tesseract");
        assertThat(ScanMaskRun.tesseractCommandPrefix("tesseract --oem 1"))
                .containsExactly("tesseract", "--oem", "1");
    }

    @Test
    @DisplayName("2배 확대와 회전 전처리의 상자 좌표를 원본 이미지 좌표로 정확히 되돌린다")
    void mapsPreprocessedBoxBackToOriginalCoordinates() throws Exception {
        // 1) 2배 확대(O1/O2) 역변환
        AffineTransform scaleInv = AffineTransform.getScaleInstance(2.0, 2.0).createInverse();
        var scaledBox = new ScanMaskRun.WordBox("SYN-50520", 200, 100, 120, 40, 0, 9);
        var origFromScale = ScanMaskRun.mapBoxToOriginal(scaledBox, scaleInv, 400, 300);
        assertThat(origFromScale.left()).isEqualTo(100);
        assertThat(origFromScale.top()).isEqualTo(50);
        assertThat(origFromScale.width()).isEqualTo(60);
        assertThat(origFromScale.height()).isEqualTo(20);

        // 2) 2배 확대 + 회전(O3) 역변환: 원본 (100, 50, 40x20)을 정변환한 뒤 다시 역변환하면 원본 상자를 포함해야 한다
        BufferedImage dummy = new BufferedImage(400, 300, BufferedImage.TYPE_BYTE_GRAY);
        var rotated = ScanMaskRun.rotateGrayscale(dummy, -3.0);
        AffineTransform forward = new AffineTransform(rotated.transform());
        forward.concatenate(AffineTransform.getScaleInstance(2.0, 2.0));
        AffineTransform inverse = forward.createInverse();

        double[] srcPts = {50, 25, 90, 25, 50, 45, 90, 45};
        double[] dstPts = new double[8];
        forward.transform(srcPts, 0, dstPts, 0, 4);
        double minX = Math.min(Math.min(dstPts[0], dstPts[2]), Math.min(dstPts[4], dstPts[6]));
        double minY = Math.min(Math.min(dstPts[1], dstPts[3]), Math.min(dstPts[5], dstPts[7]));
        double maxX = Math.max(Math.max(dstPts[0], dstPts[2]), Math.max(dstPts[4], dstPts[6]));
        double maxY = Math.max(Math.max(dstPts[1], dstPts[3]), Math.max(dstPts[5], dstPts[7]));

        var rotBox = new ScanMaskRun.WordBox("CODE", (int) Math.floor(minX), (int) Math.floor(minY),
                (int) Math.ceil(maxX - minX), (int) Math.ceil(maxY - minY), 0, 4);
        var mappedBack = ScanMaskRun.mapBoxToOriginal(rotBox, inverse, 200, 150);

        assertThat(mappedBack.left()).isLessThanOrEqualTo(50);
        assertThat(mappedBack.top()).isLessThanOrEqualTo(25);
        assertThat(mappedBack.left() + mappedBack.width()).isGreaterThanOrEqualTo(90);
        assertThat(mappedBack.top() + mappedBack.height()).isGreaterThanOrEqualTo(45);
    }

    @Test
    @DisplayName("라벨 없는 하이픈 코드 규칙은 수검번호 모양만 잡고 날짜·참고치·짧은 약어는 건드리지 않는다")
    void unlabeledCodeRuleMatchesIdCodesOnly() {
        String text = """
                등록 번호: SYN-50520 / 고객 번호 C-461725 / 코드 ABC-2026-1234
                검진일 2026-07-19, 혈소판 150-450 10^3/uL, 참고치 13.0-16.5
                고감도 C반응단백 hs-CRP 0.8, 25-OH 비타민D 22.1, T-Bil 0.9, HbA1c 5.4
                """;

        var spans = ScanMaskRun.findUnlabeledCodeSpans(text);
        var matched = spans.stream().map(s -> text.substring(s.start(), s.end())).toList();

        assertThat(matched).containsExactly("SYN-50520", "C-461725", "ABC-2026-1234");
    }

    @Test
    @DisplayName("기울기 추정은 시계방향 3도 기울어진 줄무늬 문서의 각도를 근사 복원한다")
    void estimatesSkewAngleOnTiltedLines() {
        BufferedImage straight = new BufferedImage(600, 600, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = straight.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 600, 600);
        g.setColor(Color.BLACK);
        for (int y = 80; y < 520; y += 30) {
            g.fillRect(80, y, 440, 6);
        }
        g.dispose();

        BufferedImage tilted = ScanMaskRun.rotateGrayscale(straight, 3.0).image();
        double estimated = ScanMaskRun.estimateSkewAngleDeg(tilted);

        assertThat(estimated).isCloseTo(3.0, within(0.5));
    }

    @Test
    @DisplayName("dev/test 분할 필터가 양식별 -001~005와 -006~010을 정확히 나눈다")
    void filtersDevAndTestSplits() {
        List<String> ids = List.of("lab-001", "lab-005", "lab-006", "lab-010", "guide-003", "guide-008");
        assertThat(ScanMaskRun.filterBySplit(ids, "dev")).containsExactly("lab-001", "lab-005", "guide-003");
        assertThat(ScanMaskRun.filterBySplit(ids, "test")).containsExactly("lab-006", "lab-010", "guide-008");
    }
}
