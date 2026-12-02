package com.gowoon.domain.repository

import com.gowoon.model.ondevice.CategoryRecommendResult
import com.gowoon.model.ondevice.OnDeviceAiDownloadResult
import com.gowoon.model.ondevice.OnDeviceAiStatus
import com.gowoon.model.record.ConsumptionType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface CategoryRecommendRepository {
    fun getStatus(): StateFlow<OnDeviceAiStatus>
    suspend fun refreshStatus()

    /** 이미 다운로드 중이면 무시한다. 화면을 벗어나도 계속 진행된다. */
    fun startDownload()

    /** 다운로드가 끝날 때마다(완료/실패) 결과를 한 번 내보낸다. 구독 전에 끝난 결과는 받지 못한다. */
    fun getDownloadResults(): Flow<OnDeviceAiDownloadResult>
    suspend fun warmUp()

    /** 실패하면 GA 분석용 원인을 담은 [CategoryRecommendResult.Failure]를 반환한다. */
    suspend fun recommend(type: ConsumptionType, memo: String): CategoryRecommendResult
}
