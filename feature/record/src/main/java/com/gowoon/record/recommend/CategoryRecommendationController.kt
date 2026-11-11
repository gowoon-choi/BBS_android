package com.gowoon.record.recommend

import com.gowoon.model.ondevice.CategoryRecommendResult
import com.gowoon.model.ondevice.InferenceMetrics
import com.gowoon.model.ondevice.RetryPolicy
import com.gowoon.model.record.Category
import com.gowoon.model.record.ConsumptionType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 기록 내용 기반 카테고리 추천 트리거를 관리한다.
 * - 최소 글자 수 이상에서 입력이 멈추거나 키보드가 닫히면 추론한다.
 * - 추천에 성공하거나 사용자가 직접 선택하면 더 이상 추론하지 않는다.
 * - 실패하면 [RetryPolicy]를 따른다: 일시적 실패는 다음 트리거에서, 입력 문제는 메모가 바뀌었을 때만 다시 추론하고,
 *   기능을 쓸 수 없거나 할당량을 넘으면 다시 쓸 수 있게 될 때까지 추론하지 않는다.
 * - background(onStop)에서는 새 추론을 시작하지 않고, 화면에 돌아오면(onStart) 미룬 트리거를 실행한다.
 */
internal class CategoryRecommendationController(
    private val scope: CoroutineScope,
    private val recommend: suspend (ConsumptionType, String) -> CategoryRecommendResult,
    private val now: () -> Long,
    /** [latencyMillis]는 화면에서 요청부터 결과까지의 시간, [metrics]는 repository가 잰 추론 측정값 */
    private val onRecommended: (category: Category, latencyMillis: Long, metrics: InferenceMetrics?) -> Unit,
    private val onFailed: (latencyMillis: Long, reason: String, metrics: InferenceMetrics?) -> Unit,
) {
    var enabled: Boolean = false

    /** 이 화면에서 실행한 추론 횟수(실패 후 재시도 포함). 트리거 정책 분석용 */
    var inferenceCount: Int = 0
        private set

    private var finished = false

    // 실패 정책(RetryPolicy)에 따른 재시도 제한
    private var stopped = false // STOP: 다시 쓸 수 있게 될 때(updateEnabled)까지 추론하지 않음
    private var lastFailedText: String? = null // ON_TEXT_CHANGE: 이 메모로는 다시 추론하지 않음

    // background(onStop ~ onStart) 동안 미룬 트리거
    private var foreground = true
    private var pendingOnStart = false

    private var debounceJob: Job? = null
    private var inferenceJob: Job? = null

    fun onMemoChanged(type: ConsumptionType, text: String) {
        debounceJob?.cancel()
        if (!canInfer(text)) return
        if (deferIfBackground()) return
        debounceJob = scope.launch {
            delay(DEBOUNCE_MILLIS)
            infer(type, text)
        }
    }

    fun onKeyboardClosed(type: ConsumptionType, text: String) {
        debounceJob?.cancel()
        if (!canInfer(text)) return
        if (deferIfBackground()) return
        infer(type, text)
    }

    /** 추천을 쓸 수 없다가 쓸 수 있게 되면(예: 다운로드 완료) 이미 작성한 내용으로 바로 추론한다. */
    fun updateEnabled(enabled: Boolean, type: ConsumptionType, text: String) {
        val becameEnabled = !this.enabled && enabled
        this.enabled = enabled
        if (becameEnabled) {
            stopped = false
            onKeyboardClosed(type, text)
        }
    }

    /**
     * 화면이 background로 가면 대기 중인 debounce를 멈춘다(background 요청은 AICore가 거절한다).
     * 이미 시작된 추론은 AICore가 끝까지 처리하므로 그대로 둔다.
     */
    fun onStop() {
        foreground = false
        if (debounceJob?.isActive == true) {
            debounceJob?.cancel()
            pendingOnStart = true
        }
    }

    /** background에 있는 동안 미룬 트리거가 있으면 현재 메모로 바로 추론한다. */
    fun onStart(type: ConsumptionType, text: String) {
        foreground = true
        if (!pendingOnStart) return
        pendingOnStart = false
        onKeyboardClosed(type, text)
    }

    fun onManualSelected() {
        finished = true
        debounceJob?.cancel()
        inferenceJob?.cancel()
    }

    /** background면 트리거를 화면 복귀(onStart) 때로 미룬다. */
    private fun deferIfBackground(): Boolean {
        if (foreground) return false
        pendingOnStart = true
        return true
    }

    private fun canInfer(text: String): Boolean =
        enabled && !finished && !stopped &&
            text.trim().length >= MIN_MEMO_LENGTH &&
            text.trim() != lastFailedText &&
            inferenceJob?.isActive != true

    private fun infer(type: ConsumptionType, text: String) {
        if (!canInfer(text)) return
        inferenceCount++
        inferenceJob = scope.launch {
            val startedAt = now()
            val result = recommend(type, text)
            val latency = now() - startedAt
            if (finished) return@launch
            when (result) {
                is CategoryRecommendResult.Success -> {
                    finished = true
                    onRecommended(result.category, latency, result.metrics)
                }

                is CategoryRecommendResult.Failure -> {
                    when (result.retry) {
                        RetryPolicy.NEXT_TRIGGER -> Unit
                        RetryPolicy.ON_TEXT_CHANGE -> lastFailedText = text.trim()
                        RetryPolicy.STOP -> stopped = true
                        RetryPolicy.ON_FOREGROUND -> pendingOnStart = true
                    }
                    onFailed(latency, result.reason, result.metrics)
                }
            }
        }
    }

    companion object {
        const val MIN_MEMO_LENGTH = 10
        const val DEBOUNCE_MILLIS = 1_000L
    }
}
