package com.gowoon.home

import com.gowoon.model.ondevice.AiRecommendMode
import org.junit.Assert.assertEquals
import org.junit.Test

class HomePopupPriorityTest {
    @Test
    fun starBottleOpen_beatsAiRecommendGuide() {
        val state = HomeState(
            showBottomSheet = true,
            aiRecommendGuideMode = AiRecommendMode.AVAILABLE
        )
        assertEquals(HomePopup.StarBottleOpen, state.currentPopup)
    }

    @Test
    fun aiRecommendGuide_beatsFortuneGuide() {
        val state = HomeState(
            aiRecommendGuideMode = AiRecommendMode.DOWNLOADABLE,
            showFortuneGuideBottomSheet = true
        )
        assertEquals(HomePopup.AiRecommendGuide, state.currentPopup)
    }

    @Test
    fun aiRecommendGuide_onlyPopup() {
        listOf(AiRecommendMode.AVAILABLE, AiRecommendMode.DOWNLOADABLE, AiRecommendMode.DOWNLOADING).forEach {
            assertEquals(HomePopup.AiRecommendGuide, HomeState(aiRecommendGuideMode = it).currentPopup)
        }
    }

    @Test
    fun aiRecommendGuide_disabledOrNull_fallsThrough() {
        listOf(AiRecommendMode.DISABLED, null).forEach {
            val state = HomeState(aiRecommendGuideMode = it, showFortuneGuideBottomSheet = true)
            assertEquals(HomePopup.FortuneGuide, state.currentPopup)
        }
    }
}
