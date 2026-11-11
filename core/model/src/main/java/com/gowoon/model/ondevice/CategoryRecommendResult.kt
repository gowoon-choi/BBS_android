package com.gowoon.model.ondevice

import com.gowoon.model.record.Category

sealed interface CategoryRecommendResult {
    /** 모델을 호출하지 않고 끝난 경우(예: UNAVAILABLE)는 null */
    val metrics: InferenceMetrics?

    data class Success(
        val category: Category,
        override val metrics: InferenceMetrics? = null
    ) : CategoryRecommendResult

    /**
     * [reason]은 GA 실패 원인 분석용 값이다. 생성 오류는 "error_<code>" 형태로 남긴다.
     * [retry]는 실패 성격에 따라 같은 화면에서 다시 추론할지를 알려준다.
     */
    data class Failure(
        val reason: String,
        override val metrics: InferenceMetrics? = null,
        val retry: RetryPolicy = RetryPolicy.NEXT_TRIGGER
    ) : CategoryRecommendResult {
        companion object {
            const val UNAVAILABLE = "unavailable" // 모델을 쓸 수 없는 상태
            const val PARSE_FAIL = "parse_fail" // 끝까지 답했지만 유효한 카테고리가 아님
            const val MAX_TOKENS = "max_tokens" // 출력이 maxOutputTokens에서 잘림
            const val UNKNOWN_ERROR = "error_unknown" // 코드 없는 예외

            fun generationError(code: Int): String = "error_$code"
        }
    }
}

/** 추천 실패 후 다시 추론할지에 대한 정책 */
enum class RetryPolicy {
    NEXT_TRIGGER, // 일시적인 실패: 다음 트리거(입력 멈춤, 키보드 닫힘)에서 다시 시도
    ON_TEXT_CHANGE, // 이 입력으로는 안 되는 실패: 메모가 바뀌었을 때만 다시 시도(temperature 0이라 같은 입력은 같은 결과)
    STOP, // 기능을 쓸 수 없거나 할당량 초과: 이 화면에서는 더 이상 추론하지 않음
    ON_FOREGROUND // background라 거절됨: 화면에 돌아오면 다시 시도
}

/**
 * 추천 1회의 추론 측정값. 지연을 모델/호출 조건별로 나눠 보기 위해 남긴다.
 *
 * @property modelName 실제로 추론한 모델(getBaseModelName). 조회 전이거나 실패하면 null
 * @property inferenceMillis 마지막 generateContent 1회의 시간
 * @property totalMillis prefix 실패 후 재시도까지 포함한 전체 시간
 * @property callIndex 프로세스 안에서 몇 번째 추천 요청인지(1 = 첫 호출, cold 후보)
 * @property warmedUp 이 요청 전에 warmUp이 성공했는지
 * @property prefixMode 이 요청에서 prefix caching을 어떻게 썼는지
 * @property finishReason 마지막 응답의 종료 사유. 예외로 끝나면 null
 * @property rawOutput 모델 원본 출력(파싱 실패 분석용). GA로는 보내지 않는다. 예외로 끝나면 null
 */
data class InferenceMetrics(
    val modelName: String?,
    val inferenceMillis: Long,
    val totalMillis: Long,
    val callIndex: Int,
    val warmedUp: Boolean,
    val prefixMode: PrefixMode,
    val finishReason: String?,
    val memoLength: Int,
    val rawOutput: String? = null
)

enum class PrefixMode(val value: String) {
    ON("on"), // prefix 요청 성공
    FALLBACK("fallback"), // prefix 요청 실패 후 전체 prompt로 재시도
    OFF("off") // 이 기기에서 prefix를 쓰지 않음
}
