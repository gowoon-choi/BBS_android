package com.gowoon.data.harness

import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.GenAiException.ErrorCode
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.ModelPreference
import com.google.mlkit.genai.prompt.ModelReleaseStage
import com.google.mlkit.genai.prompt.PromptPrefix
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.TypedCandidate
import com.google.mlkit.genai.prompt.generateContentRequest
import com.google.mlkit.genai.prompt.generateTypedContentRequest
import com.google.mlkit.genai.prompt.generationConfig
import com.google.mlkit.genai.prompt.modelConfig
import com.google.mlkit.genai.schema.annotations.Generable
import com.google.mlkit.genai.schema.annotations.Guide
import com.gowoon.genai.PromptErrorType
import com.gowoon.genai.PromptGenerationException
import com.gowoon.genai.PromptGenerator
import com.gowoon.genai.PromptOutput
import com.gowoon.genai.PromptPreference
import com.gowoon.genai.PromptReleaseStage
import com.gowoon.model.record.ConsumptionType
import kotlin.reflect.KClass

/** 2-3 structured output 출력 스키마. enumValues는 activeCategories()의 코드와 같아야 한다(하네스 시작 때 검사). */
@Generable("소비 기록에 맞는 행복 소비 카테고리")
data class GoodCategoryChoice(
    @Guide(
        description = "카테고리 코드",
        enumValues = ["ENERGY", "GROWTH", "HEALING", "HAPPINESS", "FLEX", "DIGNITY", "AFFECTION", "HEALTH", "SAVING"]
    )
    val category: String
)

@Generable("소비 기록에 맞는 후회 소비 카테고리")
data class BadCategoryChoice(
    @Guide(
        description = "카테고리 코드",
        enumValues = ["GREED", "ADDICTION", "LAZINESS", "IMPULSE", "MEANINGLESSNESS", "BOASTFULNESS", "HABIT", "OVERFRUGALITY", "MISS"]
    )
    val category: String
)

internal val STRUCTURED_CODES = mapOf(
    ConsumptionType.GOOD to listOf("ENERGY", "GROWTH", "HEALING", "HAPPINESS", "FLEX", "DIGNITY", "AFFECTION", "HEALTH", "SAVING"),
    ConsumptionType.BAD to listOf("GREED", "ADDICTION", "LAZINESS", "IMPULSE", "MEANINGLESSNESS", "BOASTFULNESS", "HABIT", "OVERFRUGALITY", "MISS")
)

/**
 * repository가 보낸 운영 프롬프트(current)를 그대로 쓰되, 출력을 @Generable enum으로 제약해 받는다.
 * 상태 확인·warmUp·modelInfo는 [delegate]에 맡기고 추론만 별도 client로 보낸다(SDK typed request는 PromptGenerator에 없음).
 *
 * - [prefixOn]: false면 prefix caching 없이 전체 prompt 한 번으로 보낸다.
 * - [schemaInPrompt]: SDK가 스키마 설명을 prompt에 붙일지(SDK 기본 true).
 * - 스키마 위반·파싱 실패(STRUCTURED_OUTPUT_*)는 빈 출력 + finishReason `structured_error_<code>`로 돌려
 *   repository가 파싱 실패로 기록하게 한다. 그 밖의 SDK 오류는 운영 경로처럼 [PromptGenerationException]으로 던진다.
 * - typed 응답에는 원문 텍스트가 없어 raw_output에는 enum 값(또는 빈 값)이 남는다.
 */
internal class StructuredPromptGenerator(
    private val delegate: PromptGenerator,
    releaseStage: PromptReleaseStage,
    preference: PromptPreference,
    private val prefixOn: Boolean,
    private val schemaInPrompt: Boolean
) : PromptGenerator by delegate {
    private val model = Generation.getClient(generationConfig {
        modelConfig = modelConfig {
            this.releaseStage = when (releaseStage) {
                PromptReleaseStage.STABLE -> ModelReleaseStage.STABLE
                PromptReleaseStage.PREVIEW -> ModelReleaseStage.PREVIEW
            }
            this.preference = when (preference) {
                PromptPreference.FULL -> ModelPreference.FULL
                PromptPreference.FAST -> ModelPreference.FAST
            }
        }
    })

    override suspend fun generate(prompt: String, prefix: String?): PromptOutput {
        val full = prefix.orEmpty() + prompt
        val type = PromptVariants.typeOf(full)
        val (text, promptPrefix) = if (prefixOn && prefix != null) prompt to prefix else full to null
        return when (type) {
            ConsumptionType.GOOD -> generateTyped(text, promptPrefix, GoodCategoryChoice::class) { it.category }
            ConsumptionType.BAD -> generateTyped(text, promptPrefix, BadCategoryChoice::class) { it.category }
        }
    }

    private suspend fun <T : Any> generateTyped(
        text: String,
        prefix: String?,
        outputClass: KClass<T>,
        code: (T) -> String
    ): PromptOutput {
        val base = generateContentRequest(TextPart(text)) {
            prefix?.let { promptPrefix = PromptPrefix(it) }
            temperature = 0f
            topK = 1
            maxOutputTokens = MAX_OUTPUT_TOKENS
        }
        val candidate = try {
            model.generateContent(generateTypedContentRequest(base, outputClass, schemaInPrompt)).candidates.firstOrNull()
        } catch (e: GenAiException) {
            if (e.errorCode in STRUCTURED_ERRORS) return PromptOutput("", "structured_error_${e.errorCode}")
            throw PromptGenerationException(e.errorCode, errorType(e.errorCode), e)
        }
        return PromptOutput(
            text = candidate?.response?.let(code).orEmpty(),
            finishReason = when (val reason = candidate?.finishReason) {
                TypedCandidate.TypedFinishReason.STOP -> PromptOutput.FINISH_STOP
                TypedCandidate.TypedFinishReason.MAX_TOKENS -> PromptOutput.FINISH_MAX_TOKENS
                null -> "no_candidate"
                else -> "other_$reason"
            }
        )
    }

    /** 운영 PromptErrorType.of는 internal이라 하네스에서 필요한 것만 같은 기준으로 나눈다. */
    private fun errorType(code: Int) = when (code) {
        ErrorCode.CACHE_PROCESSING_ERROR -> PromptErrorType.CACHE
        ErrorCode.BACKGROUND_USE_BLOCKED -> PromptErrorType.BACKGROUND
        ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> PromptErrorType.QUOTA
        ErrorCode.REQUEST_TOO_LARGE, ErrorCode.REQUEST_TOO_SMALL -> PromptErrorType.INVALID_INPUT
        else -> PromptErrorType.TRANSIENT
    }

    private companion object {
        /** JSON({"category": "MEANINGLESSNESS"}) 출력이라 코드 출력(10)보다 크게 둔다. */
        const val MAX_OUTPUT_TOKENS = 32
        val STRUCTURED_ERRORS = setOf(
            ErrorCode.STRUCTURED_OUTPUT_REQUEST_ERROR,
            ErrorCode.STRUCTURED_OUTPUT_RESPONSE_ERROR,
            ErrorCode.STRUCTURED_OUTPUT_MAX_TOKENS_ERROR
        )
    }
}
