package com.gowoon.domain.usecase.ondevice

import com.gowoon.domain.repository.CategoryRecommendRepository
import javax.inject.Inject

class RefreshOnDeviceAiStatusUseCase @Inject constructor(
    private val categoryRecommendRepository: CategoryRecommendRepository
) {
    suspend operator fun invoke() = categoryRecommendRepository.refreshStatus()
}
