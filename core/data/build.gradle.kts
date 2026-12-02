plugins {
    alias(libs.plugins.donmani.android.library)
    alias(libs.plugins.donmani.hilt)
}

android {
    namespace = "com.gowoon.data"
}

dependencies {
    implementation(projects.core.network)
    implementation(projects.core.datastore)
    implementation(projects.core.domain)
    implementation(projects.core.model)
    implementation(projects.core.genai)

    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.kotlinx.serialization)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutine.test)

    // 온디바이스 추론 평가 하네스(src/androidTest)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    // 1-2 실험: SDK를 직접 호출해 취소·동시 요청·background 동작 관찰
    androidTestImplementation(libs.mlkit.genai.prompt)
    // 2-3 실험: structured output(@Generable) 스키마 생성
    kspAndroidTest(libs.mlkit.genai.schema.compiler)
    // 3-4 B 트랙: 앱에 직접 넣는 모델(Gemma3-1B-IT .task, LiteRT-LM)로 양자화 비교. 운영 앱에는 포함되지 않는다.
    androidTestImplementation(libs.litertlm.android)
}