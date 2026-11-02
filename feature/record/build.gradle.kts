plugins {
    alias(libs.plugins.donmani.android.feature)
}

android {
    namespace = "com.gowoon.record"
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutine.test)
    androidTestImplementation(libs.bundles.android.ui.test)
}