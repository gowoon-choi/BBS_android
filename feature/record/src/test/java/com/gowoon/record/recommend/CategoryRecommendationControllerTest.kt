package com.gowoon.record.recommend

import com.gowoon.model.ondevice.CategoryRecommendResult
import com.gowoon.model.ondevice.RetryPolicy
import com.gowoon.model.record.Category
import com.gowoon.model.record.ConsumptionType
import com.gowoon.model.record.GoodCategory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryRecommendationControllerTest {
    private val type = ConsumptionType.GOOD
    // 갱신 기준 길이(REFINE_MEMO_LENGTH) 이상이라 첫 추천으로 끝나는 메모
    private val longText = "퇴근하고 반신욕 했더니 몸이 정말 개운했다"
    // 최소 길이 이상, 갱신 기준 길이 미만이라 첫 추천 뒤 갱신 대상인 메모
    private val shortText = "퇴근하고 반신욕 했다"

    private class Recorder {
        val requests = mutableListOf<String>()
        val recommended = mutableListOf<Category>()
        var failed = 0
        val failReasons = mutableListOf<String>()
        val stages = mutableListOf<RecommendStage>()
        val failStages = mutableListOf<RecommendStage>()
        var result: Category? = GoodCategory.HEALING
        var retry: RetryPolicy = RetryPolicy.NEXT_TRIGGER
        var gate: CompletableDeferred<Unit>? = null
    }

    private fun TestScope.controller(recorder: Recorder, enabled: Boolean = true) =
        CategoryRecommendationController(
            scope = backgroundScope,
            recommend = { _, text ->
                recorder.requests += text
                recorder.gate?.await()
                recorder.result?.let { CategoryRecommendResult.Success(it) }
                    ?: CategoryRecommendResult.Failure(CategoryRecommendResult.Failure.PARSE_FAIL, retry = recorder.retry)
            },
            now = { testScheduler.currentTime },
            onRecommended = { category, _, _, stage ->
                recorder.recommended += category
                recorder.stages += stage
            },
            onFailed = { _, reason, _, stage ->
                recorder.failed++
                recorder.failReasons += reason
                recorder.failStages += stage
            }
        ).also { it.enabled = enabled }

    private fun TestScope.waitDebounce() {
        advanceTimeBy(CategoryRecommendationController.DEBOUNCE_MILLIS + 1)
        runCurrent()
    }

    @Test
    fun belowMinLength_doesNotInfer() = runTest {
        val recorder = Recorder()
        val controller = controller(recorder)
        controller.onMemoChanged(type, "가".repeat(CategoryRecommendationController.MIN_MEMO_LENGTH - 1))
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(0, recorder.requests.size)
    }

    @Test
    fun debounce_infersOnceAfterPause() = runTest {
        val recorder = Recorder()
        val controller = controller(recorder)
        controller.onMemoChanged(type, "가".repeat(10))
        advanceTimeBy(500)
        controller.onMemoChanged(type, "가".repeat(11))
        waitDebounce()
        assertEquals(listOf("가".repeat(11)), recorder.requests)
        assertEquals(listOf<Category>(GoodCategory.HEALING), recorder.recommended)
    }

    @Test
    fun keyboardClosed_infersImmediately() = runTest {
        val recorder = Recorder()
        val controller = controller(recorder)
        controller.onKeyboardClosed(type, longText)
        runCurrent()
        assertEquals(listOf(longText), recorder.requests)
    }

    @Test
    fun noReinference_afterSuccess() = runTest {
        val recorder = Recorder()
        val controller = controller(recorder)
        controller.onKeyboardClosed(type, longText)
        runCurrent()
        controller.onMemoChanged(type, "")
        controller.onMemoChanged(type, "$longText 다시 씀")
        waitDebounce()
        controller.onKeyboardClosed(type, "$longText 다시 씀")
        runCurrent()
        assertEquals(1, recorder.requests.size)
    }

    @Test
    fun inferenceCount_countsEveryInferenceIncludingRetries() = runTest {
        val recorder = Recorder().apply { result = null }
        val controller = controller(recorder)
        assertEquals(0, controller.inferenceCount)

        controller.onKeyboardClosed(type, longText)
        runCurrent()
        recorder.result = GoodCategory.HEALING
        controller.onKeyboardClosed(type, longText)
        runCurrent()
        // 성공 후에는 추론하지 않으므로 늘지 않는다.
        controller.onKeyboardClosed(type, "$longText 다시 씀")
        runCurrent()

        assertEquals(2, controller.inferenceCount)
    }

    @Test
    fun retryOnTextChange_skipsSameTextAndRetriesChangedText() = runTest {
        val recorder = Recorder().apply { result = null; retry = RetryPolicy.ON_TEXT_CHANGE }
        val controller = controller(recorder)
        controller.onKeyboardClosed(type, longText)
        runCurrent()

        // 같은 메모로는 같은 결과가 나오므로 다시 추론하지 않는다(앞뒤 공백 차이도 같은 메모).
        controller.onKeyboardClosed(type, "$longText ")
        runCurrent()
        assertEquals(1, recorder.requests.size)

        recorder.result = GoodCategory.HEALING
        controller.onKeyboardClosed(type, "$longText 다시 씀")
        runCurrent()
        assertEquals(listOf(longText, "$longText 다시 씀"), recorder.requests)
        assertEquals(listOf<Category>(GoodCategory.HEALING), recorder.recommended)
    }

    @Test
    fun retryStop_stopsFurtherInference() = runTest {
        val recorder = Recorder().apply { result = null; retry = RetryPolicy.STOP }
        val controller = controller(recorder)
        controller.onKeyboardClosed(type, longText)
        runCurrent()

        controller.onMemoChanged(type, "$longText 다시 씀")
        waitDebounce()
        controller.onKeyboardClosed(type, "$longText 또 씀")
        runCurrent()

        assertEquals(1, recorder.requests.size)
    }

    @Test
    fun retryStop_resumesWhenRecommendationBecomesAvailableAgain() = runTest {
        val recorder = Recorder().apply { result = null; retry = RetryPolicy.STOP }
        val controller = controller(recorder)
        controller.onKeyboardClosed(type, longText)
        runCurrent()

        // 상태 재확인으로 쓸 수 없게 됐다가(예: 모델 삭제) 다시 쓸 수 있게 되면 추론을 재개한다.
        recorder.result = GoodCategory.HEALING
        controller.updateEnabled(enabled = false, type = type, text = longText)
        controller.updateEnabled(enabled = true, type = type, text = longText)
        runCurrent()

        assertEquals(2, recorder.requests.size)
        assertEquals(listOf<Category>(GoodCategory.HEALING), recorder.recommended)
    }

    @Test
    fun stop_cancelsPendingDebounceAndInfersOnStart() = runTest {
        val recorder = Recorder()
        val controller = controller(recorder)
        controller.onMemoChanged(type, longText)
        advanceTimeBy(500)
        // debounce가 background에서 끝나면 AICore가 BACKGROUND_USE_BLOCKED로 거절하므로 미룬다.
        controller.onStop()
        waitDebounce()
        assertEquals(0, recorder.requests.size)

        controller.onStart(type, longText)
        runCurrent()
        assertEquals(listOf(longText), recorder.requests)
    }

    @Test
    fun start_withoutPendingTrigger_doesNotInfer() = runTest {
        val recorder = Recorder()
        val controller = controller(recorder)
        controller.onStop()
        controller.onStart(type, longText)
        runCurrent()
        assertEquals(0, recorder.requests.size)
    }

    @Test
    fun triggerWhileStopped_isDeferredToStart() = runTest {
        val recorder = Recorder()
        val controller = controller(recorder)
        controller.onStop()
        // 일부 기기는 홈으로 나갈 때 키보드가 닫히며 트리거가 온다.
        controller.onKeyboardClosed(type, longText)
        runCurrent()
        assertEquals(0, recorder.requests.size)

        controller.onStart(type, "$longText 이어서")
        runCurrent()
        assertEquals(listOf("$longText 이어서"), recorder.requests)
    }

    @Test
    fun stop_keepsInFlightInference() = runTest {
        val recorder = Recorder().apply { gate = CompletableDeferred() }
        val controller = controller(recorder)
        controller.onKeyboardClosed(type, longText)
        runCurrent()
        // 이미 받아들여진 요청은 background로 가도 AICore가 끝까지 처리한다.
        controller.onStop()
        recorder.gate?.complete(Unit)
        runCurrent()
        assertEquals(listOf<Category>(GoodCategory.HEALING), recorder.recommended)
    }

    @Test
    fun retryOnForeground_infersAgainOnStart() = runTest {
        val recorder = Recorder().apply { result = null; retry = RetryPolicy.ON_FOREGROUND }
        val controller = controller(recorder)
        controller.onKeyboardClosed(type, longText)
        runCurrent()
        controller.onStop()

        recorder.result = GoodCategory.HEALING
        controller.onStart(type, longText)
        runCurrent()
        assertEquals(listOf(longText, longText), recorder.requests)
        assertEquals(listOf<Category>(GoodCategory.HEALING), recorder.recommended)
    }

    @Test
    fun failure_allowsRetryOnNextTrigger() = runTest {
        val recorder = Recorder().apply { result = null }
        val controller = controller(recorder)
        controller.onKeyboardClosed(type, longText)
        runCurrent()
        assertEquals(1, recorder.failed)
        assertEquals(listOf(CategoryRecommendResult.Failure.PARSE_FAIL), recorder.failReasons)
        recorder.result = GoodCategory.HEALING
        controller.onKeyboardClosed(type, longText)
        runCurrent()
        assertEquals(2, recorder.requests.size)
        assertEquals(listOf<Category>(GoodCategory.HEALING), recorder.recommended)
    }

    @Test
    fun manualSelect_beforeInference_disables() = runTest {
        val recorder = Recorder()
        val controller = controller(recorder)
        controller.onMemoChanged(type, longText)
        controller.onManualSelected()
        waitDebounce()
        controller.onKeyboardClosed(type, longText)
        runCurrent()
        assertEquals(0, recorder.requests.size)
    }

    @Test
    fun lateResultAfterManualSelect_isIgnored() = runTest {
        val recorder = Recorder().apply { gate = CompletableDeferred() }
        val controller = controller(recorder)
        controller.onKeyboardClosed(type, longText)
        runCurrent()
        assertEquals(1, recorder.requests.size)
        controller.onManualSelected()
        recorder.gate?.complete(Unit)
        runCurrent()
        assertTrue(recorder.recommended.isEmpty())
    }

    @Test
    fun disabled_doesNothing() = runTest {
        val recorder = Recorder()
        val controller = controller(recorder, enabled = false)
        controller.onMemoChanged(type, longText)
        waitDebounce()
        controller.onKeyboardClosed(type, longText)
        runCurrent()
        assertEquals(0, recorder.requests.size)
    }

    @Test
    fun modeBecomesAvailable_enablesTrigger() = runTest {
        val recorder = Recorder()
        val controller = controller(recorder, enabled = false)
        controller.onMemoChanged(type, longText)
        waitDebounce()
        controller.enabled = true
        controller.onKeyboardClosed(type, longText)
        runCurrent()
        assertEquals(1, recorder.requests.size)
    }

    @Test
    fun becomingEnabled_infersImmediatelyWithCurrentMemo() = runTest {
        val recorder = Recorder()
        val controller = controller(recorder, enabled = false)
        controller.onMemoChanged(type, longText)
        waitDebounce()
        controller.updateEnabled(true, type, longText)
        runCurrent()
        assertEquals(listOf(longText), recorder.requests)
        controller.updateEnabled(true, type, longText)
        runCurrent()
        assertEquals(1, recorder.requests.size)
    }

    @Test
    fun lengthPreconditions() {
        assertTrue(longText.length >= CategoryRecommendationController.REFINE_MEMO_LENGTH)
        assertTrue(shortText.length >= CategoryRecommendationController.MIN_MEMO_LENGTH)
        assertTrue(shortText.length < CategoryRecommendationController.REFINE_MEMO_LENGTH)
    }

    @Test
    fun shortFirstRecommendation_refinesOnceAtRefineLength() = runTest {
        val recorder = Recorder()
        val controller = controller(recorder)
        controller.onKeyboardClosed(type, shortText)
        runCurrent()

        // 갱신 기준 길이 전에는 다시 추론하지 않는다.
        val belowRefine = shortText.padEnd(CategoryRecommendationController.REFINE_MEMO_LENGTH - 1, '가')
        controller.onMemoChanged(type, belowRefine)
        waitDebounce()
        assertEquals(listOf(shortText), recorder.requests)

        recorder.result = GoodCategory.ENERGY
        val atRefine = shortText.padEnd(CategoryRecommendationController.REFINE_MEMO_LENGTH, '가')
        controller.onMemoChanged(type, atRefine)
        waitDebounce()
        assertEquals(listOf(shortText, atRefine), recorder.requests)
        assertEquals(listOf<Category>(GoodCategory.HEALING, GoodCategory.ENERGY), recorder.recommended)
        assertEquals(listOf(RecommendStage.FIRST, RecommendStage.REFINE), recorder.stages)

        // 갱신은 한 번만 한다.
        controller.onKeyboardClosed(type, "$atRefine 이어서 더 씀")
        runCurrent()
        assertEquals(2, recorder.requests.size)
    }

    @Test
    fun longFirstRecommendation_doesNotRefine() = runTest {
        val recorder = Recorder()
        val controller = controller(recorder)
        controller.onKeyboardClosed(type, longText)
        runCurrent()
        controller.onKeyboardClosed(type, "$longText 이어서 더 씀")
        runCurrent()
        assertEquals(listOf(longText), recorder.requests)
        assertEquals(listOf(RecommendStage.FIRST), recorder.stages)
    }

    @Test
    fun failureBeforeFirstRecommendation_staysFirstStage() = runTest {
        val recorder = Recorder().apply { result = null }
        val controller = controller(recorder)
        controller.onKeyboardClosed(type, shortText)
        runCurrent()
        recorder.result = GoodCategory.HEALING
        controller.onKeyboardClosed(type, shortText)
        runCurrent()
        assertEquals(listOf(RecommendStage.FIRST), recorder.failStages)
        assertEquals(listOf(RecommendStage.FIRST), recorder.stages)
    }

    @Test
    fun refineFailure_retriesOnNextTrigger() = runTest {
        val recorder = Recorder()
        val controller = controller(recorder)
        controller.onKeyboardClosed(type, shortText)
        runCurrent()

        recorder.result = null
        controller.onKeyboardClosed(type, longText)
        runCurrent()
        assertEquals(listOf(RecommendStage.REFINE), recorder.failStages)

        recorder.result = GoodCategory.ENERGY
        controller.onKeyboardClosed(type, longText)
        runCurrent()
        assertEquals(listOf(shortText, longText, longText), recorder.requests)
        assertEquals(listOf(RecommendStage.FIRST, RecommendStage.REFINE), recorder.stages)
    }

    @Test
    fun manualSelect_afterFirstRecommendation_blocksRefine() = runTest {
        val recorder = Recorder()
        val controller = controller(recorder)
        controller.onKeyboardClosed(type, shortText)
        runCurrent()
        controller.onManualSelected()
        controller.onKeyboardClosed(type, longText)
        runCurrent()
        assertEquals(listOf(shortText), recorder.requests)
    }
}
