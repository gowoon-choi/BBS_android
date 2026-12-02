package com.gowoon.record.recommend

import com.gowoon.model.ondevice.AiRecommendMode
import com.gowoon.model.ondevice.OnDeviceAiStatus
import com.gowoon.model.record.Category
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal const val ENTRY_MODE_TIMEOUT_MILLIS = 1_000L

/**
 * 기록하기 진입 시 추천 모드를 정한다.
 * 이미 확인된 상태가 있으면 기다리지 않고, 아직 확인 중이면 최대 [timeoutMillis]만 기다린 뒤
 * 기존 플로우(DISABLED)로 진입한다. 미지원 기기의 진입이 늦어지지 않게 하기 위함.
 */
internal suspend fun awaitEntryRecommendMode(
    status: Flow<OnDeviceAiStatus>,
    mode: Flow<AiRecommendMode>,
    timeoutMillis: Long = ENTRY_MODE_TIMEOUT_MILLIS
): AiRecommendMode = withTimeoutOrNull(timeoutMillis) {
    status.first { it != OnDeviceAiStatus.CHECKING }
    mode.first()
} ?: AiRecommendMode.DISABLED

/**
 * 진입 모드가 정해졌을 때 카테고리 선택 바텀시트를 보여줄지 정한다.
 * 추천을 쓸 수 없으면 기존처럼 카테고리부터 선택하게 열고, 모드 결정 전에 사용자가 연 시트는 닫지 않는다.
 */
internal fun shouldShowCategoryDialogOnEntry(
    entryMode: AiRecommendMode,
    isDialogShown: Boolean,
    category: Category?
): Boolean = isDialogShown || (entryMode == AiRecommendMode.DISABLED && category == null)
