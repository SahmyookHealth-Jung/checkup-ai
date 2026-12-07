plugins {
    id("checkupai.java-conventions")
    alias(libs.plugins.spring.boot)
}

dependencies {
    implementation(project(":core"))
    implementation(project(":report"))
    implementation(project(":stats"))
    implementation(project(":prep"))

    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.actuator)
    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.flyway)
    implementation(libs.flyway.database.postgresql)
    runtimeOnly(libs.postgresql)

    // 모델 공급자는 application.yml의 spring.ai.model.* 설정으로 고른다
    implementation(libs.spring.ai.starter.model.ollama)
    implementation(libs.spring.ai.starter.model.anthropic)
    implementation(libs.spring.ai.starter.vector.store.pgvector)

    testImplementation(libs.json.schema.validator)
}

// 센터 API 키 발급 (ADR 0016 결정 11): DB에는 해시와 앞 10자만 저장하고 평문은 표준 출력에 한 번만 찍는다.
// 사용: ./gradlew :app:issueCenterKey --args="demo-a"
tasks.register<JavaExec>("issueCenterKey") {
    group = "application"
    description = "센터 API 키를 발급해 DB에 해시로 저장하고 평문을 표준 출력에 한 번 출력한다"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.checkupai.app.CenterKeyIssuer")
}
