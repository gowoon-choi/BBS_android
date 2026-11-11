package com.gowoon.record

import android.os.Bundle
import android.os.SystemClock
import androidx.compose.foundation.text.input.TextFieldState
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.gowoon.common.base.BaseViewModel
import com.gowoon.common.base.UiEffect
import com.gowoon.common.base.UiEvent
import com.gowoon.common.base.UiState
import com.gowoon.common.util.FirebaseAnalyticsUtil
import com.gowoon.domain.usecase.ondevice.GetAiRecommendModeUseCase
import com.gowoon.domain.usecase.ondevice.GetOnDeviceAiStatusUseCase
import com.gowoon.domain.usecase.ondevice.RecommendCategoryUseCase
import com.gowoon.domain.usecase.ondevice.RefreshOnDeviceAiStatusUseCase
import com.gowoon.domain.usecase.ondevice.StartOnDeviceAiDownloadUseCase
import com.gowoon.domain.usecase.ondevice.WarmUpOnDeviceAiUseCase
import com.gowoon.model.ondevice.AiRecommendMode
import com.gowoon.model.ondevice.InferenceMetrics
import com.gowoon.model.record.Category
import com.gowoon.model.record.Consumption
import com.gowoon.model.record.ConsumptionType
import com.gowoon.model.record.getTitle
import com.gowoon.record.navigation.RecordInputNavigationRoute
import com.gowoon.record.recommend.CategoryRecommendationController
import com.gowoon.record.recommend.RecommendStage
import com.gowoon.record.recommend.awaitEntryRecommendMode
import com.gowoon.record.recommend.recommendOutcome
import com.gowoon.record.recommend.shouldShowCategoryDialogOnEntry
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import javax.inject.Inject

@HiltViewModel
class RecordInputViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val json: Json,
    private val getAiRecommendModeUseCase: GetAiRecommendModeUseCase,
    private val getOnDeviceAiStatusUseCase: GetOnDeviceAiStatusUseCase,
    private val refreshOnDeviceAiStatusUseCase: RefreshOnDeviceAiStatusUseCase,
    private val startOnDeviceAiDownloadUseCase: StartOnDeviceAiDownloadUseCase,
    private val warmUpOnDeviceAiUseCase: WarmUpOnDeviceAiUseCase,
    private val recommendCategoryUseCase: RecommendCategoryUseCase
) : BaseViewModel<RecordInputState, RecordInputEvent, RecordInputEffect>() {
    override fun createInitialState(): RecordInputState = RecordInputState()
    private val type = savedStateHandle.toRoute<RecordInputNavigationRoute>().type
    private val consumption = savedStateHandle.toRoute<RecordInputNavigationRoute>().consumption
    private val screenType = savedStateHandle.toRoute<RecordInputNavigationRoute>().screenType

    // 기록 소요 시간(진입 → 완료) 측정 시작 시점
    private val enteredAt = SystemClock.elapsedRealtime()

    private val recommendationController = CategoryRecommendationController(
        scope = viewModelScope,
        recommend = { type, memo -> recommendCategoryUseCase(type, memo) },
        now = System::currentTimeMillis,
        onRecommended = ::applyRecommendation,
        onFailed = { latency, reason, metrics, stage ->
            sendRecommendEvent(result = "fail", latency = latency, metrics = metrics, stage = stage, failReason = reason)
        }
    )

    init {
        initialState()
        if (consumption == null) {
            observeRecommendMode()
            logDownloadNoticeShown()
        }
    }

    override fun handleEvent(event: RecordInputEvent) {
        when (event) {
            is RecordInputEvent.OnChangeCategory -> {
                recommendationController.onManualSelected()
                setState(currentState.copy(category = event.category))
            }

            is RecordInputEvent.OnMemoChanged -> {
                recommendationController.onMemoChanged(currentState.type, event.text)
            }

            is RecordInputEvent.OnKeyboardClosed -> {
                recommendationController.onKeyboardClosed(
                    currentState.type,
                    currentState.memo.text.toString()
                )
            }

            is RecordInputEvent.OnScreenStopped -> recommendationController.onStop()

            is RecordInputEvent.OnScreenStarted -> {
                recommendationController.onStart(currentState.type, currentState.memo.text.toString())
            }

            is RecordInputEvent.OnClickDownload -> {
                FirebaseAnalyticsUtil.sendEvent(
                    trigger = FirebaseAnalyticsUtil.EventTrigger.CLICK,
                    eventName = "record_ai_download_button",
                    GA4GetRecordType()
                )
                startOnDeviceAiDownloadUseCase()
            }

            is RecordInputEvent.ShowCategoryDialog -> {
                setState(currentState.copy(showCategoryDialog = event.show))
            }

            is RecordInputEvent.ShowExitWaringBottomSheet -> {
                setState(currentState.copy(showExitWarningBottomSheet = event.show))
            }
        }
    }

    private fun initialState() {
        consumption?.let {
            val consumption = json.decodeFromString<Consumption>(it)
            setState(
                currentState.copy(
                    originalContent = consumption,
                    showCategoryDialog = false,
                    type = consumption.type,
                    category = consumption.category,
                    memo = TextFieldState(consumption.description)
                )
            )
        } ?: run {
            // 카테고리 선택 바텀시트는 추천 가능 여부를 확인한 뒤 결정한다.
            type?.let {
                setState(currentState.copy(type = it))
            }
        }
    }

    private fun observeRecommendMode() {
        // 상태 재확인은 진입을 막지 않도록 병렬로 진행한다.
        viewModelScope.launch { refreshOnDeviceAiStatusUseCase() }
        viewModelScope.launch {
            val entryMode = awaitEntryRecommendMode(
                status = getOnDeviceAiStatusUseCase(),
                mode = getAiRecommendModeUseCase()
            )
            setState(
                currentState.copy(
                    recommendMode = entryMode,
                    showCategoryDialog = shouldShowCategoryDialogOnEntry(
                        entryMode = entryMode,
                        isDialogShown = currentState.showCategoryDialog,
                        category = currentState.category
                    ),
                    entryMode = entryMode
                )
            )
            if (entryMode == AiRecommendMode.AVAILABLE) launch { warmUpOnDeviceAiUseCase() }
            getAiRecommendModeUseCase().collect { mode ->
                recommendationController.updateEnabled(
                    enabled = mode == AiRecommendMode.AVAILABLE,
                    type = currentState.type,
                    text = currentState.memo.text.toString()
                )
                setState(currentState.copy(recommendMode = mode))
            }
        }
    }

    // 다운로드 퍼널(배너 노출 → 버튼 클릭 → 완료)의 분모. 화면당 처음 노출됐을 때 한 번만 남긴다.
    private fun logDownloadNoticeShown() {
        viewModelScope.launch {
            val shown = uiState.first { it.showDownloadNotice }
            FirebaseAnalyticsUtil.sendEvent(
                trigger = FirebaseAnalyticsUtil.EventTrigger.VIEW,
                eventName = "record_ai_download_notice",
                GA4GetRecordType(),
                Pair("mode", shown.recommendMode.name.lowercase())
            )
        }
    }

    private fun applyRecommendation(category: Category, latency: Long, metrics: InferenceMetrics?, stage: RecommendStage) {
        // 갱신 추천이 첫 추천과 달라졌는지. 갱신이 실제로 쓸모 있는지 보기 위한 값
        val changed = if (stage == RecommendStage.REFINE) category != currentState.recommendedCategory else null
        sendRecommendEvent(
            result = "success", latency = latency, metrics = metrics, stage = stage, category = category, changed = changed
        )
        // 사용자가 고른 카테고리는 덮어쓰지 않는다. 추천으로 채운 값은 갱신 추천으로 바꾼다.
        if (currentState.category != null && currentState.category != currentState.recommendedCategory) return
        setState(currentState.copy(category = category, recommendedCategory = category))
    }

    private fun sendRecommendEvent(
        result: String,
        latency: Long,
        metrics: InferenceMetrics?,
        stage: RecommendStage,
        category: Category? = null,
        changed: Boolean? = null,
        failReason: String? = null
    ) {
        // 시간 값은 GA 맞춤 측정항목(평균 등)으로 집계할 수 있도록 Long으로 보낸다.
        // 나머지는 측정기준으로 쓰는 값이라 문자열로 보낸다.
        val params = Bundle().apply {
            GA4GetRecordType().let { putString(it.first, it.second) }
            putString("result", result)
            putString("stage", stage.value)
            changed?.let { putString("changed", it.toString()) }
            putLong("latency_ms", latency)
            category?.let { putString("category", it.getTitle(currentState.type)) }
            failReason?.let { putString("fail_reason", it) }
            // 지연을 모델/cold·warm/prefix 조건별로 나눠 보기 위한 값
            metrics?.let {
                putString("model_name", it.modelName ?: "unknown")
                putLong("inference_ms", it.inferenceMillis)
                putString("call_index", it.callIndex.toString())
                putString("warmed_up", it.warmedUp.toString())
                putString("prefix_mode", it.prefixMode.value)
            }
        }
        FirebaseAnalyticsUtil.sendEvent(
            trigger = FirebaseAnalyticsUtil.EventTrigger.VIEW,
            eventName = "record_ai_recommend",
            params = params
        )
    }

    // 새로 작성시에는 작성된 내용이 있는지, 수정시에는 변경되었는지
    fun changedRecord(): Boolean {
        with(currentState) {
            return if (originalContent == null) {
                // 새로 작성
                !(category == null && memo.text.isEmpty())
            } else {
                // 수정
                !(originalContent.category == category && originalContent.description == memo.text)
            }
        }
    }

    fun showToast(message: String) {
        setEffect(RecordInputEffect.ShowToast(message))
    }

    fun GA4GetScreenType() = screenType
    fun GA4GetRecordType() =
        Pair(currentState.type.name.lowercase(), currentState.type.name.lowercase())

    fun GA4GetCategory(): Pair<String, String>? = currentState.category?.let {
        Pair("category", it.getTitle(currentState.type))
    }

    fun GA4GetRecord(): Pair<String, String> = Pair("record", currentState.memo.text.toString())

    // 기록 소요 시간과 추론 횟수. 추천 여부(recommend_outcome)별로 비교한다. 수정 모드는 제외한다.
    fun GA4GetRecommendNumbers(): List<Pair<String, Long>> {
        if (consumption != null) return emptyList()
        return listOf(
            Pair("record_duration_ms", SystemClock.elapsedRealtime() - enteredAt),
            Pair("inference_count", recommendationController.inferenceCount.toLong())
        )
    }

    // 추천 수락률 측정용. 수정 모드는 추천 대상이 아니므로 제외한다.
    fun GA4GetRecommendParams(): List<Pair<String, String>> {
        if (consumption != null) return emptyList()
        val final = currentState.category ?: return emptyList()
        val recommended = currentState.recommendedCategory
        return listOfNotNull(
            Pair(
                "recommend_outcome",
                recommendOutcome(currentState.entryRecommendAvailable, recommended, final).value
            ),
            recommended?.let { Pair("recommended_category", it.getTitle(currentState.type)) },
            Pair("final_category", final.getTitle(currentState.type))
        )
    }

}

data class RecordInputState(
    val originalContent: Consumption? = null,
    val showCategoryDialog: Boolean = false,
    val type: ConsumptionType = ConsumptionType.GOOD,
    val category: Category? = null,
    val memo: TextFieldState = TextFieldState(),
    val showExitWarningBottomSheet: Boolean = false,
    val recommendMode: AiRecommendMode = AiRecommendMode.DISABLED,
    val recommendedCategory: Category? = null,
    // 진입 시점에 정한 추천 모드. null이면 아직 결정 전이다.
    val entryMode: AiRecommendMode? = null
) : UiState {
    val entryModeResolved: Boolean
        get() = entryMode != null

    // 추천 수락률(GA)에서 manual/none 구분용. 화면에 있는 동안 바뀌는 recommendMode와 달리 진입 시점 값이다.
    val entryRecommendAvailable: Boolean
        get() = entryMode == AiRecommendMode.AVAILABLE

    val showAiBadge: Boolean
        get() = recommendedCategory != null && category == recommendedCategory

    val showDownloadNotice: Boolean
        get() = originalContent == null && category == null &&
                (recommendMode == AiRecommendMode.DOWNLOADABLE || recommendMode == AiRecommendMode.DOWNLOADING)
}

sealed interface RecordInputEvent : UiEvent {
    data class OnChangeCategory(val category: Category) : RecordInputEvent
    data class ShowCategoryDialog(val show: Boolean) : RecordInputEvent
    data class ShowExitWaringBottomSheet(val show: Boolean) : RecordInputEvent
    data class OnMemoChanged(val text: String) : RecordInputEvent
    data object OnKeyboardClosed : RecordInputEvent
    data object OnScreenStarted : RecordInputEvent
    data object OnScreenStopped : RecordInputEvent
    data object OnClickDownload : RecordInputEvent
}

sealed interface RecordInputEffect : UiEffect {
    data class ShowToast(val message: String) : RecordInputEffect
}