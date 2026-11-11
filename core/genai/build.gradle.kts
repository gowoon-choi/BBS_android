plugins {
    alias(libs.plugins.donmani.android.library)
}

android {
    namespace = "com.gowoon.genai"
}

dependencies {
    implementation(libs.mlkit.genai.prompt)
    implementation(libs.kotlinx.coroutine.android)

    testImplementation(libs.junit)
}
