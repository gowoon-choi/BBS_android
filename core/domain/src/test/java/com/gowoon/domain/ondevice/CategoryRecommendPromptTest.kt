package com.gowoon.domain.ondevice

import com.gowoon.model.record.BadCategory
import com.gowoon.model.record.ConsumptionType
import com.gowoon.model.record.GoodCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryRecommendPromptTest {
    @Test
    fun parse_exactName() {
        assertEquals(GoodCategory.HEALING, CategoryRecommendPrompt.parse(ConsumptionType.GOOD, "HEALING"))
    }

    @Test
    fun parse_trimsCaseAndPunctuation() {
        listOf(" healing\n", "HEALING.", "\"HEALING\"").forEach {
            assertEquals(GoodCategory.HEALING, CategoryRecommendPrompt.parse(ConsumptionType.GOOD, it))
        }
    }

    @Test
    fun parse_rejectsOtherTypeKoreanEmptyDeleted() {
        listOf("GREED", "힐링", "", "NONE").forEach {
            assertNull(CategoryRecommendPrompt.parse(ConsumptionType.GOOD, it))
        }
    }

    @Test
    fun parse_bad() {
        assertEquals(BadCategory.IMPULSE, CategoryRecommendPrompt.parse(ConsumptionType.BAD, "impulse"))
    }

    @Test
    fun build_containsAllActiveCategoriesAndMemo() {
        val good = CategoryRecommendPrompt.build(ConsumptionType.GOOD, "반신욕")
        GoodCategory.entries.filterNot { it.deleted }.forEach { assertTrue(good.contains(it.name)) }
        assertFalse(good.contains("NONE"))
        assertTrue(good.contains("반신욕"))

        val bad = CategoryRecommendPrompt.build(ConsumptionType.BAD, "야식")
        BadCategory.entries.filterNot { it.deleted }.forEach { assertTrue(bad.contains(it.name)) }
        assertFalse(bad.contains("NONE"))
        assertTrue(bad.contains("야식"))
    }
}
