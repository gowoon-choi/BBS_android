package com.gowoon.genai

import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.GenAiException.ErrorCode

/** ML Kit 생성 오류를 SDK 타입 없이 다룰 수 있게 나눈 종류. 어떻게 대응할지는 쓰는 쪽이 정한다. */
enum class PromptErrorType {
    /** 일시적인 실패(BUSY, CANCELLED, UNKNOWN 등) */
    TRANSIENT,

    /** 이 입력으로는 처리할 수 없는 실패(요청이 너무 크거나 작음) */
    INVALID_INPUT,

    /** 기기에서 기능을 쓸 수 없는 상태 */
    UNAVAILABLE,

    /** 앱별 배터리 사용 할당량 초과 */
    QUOTA,

    /** 앱이 background라 거절됨 */
    BACKGROUND,

    /** prefix 캐시 처리 실패 */
    CACHE;

    companion object {
        /** SDK에 새로 생긴 코드처럼 분류하지 않은 코드는 [TRANSIENT]로 본다. */
        internal fun of(errorCode: Int): PromptErrorType = when (errorCode) {
            ErrorCode.REQUEST_TOO_LARGE, ErrorCode.REQUEST_TOO_SMALL -> INVALID_INPUT
            ErrorCode.NOT_AVAILABLE, ErrorCode.NOT_SUPPORTED,
            ErrorCode.AICORE_INCOMPATIBLE, ErrorCode.NEEDS_SYSTEM_UPDATE -> UNAVAILABLE
            ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> QUOTA
            ErrorCode.BACKGROUND_USE_BLOCKED -> BACKGROUND
            ErrorCode.CACHE_PROCESSING_ERROR -> CACHE
            else -> TRANSIENT
        }
    }
}

/**
 * ML Kit GenAiException을 SDK 타입 없이 전달한다.
 * @property errorCode 로그·GA용 원본 error code
 */
class PromptGenerationException(
    val errorCode: Int,
    val type: PromptErrorType,
    cause: Throwable
) : Exception(cause)

internal fun GenAiException.toPromptGenerationException() =
    PromptGenerationException(errorCode = errorCode, type = PromptErrorType.of(errorCode), cause = this)
