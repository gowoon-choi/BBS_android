package com.gowoon.record.recommend

import com.gowoon.domain.ondevice.resolveAiRecommendMode
import com.gowoon.model.ondevice.AiRecommendMode
import com.gowoon.model.ondevice.OnDeviceAiStatus
import com.gowoon.model.record.GoodCategory
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryRecommendModeTest {
    private val status = MutableStateFlow(OnDeviceAiStatus.CHECKING)
    private val mode = status.map { resolveAiRecommendMode(true, it) }

    @Test
    fun cachedStatus_resolvesWithoutWaiting() = runTest {
        status.value = OnDeviceAiStatus.UNAVAILABLE
        val result = async { awaitEntryRecommendMode(status, mode) }
        runCurrent()
        assertTrue(result.isCompleted)
        assertEquals(AiRecommendMode.DISABLED, result.await())
    }

    @Test
    fun checking_waitsForFirstResult() = runTest {
        val result = async { awaitEntryRecommendMode(status, mode) }
        runCurrent()
        assertTrue(!result.isCompleted)
        status.value = OnDeviceAiStatus.AVAILABLE
        runCurrent()
        assertEquals(AiRecommendMode.AVAILABLE, result.await())
    }

    @Test
    fun checkingTooLong_fallsBackToDisabled() = runTest {
        val result = async { awaitEntryRecommendMode(status, mode) }
        advanceTimeBy(ENTRY_MODE_TIMEOUT_MILLIS + 1)
        runCurrent()
        assertEquals(AiRecommendMode.DISABLED, result.await())
    }

    @Test
    fun entryDecision_keepsSheetOpenedByUser() {
        AiRecommendMode.entries.forEach { mode ->
            assertTrue(
                "mode=$mode",
                shouldShowCategoryDialogOnEntry(mode, isDialogShown = true, category = null)
            )
        }
    }

    @Test
    fun entryDecision_opensSheetOnlyForLegacyFlowWithoutCategory() {
        assertTrue(shouldShowCategoryDialogOnEntry(AiRecommendMode.DISABLED, isDialogShown = false, category = null))
        assertFalse(shouldShowCategoryDialogOnEntry(AiRecommendMode.AVAILABLE, isDialogShown = false, category = null))
        assertFalse(shouldShowCategoryDialogOnEntry(AiRecommendMode.DOWNLOADABLE, isDialogShown = false, category = null))
        assertFalse(
            shouldShowCategoryDialogOnEntry(AiRecommendMode.DISABLED, isDialogShown = false, category = GoodCategory.HEALING)
        )
    }
}
