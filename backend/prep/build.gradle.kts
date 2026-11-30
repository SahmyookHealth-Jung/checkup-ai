plugins {
    id("checkupai.java-conventions")
}

dependencies {
    // 기능 모듈 의존 규칙(ADR 0002): core에만 의존하고 report·stats를 참조하지 않는다
    implementation(project(":core"))
    implementation(libs.spring.web)
    implementation(libs.spring.jdbc)
    implementation(libs.spring.boot)
}
