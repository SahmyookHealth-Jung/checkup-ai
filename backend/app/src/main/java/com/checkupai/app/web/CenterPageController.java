package com.checkupai.app.web;

import com.checkupai.core.center.CenterDirectory;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.server.ResponseStatusException;

/**
 * 센터 이름 웹 화면 라우팅 ({@code GET /c/{centerId}}, ADR 0016 결정 25, 지시서 009).
 * 등록된 센터면 공통 정적 화면({@code static/center.html})을 돌려주고, 없는 센터면 404다.
 */
@Controller
public class CenterPageController {

    private static final MediaType HTML_UTF8 = new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8);
    private static final Resource CENTER_HTML = new ClassPathResource("static/center.html");

    private final CenterDirectory centerDirectory;

    public CenterPageController(CenterDirectory centerDirectory) {
        this.centerDirectory = centerDirectory;
    }

    @GetMapping({"/c/{centerId}", "/c/{centerId}/"})
    public ResponseEntity<Resource> centerPage(@PathVariable String centerId) {
        centerDirectory.findById(centerId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok()
                .contentType(HTML_UTF8)
                .body(CENTER_HTML);
    }
}
