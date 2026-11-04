package com.gowoon.model.ondevice

import com.gowoon.model.record.Category

sealed interface CategoryRecommendResult {
    data class Success(val category: Category) : CategoryRecommendResult

    /** [reason]은 GA 실패 원인 분석용 값이다. 생성 오류는 "error_<code>" 형태로 남긴다. */
    data class Failure(val reason: String) : CategoryRecommendResult {
        companion object {
            const val UNAVAILABLE = "unavailable" // 모델을 쓸 수 없는 상태
            const val PARSE_FAIL = "parse_fail" // 끝까지 답했지만 유효한 카테고리가 아님
            const val MAX_TOKENS = "max_tokens" // 출력이 maxOutputTokens에서 잘림
            const val UNKNOWN_ERROR = "error_unknown" // 코드 없는 예외

            fun generationError(code: Int): String = "error_$code"
        }
    }
}
