package com.gowoon.domain.usecase.ondevice

import com.gowoon.domain.repository.CategoryRecommendRepository
import javax.inject.Inject

class StartOnDeviceAiDownloadUseCase @Inject constructor(
    private val categoryRecommendRepository: CategoryRecommendRepository
) {
    operator fun invoke() = categoryRecommendRepository.startDownload()
}
