package com.gowoon.domain.usecase.ondevice

import com.gowoon.domain.repository.CategoryRecommendRepository
import com.gowoon.model.ondevice.OnDeviceAiStatus
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

class GetOnDeviceAiStatusUseCase @Inject constructor(
    private val categoryRecommendRepository: CategoryRecommendRepository
) {
    operator fun invoke(): StateFlow<OnDeviceAiStatus> = categoryRecommendRepository.getStatus()
}
