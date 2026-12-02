package com.gowoon.domain.usecase.ondevice

import com.gowoon.domain.common.Result
import com.gowoon.domain.repository.ConfigRepository
import javax.inject.Inject

class HideAiRecommendGuideUseCase @Inject constructor(
    private val configRepository: ConfigRepository
) {
    suspend operator fun invoke(): Result<Unit> = configRepository.setAiRecommendGuideState(false)
}
