package com.gowoon.genai

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Candidate
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.PromptPrefix
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** ML Kit SDK 타입을 노출하지 않는 on-device 프롬프트 생성기 */
interface PromptGenerator {
    suspend fun checkAvailability(): PromptModelAvailability
    fun download(): Flow<ModelDownloadUpdate>
    suspend fun warmUp()
    /**
     * [prefix]가 있으면 prefix caching으로 보내 반복되는 앞부분의 처리를 재사용한다.
     * 생성 오류는 [PromptGenerationException]으로 던진다.
     */
    suspend fun generate(prompt: String, prefix: String? = null): PromptOutput
}

/** Thin adapter that keeps the ML Kit SDK types out of Hilt-enabled feature compile classpaths. */
class OnDevicePromptGenerator : PromptGenerator {
    private val model = Generation.getClient()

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
                status.e.message ?: "Model download failed."
            )
        }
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
            truncated = candidate?.finishReason == Candidate.FinishReason.MAX_TOKENS
        )
    }
}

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
    data class Failed(val message: String) : ModelDownloadUpdate
}

/** @property truncated 출력이 maxOutputTokens에서 잘렸는지 여부 */
data class PromptOutput(val text: String, val truncated: Boolean)

/** ML Kit GenAiException의 error code를 SDK 타입 없이 전달한다. */
class PromptGenerationException(val errorCode: Int, cause: Throwable) : Exception(cause)
