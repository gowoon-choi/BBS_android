package com.gowoon.domain.usecase.ondevice

import com.gowoon.domain.common.Result
import com.gowoon.domain.repository.ConfigRepository
import javax.inject.Inject

class SetAiRecommendEnabledUseCase @Inject constructor(
    private val configRepository: ConfigRepository
) {
    suspend operator fun invoke(enabled: Boolean): Result<Unit> =
        configRepository.setAiRecommendEnabled(enabled)
}
