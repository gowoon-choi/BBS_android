package com.gowoon.home

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.gowoon.common.base.BaseViewModel
import com.gowoon.common.base.UiEffect
import com.gowoon.common.base.UiEvent
import com.gowoon.common.base.UiState
import com.gowoon.common.util.FirebaseAnalyticsUtil
import com.gowoon.common.util.NotificationConstants
import com.gowoon.domain.common.Result
import com.gowoon.domain.usecase.config.HideStarBottleOpenSheetUseCase
import com.gowoon.domain.usecase.config.HideFortuneGuideBottomSheetUseCase
import com.gowoon.domain.usecase.config.HideYesterdayTooltipUseCase
import com.gowoon.domain.usecase.config.ShowFortuneGuideBottomSheetUseCase
import com.gowoon.domain.usecase.config.ShowStarBottleOpenSheetUseCase
import com.gowoon.domain.usecase.config.ShowYesterdayTooltipUseCase
import com.gowoon.domain.usecase.fortune.ReadFortuneUseCase
import com.gowoon.domain.usecase.ondevice.GetAiRecommendModeUseCase
import com.gowoon.domain.usecase.ondevice.HideAiRecommendGuideUseCase
import com.gowoon.domain.usecase.ondevice.RefreshOnDeviceAiStatusUseCase
import com.gowoon.domain.usecase.ondevice.ShowAiRecommendGuideUseCase
import com.gowoon.domain.usecase.ondevice.StartOnDeviceAiDownloadUseCase
import com.gowoon.domain.usecase.fortune.ShowFortuneUseCase
import com.gowoon.domain.usecase.record.GetRecordListUseCase
import com.gowoon.domain.usecase.reward.GetRewardReceivedTooltipStateUseCase
import com.gowoon.domain.usecase.reward.HideRewardReceivedTooltipUseCase
import com.gowoon.domain.usecase.reward.ShowRewardReceivedTooltipUseCase
import com.gowoon.domain.usecase.user.GetUserNicknameUseCase
import com.gowoon.home.navigation.HomeNavigationRoute
import com.gowoon.model.common.BBSState
import com.gowoon.model.fortune.Fortune
import com.gowoon.model.ondevice.AiRecommendMode
import com.gowoon.model.record.Record
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.aakira.napier.Napier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val getUserNicknameUseCase: GetUserNicknameUseCase,
    private val getRecordListUseCase: GetRecordListUseCase,
    private val showYesterdayTooltipUseCase: ShowYesterdayTooltipUseCase,
    private val hideYesterdayTooltipUseCase: HideYesterdayTooltipUseCase,
    private val showStarBottleOpenSheetUseCase: ShowStarBottleOpenSheetUseCase,
    private val hideStarBottleOpenSheetUseCase: HideStarBottleOpenSheetUseCase,
    private val getRewardReceivedTooltipStateUseCase: GetRewardReceivedTooltipStateUseCase,
    private val hideRewardReceivedTooltipUseCase: HideRewardReceivedTooltipUseCase,
    private val showRewardReceivedTooltipUseCase: ShowRewardReceivedTooltipUseCase,
    private val showFortuneGuideBottomSheetUseCase: ShowFortuneGuideBottomSheetUseCase,
    private val hideFortuneGuideBottomSheetUseCase: HideFortuneGuideBottomSheetUseCase,
    private val showFortuneUseCase: ShowFortuneUseCase,
    private val readFortuneUseCase: ReadFortuneUseCase,
    private val refreshOnDeviceAiStatusUseCase: RefreshOnDeviceAiStatusUseCase,
    private val getAiRecommendModeUseCase: GetAiRecommendModeUseCase,
    private val showAiRecommendGuideUseCase: ShowAiRecommendGuideUseCase,
    private val hideAiRecommendGuideUseCase: HideAiRecommendGuideUseCase,
    private val startOnDeviceAiDownloadUseCase: StartOnDeviceAiDownloadUseCase
//    private val getBgmStateUseCase: GetBgmStateUseCase
) : BaseViewModel<HomeState, HomeEvent, HomeEffect>() {
    private val _referrer =
        MutableStateFlow(Pair(false, savedStateHandle.toRoute<HomeNavigationRoute>().referrer))
    val referrer = _referrer.asStateFlow()

    private val _fcmType =
        MutableStateFlow(Pair(false, savedStateHandle.toRoute<HomeNavigationRoute>().fcmType))
    val fcmType = _fcmType.asStateFlow()

    private val isTodayExpenseExistFromRoute =
        savedStateHandle.toRoute<HomeNavigationRoute>().isTodayExpenseExist

    // AI 추천 안내는 한 번 노출이 결정되면 닫힐 때까지 그 상태(버튼 구성)를 유지한다.
    private var aiRecommendGuideHandled = false

    override fun createInitialState(): HomeState {
        return HomeState()
    }

    init {
        initialState()
    }

    override fun handleEvent(event: HomeEvent) {
        when (event) {
            is HomeEvent.HideTooltip -> {
                hideTooltip()
            }

            is HomeEvent.OnAddRecord -> {
                setState(
                    currentState.copy(
                        newRecord = event.newRecord,
                        recordAdded = event.recordAdded
                    )
                )
                setEffect(HomeEffect.RefreshTrigger)
            }

            is HomeEvent.HideBottomSheet -> {
                hideSheet()
            }

            is HomeEvent.HideFortuneGuideBottomSheet -> {
                hideFortuneGuideSheet()
            }

            is HomeEvent.OnAiRecommendGuideShown -> {
                hideAiRecommendGuide()
            }

            is HomeEvent.HideAiRecommendGuide -> {
                // 시트가 다 펼쳐지기 전에 닫히면 onExpanded가 불리지 않으므로 닫을 때도 다시 안 보기를 저장한다.
                hideAiRecommendGuide()
                aiRecommendGuideHandled = true
                setState(currentState.copy(aiRecommendGuideMode = null))
                if (event.startDownload) {
                    startOnDeviceAiDownloadUseCase()
                    event.toastMessage?.let { setEffect(HomeEffect.ShowToast(it)) }
                }
            }

            is HomeEvent.UpdateRewardTooltipState -> {
                updateRewardTooltip(event.state)
            }

            is HomeEvent.UpdateDecorationState -> {
                setState(currentState.copy(storedState = event.changed))
                setEffect(HomeEffect.ShowToast(event.message))
            }

            is HomeEvent.HideFortuneDialog -> {
                setState(currentState.copy(showFortuneDialog = false))
                if (event.toastMessage.isNotEmpty()) {
                    setEffect(HomeEffect.ShowFortuneToast(event.toastMessage))
                }
            }
        }
    }

    private fun initialState() {
        setState(
            currentState.copy(
                isTodayExpenseExist = when (isTodayExpenseExistFromRoute) {
                    "Y" -> true
                    "N" -> false
                    else -> null
                }
            )
        )
        viewModelScope.launch {
            getUserNicknameUseCase().stateIn(this).collect {
                when (val result = it) {
                    is Result.Success -> {
                        result.data?.let { nickname ->
                            setState(currentState.copy(nickname = nickname))
                        }
                    }

                    is Result.Error -> {
                        // TODO error handling
                    }
                }
            }
        }
        viewModelScope.launch {
            uiEffect.filter { it is HomeEffect.RefreshTrigger }
                .flatMapLatest { getRecordListUseCase(currentState.year, currentState.month) }
                .stateIn(this).collect {
                    when (val result = it) {
                        is Result.Success -> {
                            Napier.d("gowoon success $result")
                            setState(
                                currentState.copy(
                                    bbsState = result.data,
                                    hasToday = hasRecordOfDay(result.data.records, LocalDate.now()),
                                    hasYesterday = hasRecordOfDay(
                                        result.data.records,
                                        LocalDate.now().minusDays(1)
                                    )
                                )
                            )
                        }

                        is Result.Error -> {
                            // TODO error handling
                            Napier.d("gowoon error $result")
                        }
                    }

                }
        }.also { setEffect(HomeEffect.RefreshTrigger) }
        viewModelScope.launch {
            showYesterdayTooltipUseCase().collect {
                when (it) {
                    is Result.Success -> {
                        setState(currentState.copy(showTooltip = it.data))
                    }

                    is Result.Error -> {
                        // TODO error handling
                    }
                }
            }
        }
        viewModelScope.launch {
            showStarBottleOpenSheetUseCase().stateIn(this).collect {
                when (it) {
                    is Result.Success -> {
                        setState(currentState.copy(showBottomSheet = it.data))
                    }

                    is Result.Error -> {
                        // TODO error handling
                    }
                }
            }
        }
        viewModelScope.launch {
            getRewardReceivedTooltipStateUseCase().stateIn(this).collect {
                when (it) {
                    is Result.Success -> {
                        setState(currentState.copy(showRewardTooltip = it.data))
                    }

                    is Result.Error -> {
                        // TODO error handling
                    }
                }
            }
        }
        viewModelScope.launch {
            showFortuneGuideBottomSheetUseCase().stateIn(this).collect {
                when (it) {
                    is Result.Success -> {
                        setState(currentState.copy(showFortuneGuideBottomSheet = it.data))
                    }

                    is Result.Error -> {
                        // TODO error handling
                    }
                }
            }
        }
        viewModelScope.launch {
            refreshOnDeviceAiStatusUseCase()
            combine(showAiRecommendGuideUseCase(), getAiRecommendModeUseCase()) { show, mode ->
                if ((show as? Result.Success)?.data == true && mode != AiRecommendMode.DISABLED) mode else null
            }.collect { mode ->
                if (aiRecommendGuideHandled || currentState.aiRecommendGuideMode != null) return@collect
                mode?.let { setState(currentState.copy(aiRecommendGuideMode = it)) }
            }
        }
        viewModelScope.launch {
            showFortuneUseCase().stateIn(this).collect {
                when (val result = it) {
                    is Result.Success -> {
                        result.data?.let {
                            setState(
                                currentState.copy(
                                    fortuneData = result.data,
                                    showFortuneDialog = true
                                )
                            ).also {
                                readFortuneUseCase(
                                    fcmType.value.second == NotificationConstants.NOTIFICATION_TYPE_FORTUNE ||
                                            fcmType.value.second == NotificationConstants.NOTIFICATION_TYPE_FORTUNE_REMIND
                                )
                            }
                        }
                    }

                    is Result.Error -> {
                        // TODO error handling
                    }
                }
            }
        }
        viewModelScope.launch {
//            getBgmStateUseCase().stateIn(this).collect {
//                when (it) {
//                    is Result.Error -> {
//                        // TODO error handling
//                    }
//
//                    is Result.Success -> {
//                        setState(currentState.copy(bgmPlayOn = it.data))
//                    }
//                }
//            }
        }
    }

    private fun hideTooltip() {
        viewModelScope.launch {
            if (hideYesterdayTooltipUseCase() is Result.Error) {
                // TODO error handling
            }
        }
    }

    private fun hideSheet() {
        viewModelScope.launch {
            if (hideStarBottleOpenSheetUseCase() is Result.Error) {
                // TODO error handling
            }
        }
    }

    private fun hideAiRecommendGuide() {
        viewModelScope.launch {
            if (hideAiRecommendGuideUseCase() is Result.Error) {
                // TODO error handling
            }
        }
    }

    private fun hideFortuneGuideSheet() {
        viewModelScope.launch {
            if (hideFortuneGuideBottomSheetUseCase() is Result.Error) {
                // TODO error handling
            }
        }
    }

    private fun hasRecordOfDay(records: List<Record>, date: LocalDate): Boolean {
        return records.any { record -> record.date == date }
    }

    private fun updateRewardTooltip(state: Boolean) {
        viewModelScope.launch {
            if (state) {
                showRewardReceivedTooltipUseCase().let {
                    if (it is Result.Error) {
                        // TODO error handling
                    }
                }
            } else {
                hideRewardReceivedTooltipUseCase().let {
                    if (it is Result.Error) {
                        // TODO error handling
                    }
                }
            }
        }
    }

    fun sendViewMainGA4Event() {
        referrer.value.second?.let { referrerName ->
            FirebaseAnalyticsUtil.sendEvent(
                trigger = FirebaseAnalyticsUtil.EventTrigger.VIEW,
                eventName = "main",
                Pair("referrer", referrerName)
            )
        }
        _referrer.value = Pair(true, referrer.value.second)
    }

    fun updateIsFromFcmState() {
        _fcmType.value = Pair(true, fcmType.value.second)
    }
}

data class HomeState(
    val year: Int = LocalDate.now().year,
    val month: Int = LocalDate.now().monthValue,
    val nickname: String = "",
    val bbsState: BBSState = BBSState(),
    val newRecord: Record? = null,
    val recordAdded: Boolean = false,
    val hasToday: Boolean = false,
    val hasYesterday: Boolean = false,
    val showTooltip: Boolean = true,
    val showBottomSheet: Boolean = false,
    val showRewardTooltip: Boolean = false,
    val showFortuneGuideBottomSheet: Boolean = false,
    val aiRecommendGuideMode: AiRecommendMode? = null,
    val storedState: String? = null,
    val fortuneData: Fortune? = null,
    val showFortuneDialog: Boolean = false,
    val isTodayExpenseExist: Boolean? = null
//    val bgmPlayOn: Boolean = false
) : UiState {
    val currentPopup: HomePopup?
        get() = when {
            showBottomSheet && bbsState.records.isEmpty() -> HomePopup.StarBottleOpen
            aiRecommendGuideMode != null && aiRecommendGuideMode != AiRecommendMode.DISABLED -> HomePopup.AiRecommendGuide
            showFortuneGuideBottomSheet -> HomePopup.FortuneGuide
            showFortuneDialog && fortuneData != null -> HomePopup.FortuneDialog
            else -> null
        }
}

enum class HomePopup {
    StarBottleOpen, // 새로운 달 안내
    AiRecommendGuide, // AI 카테고리 추천 안내
    FortuneGuide, // 운세 안내
    FortuneDialog // 오늘의 운세
}

sealed interface HomeEvent : UiEvent {
    data object HideTooltip : HomeEvent
    data class OnAddRecord(val newRecord: Record?, val recordAdded: Boolean) : HomeEvent
    data object HideBottomSheet : HomeEvent
    data object HideFortuneGuideBottomSheet : HomeEvent
    data object OnAiRecommendGuideShown : HomeEvent
    data class HideAiRecommendGuide(val startDownload: Boolean, val toastMessage: String?) : HomeEvent
    data class UpdateRewardTooltipState(val state: Boolean) : HomeEvent
    data class UpdateDecorationState(val changed: String, val message: String) : HomeEvent
    data class HideFortuneDialog(val toastMessage: String) : HomeEvent
}

sealed interface HomeEffect : UiEffect {
    data object RefreshTrigger : HomeEffect
    data class ShowToast(val message: String) : HomeEffect
    data class ShowFortuneToast(val message: String) : HomeEffect
}
