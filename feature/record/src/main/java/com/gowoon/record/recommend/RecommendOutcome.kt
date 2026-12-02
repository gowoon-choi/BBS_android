package com.gowoon.record.recommend

import com.gowoon.model.record.Category

internal enum class RecommendOutcome(val value: String) {
    ACCEPTED("accepted"), // AI 추천을 그대로 사용
    CHANGED("changed"), // 추천이 있었지만 다른 카테고리를 선택
    MANUAL("manual"), // 추천을 쓸 수 있었지만 추천 전에 직접 선택
    NONE("none") // 진입 시점에 추천을 쓸 수 없는 상태
}

internal fun recommendOutcome(
    entryAvailable: Boolean,
    recommended: Category?,
    final: Category
): RecommendOutcome = when {
    recommended != null && final == recommended -> RecommendOutcome.ACCEPTED
    recommended != null -> RecommendOutcome.CHANGED
    entryAvailable -> RecommendOutcome.MANUAL
    else -> RecommendOutcome.NONE
}
