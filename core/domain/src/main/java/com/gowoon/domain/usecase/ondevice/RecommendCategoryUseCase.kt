package com.gowoon.domain.usecase.ondevice

import com.gowoon.domain.repository.CategoryRecommendRepository
import com.gowoon.model.ondevice.CategoryRecommendResult
import com.gowoon.model.record.ConsumptionType
import javax.inject.Inject

class RecommendCategoryUseCase @Inject constructor(
    private val categoryRecommendRepository: CategoryRecommendRepository
) {
    suspend operator fun invoke(type: ConsumptionType, memo: String): CategoryRecommendResult =
        categoryRecommendRepository.recommend(type, memo)
}
