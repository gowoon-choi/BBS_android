package com.gowoon.domain.repository

import com.gowoon.model.ondevice.OnDeviceAiStatus
import com.gowoon.model.record.Category
import com.gowoon.model.record.ConsumptionType
import kotlinx.coroutines.flow.StateFlow

interface CategoryRecommendRepository {
    fun getStatus(): StateFlow<OnDeviceAiStatus>
    suspend fun refreshStatus()

    /** 이미 다운로드 중이면 무시한다. 화면을 벗어나도 계속 진행된다. */
    fun startDownload()
    suspend fun warmUp()

    /** 추천에 실패하면 null을 반환한다. */
    suspend fun recommend(type: ConsumptionType, memo: String): Category?
}
