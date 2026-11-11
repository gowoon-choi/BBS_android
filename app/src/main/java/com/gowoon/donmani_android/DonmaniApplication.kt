package com.gowoon.donmani_android

import android.app.Application
import com.google.android.gms.ads.MobileAds
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Inject
import io.github.aakira.napier.DebugAntilog
import io.github.aakira.napier.Napier

@HiltAndroidApp
class DonmaniApplication : Application() {
    @Inject
    lateinit var onDeviceAiAnalytics: OnDeviceAiAnalytics

    // 프로세스 수명 동안 유지되는 scope (앱 단위 계측용)
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        MobileAds.initialize(this) {
            // TODO status handling
        }
        if (BuildConfig.DEBUG) {
            Napier.base(DebugAntilog())
        }
        onDeviceAiAnalytics.start(applicationScope)
    }
}