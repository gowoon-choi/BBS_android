package com.gowoon.genai

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Thin adapter that keeps the ML Kit SDK types out of Hilt-enabled feature compile classpaths. */
class OnDevicePromptGenerator {
    private val model = Generation.getClient()

    suspend fun checkAvailability(): PromptModelAvailability = when (model.checkStatus()) {
        FeatureStatus.AVAILABLE -> PromptModelAvailability.AVAILABLE
        FeatureStatus.DOWNLOADABLE -> PromptModelAvailability.DOWNLOADABLE
        FeatureStatus.DOWNLOADING -> PromptModelAvailability.DOWNLOADING
        FeatureStatus.UNAVAILABLE -> PromptModelAvailability.UNAVAILABLE
        else -> PromptModelAvailability.ERROR
    }

    fun download(): Flow<ModelDownloadUpdate> = model.download().map { status ->
        when (status) {
            is DownloadStatus.DownloadStarted -> ModelDownloadUpdate.Started
            is DownloadStatus.DownloadProgress -> ModelDownloadUpdate.Progress(status.totalBytesDownloaded)
            DownloadStatus.DownloadCompleted -> ModelDownloadUpdate.Completed
            is DownloadStatus.DownloadFailed -> ModelDownloadUpdate.Failed(
                status.e.message ?: "Model download failed."
            )
        }
    }

    suspend fun generate(prompt: String): String {
        val response = model.generateContent(prompt)
        return response.candidates.firstOrNull()?.text.orEmpty()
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
