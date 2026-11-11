package com.gowoon.genai

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Candidate
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.ModelConfig
import com.google.mlkit.genai.prompt.ModelPreference
import com.google.mlkit.genai.prompt.ModelReleaseStage
import com.google.mlkit.genai.prompt.PromptPrefix
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.google.mlkit.genai.prompt.generationConfig
import com.google.mlkit.genai.prompt.modelConfig
import io.github.aakira.napier.Napier
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** ML Kit SDK 타입을 노출하지 않는 on-device 프롬프트 생성기 */
interface PromptGenerator {
    suspend fun checkAvailability(): PromptModelAvailability
    /** 예외로 끝나면 [PromptGenerationException]으로 던진다. */
    fun download(): Flow<ModelDownloadUpdate>
    suspend fun warmUp()
    /** 실제 추론에 쓰이는 모델 정보. 모델이 AVAILABLE일 때만 의미 있는 값을 준다. */
    suspend fun modelInfo(): PromptModelInfo
    /**
     * [prefix]가 있으면 prefix caching으로 보내 반복되는 앞부분의 처리를 재사용한다.
     * 생성 오류는 [PromptGenerationException]으로 던진다.
     */
    suspend fun generate(prompt: String, prefix: String? = null): PromptOutput
}

/** Thin adapter that keeps the ML Kit SDK types out of Hilt-enabled feature compile classpaths. */
class OnDevicePromptGenerator(
    private val modelConfig: ModelConfig = ModelConfig.DEFAULT
) : PromptGenerator {
    /** SDK 타입 없이 모델 조합을 고를 때 쓴다(평가 하네스 등). */
    constructor(releaseStage: PromptReleaseStage, preference: PromptPreference) : this(
        modelConfig {
            this.releaseStage = when (releaseStage) {
                PromptReleaseStage.STABLE -> ModelReleaseStage.STABLE
                PromptReleaseStage.PREVIEW -> ModelReleaseStage.PREVIEW
            }
            this.preference = when (preference) {
                PromptPreference.FULL -> ModelPreference.FULL
                PromptPreference.FAST -> ModelPreference.FAST
            }
        }
    )

    private val model = Generation.getClient(generationConfig { modelConfig = this@OnDevicePromptGenerator.modelConfig })

    override suspend fun modelInfo(): PromptModelInfo = PromptModelInfo(
        baseModelName = runCatching { model.getBaseModelName() }.getOrNull(),
        releaseStage = when (modelConfig.releaseStage) {
            ModelReleaseStage.STABLE -> "stable"
            ModelReleaseStage.PREVIEW -> "preview"
            else -> "unknown_${modelConfig.releaseStage}"
        },
        preference = when (modelConfig.preference) {
            ModelPreference.FULL -> "full"
            ModelPreference.FAST -> "fast"
            else -> "unknown_${modelConfig.preference}"
        },
        tokenLimit = runCatching { model.getTokenLimit() }.getOrNull(),
        cachingAvailable = runCatching { model.isCachingFeatureAvailable() }.getOrNull(),
        structuredOutputAvailable = runCatching { model.isStructuredOutputFeatureAvailable() }.getOrNull()
    ).also { Napier.d("modelInfo=$it", tag = LOG_TAG) }

    override suspend fun checkAvailability(): PromptModelAvailability = when (model.checkStatus()) {
        FeatureStatus.AVAILABLE -> PromptModelAvailability.AVAILABLE
        FeatureStatus.DOWNLOADABLE -> PromptModelAvailability.DOWNLOADABLE
        FeatureStatus.DOWNLOADING -> PromptModelAvailability.DOWNLOADING
        FeatureStatus.UNAVAILABLE -> PromptModelAvailability.UNAVAILABLE
        else -> PromptModelAvailability.ERROR
    }

    override fun download(): Flow<ModelDownloadUpdate> = model.download().map { status ->
        when (status) {
            is DownloadStatus.DownloadStarted -> ModelDownloadUpdate.Started
            is DownloadStatus.DownloadProgress -> ModelDownloadUpdate.Progress(status.totalBytesDownloaded)
            DownloadStatus.DownloadCompleted -> ModelDownloadUpdate.Completed
            is DownloadStatus.DownloadFailed -> ModelDownloadUpdate.Failed(
                errorCode = status.e.errorCode,
                message = status.e.message ?: "Model download failed."
            )
        }
    }.catch { e ->
        // 실패 신호 대신 예외로 끝나는 경우에도 error code를 잃지 않는다.
        throw if (e is GenAiException) PromptGenerationException(errorCode = e.errorCode, cause = e) else e
    }

    override suspend fun warmUp() {
        model.warmup()
    }

    override suspend fun generate(prompt: String, prefix: String?): PromptOutput {
        val request = generateContentRequest(TextPart(prompt)) {
            prefix?.let { promptPrefix = PromptPrefix(it) }
            temperature = 0f
            topK = 1
            maxOutputTokens = 10
        }
        val response = try {
            model.generateContent(request)
        } catch (e: GenAiException) {
            throw PromptGenerationException(errorCode = e.errorCode, cause = e)
        }
        val candidate = response.candidates.firstOrNull()
        return PromptOutput(
            text = candidate?.text.orEmpty(),
            finishReason = when (val reason = candidate?.finishReason) {
                Candidate.FinishReason.STOP -> PromptOutput.FINISH_STOP
                Candidate.FinishReason.MAX_TOKENS -> PromptOutput.FINISH_MAX_TOKENS
                null -> "no_candidate"
                else -> "other_$reason"
            }
        )
    }
}

private const val LOG_TAG = "OnDeviceAI"

enum class PromptReleaseStage { STABLE, PREVIEW }

enum class PromptPreference { FULL, FAST }

/** 조회에 실패한 값은 null */
data class PromptModelInfo(
    val baseModelName: String?,
    val releaseStage: String,
    val preference: String,
    val tokenLimit: Int?,
    val cachingAvailable: Boolean?,
    val structuredOutputAvailable: Boolean?
)

enum class PromptModelAvailability {
    AVAILABLE,
    DOWNLOADABLE,
    DOWNLOADING,
    UNAVAILABLE,
    ERROR
}

sealed interface ModelDownloadUpdate {
    data object Started : ModelDownloadUpdate
    data class Progress(val downloadedBytes: Long) : ModelDownloadUpdate
    data object Completed : ModelDownloadUpdate
    /** [errorCode]는 ML Kit GenAiException의 error code(없으면 null) */
    data class Failed(val errorCode: Int?, val message: String) : ModelDownloadUpdate
}

/** @property finishReason [FINISH_STOP], [FINISH_MAX_TOKENS] 또는 그 외 사유 문자열 */
data class PromptOutput(val text: String, val finishReason: String) {
    /** 출력이 maxOutputTokens에서 잘렸는지 여부 */
    val truncated: Boolean
        get() = finishReason == FINISH_MAX_TOKENS

    companion object {
        const val FINISH_STOP = "stop"
        const val FINISH_MAX_TOKENS = "max_tokens"
    }
}

/** ML Kit GenAiException의 error code를 SDK 타입 없이 전달한다. */
class PromptGenerationException(val errorCode: Int, cause: Throwable) : Exception(cause)
