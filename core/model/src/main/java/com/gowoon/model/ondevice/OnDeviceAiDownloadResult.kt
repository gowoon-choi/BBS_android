package com.gowoon.model.ondevice

/**
 * 모델 다운로드 1회의 결과. 다운로드 퍼널(시작 → 완료/실패) 분석용이다.
 *
 * @property durationMillis 다운로드를 시작(또는 진행 중인 다운로드를 구독 시작)한 뒤 끝날 때까지의 시간
 * @property resumed 앱 시작 시 이미 다운로드가 진행 중이어서 실제 시작 시점을 모르는 경우 true
 */
sealed interface OnDeviceAiDownloadResult {
    val durationMillis: Long
    val resumed: Boolean

    data class Completed(
        override val durationMillis: Long,
        override val resumed: Boolean
    ) : OnDeviceAiDownloadResult

    /** [reason]은 "error_<code>" 형태이고, 코드가 없으면 아래 상수를 쓴다. */
    data class Failed(
        val reason: String,
        override val durationMillis: Long,
        override val resumed: Boolean
    ) : OnDeviceAiDownloadResult {
        companion object {
            const val UNKNOWN_ERROR = "error_unknown" // 코드 없는 예외
            const val ENDED_WITHOUT_RESULT = "ended_without_result" // 완료/실패 신호 없이 끝났고 모델도 쓸 수 없음

            fun downloadError(code: Int): String = "error_$code"
        }
    }
}
