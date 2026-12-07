package com.checkupai.report.extraction;

import static org.assertj.core.api.Assertions.assertThat;

import com.checkupai.core.privacy.PersonalInfoRedactor;
import java.awt.Color;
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

        // 여백 4px 안쪽: x in [16, 53], y in [11, 28]
        assertThat(out.getRGB(16, 11)).isEqualTo(Color.BLACK.getRGB());
        assertThat(out.getRGB(53, 28)).isEqualTo(Color.BLACK.getRGB());
        // 여백 바깥쪽은 흰색 유지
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
}
