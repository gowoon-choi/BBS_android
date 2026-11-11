package com.gowoon.donmani_android

import com.gowoon.common.util.FirebaseAnalyticsUtil
import com.gowoon.domain.usecase.ondevice.GetOnDeviceAiStatusUseCase
import com.gowoon.domain.usecase.ondevice.ObserveOnDeviceAiDownloadResultUseCase
import com.gowoon.model.ondevice.OnDeviceAiDownloadResult
import com.gowoon.model.ondevice.OnDeviceAiStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 온디바이스 AI의 앱 단위 GA 계측. 다운로드는 화면과 무관하게 진행되므로 Application 수명에서 관찰한다.
 * - 사용자 속성 `ai_device_status`: 기기의 AI 지원 상태(도달률). 설정 ON/OFF와는 별개다.
 * - 이벤트 `receive_ai_download`: 다운로드 완료/실패와 소요 시간, 실패 사유(다운로드 퍼널 끝단)
 */
@Singleton
class OnDeviceAiAnalytics @Inject constructor(
    private val getOnDeviceAiStatusUseCase: GetOnDeviceAiStatusUseCase,
    private val observeOnDeviceAiDownloadResultUseCase: ObserveOnDeviceAiDownloadResultUseCase
) {
    fun start(scope: CoroutineScope) {
        scope.launch {
            getOnDeviceAiStatusUseCase()
                .filter { it != OnDeviceAiStatus.CHECKING }
                .distinctUntilChanged()
                .collect { status ->
                    FirebaseAnalyticsUtil.setUserProperty(USER_PROPERTY_STATUS, status.name.lowercase())
                }
        }
        scope.launch {
            observeOnDeviceAiDownloadResultUseCase().collect(::logDownloadResult)
        }
    }

    private fun logDownloadResult(result: OnDeviceAiDownloadResult) {
        FirebaseAnalyticsUtil.sendEvent(
            trigger = FirebaseAnalyticsUtil.EventTrigger.RECEIVE,
            eventName = "ai_download",
            params = listOfNotNull(
                Pair(
                    "result",
                    when (result) {
                        is OnDeviceAiDownloadResult.Completed -> "success"
                        is OnDeviceAiDownloadResult.Failed -> "fail"
                    }
                ),
                (result as? OnDeviceAiDownloadResult.Failed)?.let { Pair("fail_reason", it.reason) },
                Pair("resumed", result.resumed.toString())
            ),
            numbers = listOf(Pair("duration_ms", result.durationMillis))
        )
    }

    private companion object {
        const val USER_PROPERTY_STATUS = "ai_device_status"
    }
}
