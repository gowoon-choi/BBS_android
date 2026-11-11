package com.gowoon.record.recommend

import com.gowoon.model.ondevice.CategoryRecommendResult
import com.gowoon.model.ondevice.InferenceMetrics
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
    private var debounceJob: Job? = null
    private var inferenceJob: Job? = null

    fun onMemoChanged(type: ConsumptionType, text: String) {
        debounceJob?.cancel()
        if (!canInfer(text)) return
        debounceJob = scope.launch {
            delay(DEBOUNCE_MILLIS)
            infer(type, text)
        }
    }

    fun onKeyboardClosed(type: ConsumptionType, text: String) {
        debounceJob?.cancel()
        if (!canInfer(text)) return
        infer(type, text)
    }

    /** 추천을 쓸 수 없다가 쓸 수 있게 되면(예: 다운로드 완료) 이미 작성한 내용으로 바로 추론한다. */
    fun updateEnabled(enabled: Boolean, type: ConsumptionType, text: String) {
        val becameEnabled = !this.enabled && enabled
        this.enabled = enabled
        if (becameEnabled) onKeyboardClosed(type, text)
    }

    fun onManualSelected() {
        finished = true
        debounceJob?.cancel()
        inferenceJob?.cancel()
    }

    private fun canInfer(text: String): Boolean =
        enabled && !finished && text.trim().length >= MIN_MEMO_LENGTH && inferenceJob?.isActive != true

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

                is CategoryRecommendResult.Failure -> onFailed(latency, result.reason, result.metrics)
            }
        }
    }

    companion object {
        const val MIN_MEMO_LENGTH = 10
        const val DEBOUNCE_MILLIS = 1_000L
    }
}
