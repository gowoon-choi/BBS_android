package com.gowoon.domain.usecase.ondevice

import com.gowoon.domain.common.Result
import com.gowoon.domain.repository.CategoryRecommendRepository
import com.gowoon.domain.repository.ConfigRepository
import com.gowoon.model.ondevice.AiRecommendMode
import com.gowoon.model.ondevice.CategoryRecommendResult
import com.gowoon.model.ondevice.OnDeviceAiDownloadResult
import com.gowoon.model.ondevice.OnDeviceAiStatus
import com.gowoon.model.record.ConsumptionType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class GetAiRecommendModeUseCaseTest {
    @Test
    fun enabledReadFails_isDisabledToRespectOptOut() = runBlocking {
        val useCase = GetAiRecommendModeUseCase(
            configRepository = FakeConfigRepository(enabled = Result.Error(message = "read failed")),
            categoryRecommendRepository = FakeCategoryRecommendRepository(OnDeviceAiStatus.AVAILABLE)
        )

        assertEquals(AiRecommendMode.DISABLED, useCase().first())
    }

    @Test
    fun enabledReadSucceeds_followsSavedValue() = runBlocking {
        val useCase = GetAiRecommendModeUseCase(
            configRepository = FakeConfigRepository(enabled = Result.Success(true)),
            categoryRecommendRepository = FakeCategoryRecommendRepository(OnDeviceAiStatus.AVAILABLE)
        )

        assertEquals(AiRecommendMode.AVAILABLE, useCase().first())
    }
}

private class FakeCategoryRecommendRepository(status: OnDeviceAiStatus) : CategoryRecommendRepository {
    private val status = MutableStateFlow(status)
    override fun getStatus(): StateFlow<OnDeviceAiStatus> = status
    override suspend fun refreshStatus() = Unit
    override fun startDownload() = Unit
    override fun getDownloadResults(): Flow<OnDeviceAiDownloadResult> = flowOf()
    override suspend fun warmUp() = Unit
    override suspend fun recommend(type: ConsumptionType, memo: String): CategoryRecommendResult =
        error("not used")
}

private class FakeConfigRepository(private val enabled: Result<Boolean>) : ConfigRepository {
    override suspend fun getAiRecommendEnabled(): Flow<Result<Boolean>> = flowOf(enabled)

    override suspend fun getNoConsumptionTooltipState(): Flow<Result<Boolean>> = error("not used")
    override suspend fun setNoConsumptionTooltipState(state: Boolean): Result<Unit> = error("not used")
    override suspend fun getOnBoardingState(): Result<Boolean> = error("not used")
    override suspend fun setOnBoardingState(state: Boolean): Result<Unit> = error("not used")
    override suspend fun getYesterdayTooltipLastCheckedDay(): Flow<Result<String>> = error("not used")
    override suspend fun setYesterdayTooltipLastCheckedDay(date: String): Result<Unit> = error("not used")
    override suspend fun getStarBottleListTooltipState(): Flow<Result<Boolean>> = error("not used")
    override suspend fun setStarBottleListTooltipState(state: Boolean): Result<Unit> = error("not used")
    override suspend fun getStarBottleListBannerState(): Flow<Result<Boolean>> = error("not used")
    override suspend fun setStarBottleListBannerState(state: Boolean): Result<Unit> = error("not used")
    override suspend fun getStarBottleOpenShownMonth(): Flow<Result<Int>> = error("not used")
    override suspend fun setStarBottleOpenShownMonth(month: Int): Result<Unit> = error("not used")
    override suspend fun getFortuneGuideSheetState(): Flow<Result<Boolean>> = error("not used")
    override suspend fun setFortuneGuideSheetState(state: Boolean): Result<Unit> = error("not used")
    override suspend fun setAiRecommendEnabled(enabled: Boolean): Result<Unit> = error("not used")
    override suspend fun getAiRecommendGuideState(): Flow<Result<Boolean>> = error("not used")
    override suspend fun setAiRecommendGuideState(state: Boolean): Result<Unit> = error("not used")
}
