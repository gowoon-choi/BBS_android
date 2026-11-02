package com.gowoon.donmani_android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.rememberNavController
import com.gowoon.common.util.FirebaseAnalyticsUtil
import com.gowoon.common.util.NotificationConstants
import com.gowoon.common.util.NotificationPermissionUtil
import com.gowoon.designsystem.theme.DonmaniTheme
import com.gowoon.domain.usecase.ondevice.GetOnDeviceAiStatusUseCase
import com.gowoon.donmani_android.navigation.DonmaniNavHost
import com.gowoon.ui.GradientBackground
import com.gowoon.model.ondevice.OnDeviceAiStatus
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var getOnDeviceAiStatusUseCase: GetOnDeviceAiStatusUseCase

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        checkNotificationPermission()
        FirebaseAnalyticsUtil.initialize()
        val notificationType = intent.extras?.getString(NotificationConstants.NOTIFICATION_TYPE_KEY)
        val isTodayExpenseExist = intent.extras?.getString(NotificationConstants.IS_TODAY_EXPENSE_EXIST_KEY)
        observeOnDeviceAiDownload()
        notificationType?.let {
            FirebaseAnalyticsUtil.sendEvent(
                trigger = FirebaseAnalyticsUtil.EventTrigger.OPEN,
                eventName = "notification_open",
                Pair("notificationType", it)
            )
        }
        setContent {
            DonmaniTheme {
                val navController = rememberNavController()
                val appState = rememberAppState(navController)
                GradientBackground {
                    DonmaniNavHost(
                        navController = navController,
                        isFromFcmAndType = notificationType,
                        isTodayExpenseExist = isTodayExpenseExist
                    )
                }
            }
        }
    }

    // on-device 모델 다운로드 결과 로깅 (다운로드는 화면과 무관하게 진행되므로 앱 레벨에서 관찰)
    private fun observeOnDeviceAiDownload() {
        lifecycleScope.launch {
            var previous: OnDeviceAiStatus? = null
            getOnDeviceAiStatusUseCase().collect { status ->
                if (previous == OnDeviceAiStatus.DOWNLOADING) {
                    when (status) {
                        OnDeviceAiStatus.AVAILABLE -> "ondevice_download_complete"
                        OnDeviceAiStatus.DOWNLOADABLE, OnDeviceAiStatus.ERROR -> "ondevice_download_fail"
                        else -> null
                    }?.let { eventName ->
                        FirebaseAnalyticsUtil.sendEvent(
                            trigger = FirebaseAnalyticsUtil.EventTrigger.VIEW,
                            eventName = eventName
                        )
                    }
                }
                previous = status
            }
        }
    }

    private fun checkNotificationPermission() {
        if (!NotificationPermissionUtil.isNotificationPermissionGranted(this)) {
            NotificationPermissionUtil.requestNotificationPermission(this) {
                if (it) {
                    // TODO granted
                }
            }
        }
    }
}
