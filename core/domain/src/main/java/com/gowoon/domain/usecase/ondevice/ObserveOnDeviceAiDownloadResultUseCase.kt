package com.gowoon.domain.usecase.ondevice

import com.gowoon.domain.repository.CategoryRecommendRepository
import com.gowoon.model.ondevice.OnDeviceAiDownloadResult
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

class ObserveOnDeviceAiDownloadResultUseCase @Inject constructor(
    private val categoryRecommendRepository: CategoryRecommendRepository
) {
    operator fun invoke(): Flow<OnDeviceAiDownloadResult> = categoryRecommendRepository.getDownloadResults()
}
