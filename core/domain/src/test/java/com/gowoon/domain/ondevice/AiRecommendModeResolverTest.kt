package com.gowoon.domain.ondevice

import com.gowoon.model.ondevice.AiRecommendMode
import com.gowoon.model.ondevice.OnDeviceAiStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class AiRecommendModeResolverTest {
    @Test
    fun resolve() {
        assertEquals(AiRecommendMode.DISABLED, resolveAiRecommendMode(false, OnDeviceAiStatus.AVAILABLE))
        listOf(OnDeviceAiStatus.UNAVAILABLE, OnDeviceAiStatus.ERROR, OnDeviceAiStatus.CHECKING).forEach {
            assertEquals(AiRecommendMode.DISABLED, resolveAiRecommendMode(true, it))
        }
        assertEquals(AiRecommendMode.DOWNLOADABLE, resolveAiRecommendMode(true, OnDeviceAiStatus.DOWNLOADABLE))
        assertEquals(AiRecommendMode.DOWNLOADING, resolveAiRecommendMode(true, OnDeviceAiStatus.DOWNLOADING))
        assertEquals(AiRecommendMode.AVAILABLE, resolveAiRecommendMode(true, OnDeviceAiStatus.AVAILABLE))
    }
}
