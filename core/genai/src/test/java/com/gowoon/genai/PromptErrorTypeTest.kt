package com.gowoon.genai

import com.google.mlkit.genai.common.GenAiException.ErrorCode
import org.junit.Assert.assertEquals
import org.junit.Test

class PromptErrorTypeTest {
    private fun assertType(expected: PromptErrorType, vararg codes: Int) =
        codes.forEach { assertEquals("code $it", expected, PromptErrorType.of(it)) }

    @Test
    fun invalidInput() = assertType(
        PromptErrorType.INVALID_INPUT,
        ErrorCode.REQUEST_TOO_LARGE, ErrorCode.REQUEST_TOO_SMALL
    )

    @Test
    fun unavailable() = assertType(
        PromptErrorType.UNAVAILABLE,
        ErrorCode.NOT_AVAILABLE, ErrorCode.NOT_SUPPORTED, ErrorCode.AICORE_INCOMPATIBLE, ErrorCode.NEEDS_SYSTEM_UPDATE
    )

    @Test
    fun quota() = assertType(PromptErrorType.QUOTA, ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED)

    @Test
    fun background() = assertType(PromptErrorType.BACKGROUND, ErrorCode.BACKGROUND_USE_BLOCKED)

    @Test
    fun cache() = assertType(PromptErrorType.CACHE, ErrorCode.CACHE_PROCESSING_ERROR)

    @Test
    fun transient_includesUnclassifiedCodes() = assertType(
        PromptErrorType.TRANSIENT,
        ErrorCode.BUSY, ErrorCode.CANCELLED, ErrorCode.UNKNOWN,
        ErrorCode.REQUEST_PROCESSING_ERROR, ErrorCode.RESPONSE_PROCESSING_ERROR, ErrorCode.RESPONSE_GENERATION_ERROR,
        // SDK에 없는 코드(AICore 문서의 601 BINDING_FAILURE 등)
        601, 12345
    )
}
