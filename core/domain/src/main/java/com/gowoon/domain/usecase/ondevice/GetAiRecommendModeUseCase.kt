package com.gowoon.domain.usecase.ondevice

import com.gowoon.domain.common.Result
import com.gowoon.domain.ondevice.resolveAiRecommendMode
import com.gowoon.domain.repository.CategoryRecommendRepository
import com.gowoon.domain.repository.ConfigRepository
import com.gowoon.model.ondevice.AiRecommendMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject

class GetAiRecommendModeUseCase @Inject constructor(
    private val configRepository: ConfigRepository,
    private val categoryRecommendRepository: CategoryRecommendRepository
) {
    suspend operator fun invoke(): Flow<AiRecommendMode> =
        combine(
            configRepository.getAiRecommendEnabled(),
            categoryRecommendRepository.getStatus()
        ) { enabled, status ->
            // 설정 값을 읽지 못하면 사용자가 꺼 둔 경우를 무시하지 않도록 OFF로 본다.
            resolveAiRecommendMode((enabled as? Result.Success)?.data ?: false, status)
        }.distinctUntilChanged()
}
