package com.gowoon.record.recommend

import com.gowoon.model.record.GoodCategory
import org.junit.Assert.assertEquals
import org.junit.Test

class RecommendOutcomeTest {
    @Test
    fun accepted_whenFinalEqualsRecommended() {
        // 추천 → 다른 카테고리 → 다시 추천값으로 돌아온 경우도 최종값만 보므로 accepted
        assertEquals(
            RecommendOutcome.ACCEPTED,
            recommendOutcome(entryAvailable = true, recommended = GoodCategory.HEALING, final = GoodCategory.HEALING)
        )
    }

    @Test
    fun changed_whenFinalDiffersFromRecommended() {
        assertEquals(
            RecommendOutcome.CHANGED,
            recommendOutcome(entryAvailable = true, recommended = GoodCategory.HEALING, final = GoodCategory.FLEX)
        )
    }

    @Test
    fun manual_whenAvailableButNoRecommendation() {
        assertEquals(
            RecommendOutcome.MANUAL,
            recommendOutcome(entryAvailable = true, recommended = null, final = GoodCategory.FLEX)
        )
    }

    @Test
    fun none_whenUnavailableAtEntryAndNoRecommendation() {
        assertEquals(
            RecommendOutcome.NONE,
            recommendOutcome(entryAvailable = false, recommended = null, final = GoodCategory.FLEX)
        )
    }

    @Test
    fun recommendationAfterDownloadDuringScreen_followsRecommendRules() {
        assertEquals(
            RecommendOutcome.CHANGED,
            recommendOutcome(entryAvailable = false, recommended = GoodCategory.HEALING, final = GoodCategory.FLEX)
        )
    }
}
