package com.gowoon.domain.ondevice

import com.gowoon.model.ondevice.AiRecommendMode
import com.gowoon.model.ondevice.OnDeviceAiStatus

fun resolveAiRecommendMode(enabled: Boolean, status: OnDeviceAiStatus): AiRecommendMode {
    if (!enabled) return AiRecommendMode.DISABLED
    return when (status) {
        OnDeviceAiStatus.AVAILABLE -> AiRecommendMode.AVAILABLE
        OnDeviceAiStatus.DOWNLOADABLE -> AiRecommendMode.DOWNLOADABLE
        OnDeviceAiStatus.DOWNLOADING -> AiRecommendMode.DOWNLOADING
        OnDeviceAiStatus.UNAVAILABLE,
        OnDeviceAiStatus.ERROR,
        OnDeviceAiStatus.CHECKING -> AiRecommendMode.DISABLED
    }
}
