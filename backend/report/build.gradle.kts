plugins {
    id("checkupai.java-conventions")
}

dependencies {
    implementation(project(":core"))
    implementation(libs.spring.ai.pdf.document.reader)  // 결과지 PDF 글자 추출 (PDFBox)
    implementation(libs.spring.ai.vector.store)         // VectorStore 추상화 (구현체 pgvector는 app 모듈)
    implementation(libs.spring.web)                     // 컨트롤러 애너테이션, MultipartFile
    implementation(libs.spring.boot)                    // @ConfigurationProperties
}

// 재생 비교 (ADR 0004 5절): 저장된 LLM 출력에 현재 검증기를 다시 적용한다. 모델을 부르지 않는다.
// 입력은 eval/extraction/replay.py가 만든다. 사용: ./gradlew :report:replay --args="<입력 폴더> <출력 폴더>"
tasks.register<JavaExec>("replay") {
    group = "verification"
    description = "저장된 LLM 출력에 현재 검증기를 다시 적용한다 (재생 비교)"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.checkupai.report.extraction.ExtractionReplay")
}

// 식별정보 잔존율 (ADR 0006): 합성 결과지의 식별정보가 외부 전송용 글에 남는지 센다. 모델을 부르지 않는다.
// 사용: ./gradlew :report:piiLeakCheck --args="<데이터 폴더> ..."
tasks.register<JavaExec>("piiLeakCheck") {
    group = "verification"
    description = "합성 결과지에서 외부 전송 전 식별정보 제거가 빠뜨린 것이 있는지 센다"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.checkupai.report.extraction.PersonalInfoLeakCheck")
}

// 스캔 결과지 로컬 OCR 및 식별정보 마스킹 (ADR 0018, 지시서 015): 모델을 부르지 않는다.
// 사용: ./gradlew :report:scanMask --args="<스캔셋 폴더> <출력 폴더>"
tasks.register<JavaExec>("scanMask") {
    group = "verification"
    description = "스캔 PNG를 로컬 Tesseract 컨테이너로 OCR하고 식별정보 상자를 검게 칠한다"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.checkupai.report.extraction.ScanMaskRun")
}
