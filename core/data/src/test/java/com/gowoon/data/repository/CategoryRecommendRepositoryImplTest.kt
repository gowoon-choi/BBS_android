package com.gowoon.data.repository

import com.gowoon.domain.ondevice.CategoryRecommendPrompt
import com.gowoon.genai.ModelDownloadUpdate
import com.gowoon.genai.PromptErrorType
import com.gowoon.genai.PromptGenerationException
import com.gowoon.genai.PromptGenerator
import com.gowoon.genai.PromptOutput
import com.gowoon.genai.PromptModelAvailability
import com.gowoon.genai.PromptModelInfo
import com.gowoon.model.ondevice.CategoryRecommendResult
import com.gowoon.model.ondevice.InferenceMetrics
import com.gowoon.model.ondevice.OnDeviceAiDownloadResult
import com.gowoon.model.ondevice.PrefixMode
import com.gowoon.model.ondevice.RetryPolicy
import com.gowoon.model.ondevice.OnDeviceAiStatus
import com.gowoon.model.record.ConsumptionType
import com.gowoon.model.record.GoodCategory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class CategoryRecommendRepositoryImplTest {
    private class FakePromptGenerator(
        var availability: PromptModelAvailability = PromptModelAvailability.AVAILABLE,
        var output: String = "HEALING"
    ) : PromptGenerator {
        var checkError: Exception? = null
        var checkGate: CompletableDeferred<Unit>? = null
        var generateError: Exception? = null
        var downloadCalls = 0
        var generateCalls = 0
        val downloadGate = CompletableDeferred<ModelDownloadUpdate>()
        var endDownloadWithoutResult = false
        var downloadError: Exception? = null

        override suspend fun checkAvailability(): PromptModelAvailability {
            now += checkMillis
            checkCalls++
            checkError?.let { throw it }
            val result = availability
            checkGate?.await()
            return result
        }

        override fun download(): Flow<ModelDownloadUpdate> = flow {
            downloadCalls++
            emit(ModelDownloadUpdate.Started)
            downloadError?.let { throw it }
            if (endDownloadWithoutResult) return@flow
            val result = downloadGate.await()
            if (result == ModelDownloadUpdate.Completed) availability = PromptModelAvailability.AVAILABLE
            emit(result)
        }

        override suspend fun warmUp() = Unit

        override suspend fun modelInfo() = PromptModelInfo(
            baseModelName = "fake-model",
            releaseStage = "stable",
            preference = "full",
            tokenLimit = 4000,
            cachingAvailable = cachingAvailable,
            structuredOutputAvailable = false
        )

        var checkCalls = 0
        var cachingAvailable: Boolean? = true
        var prefixError: Exception? = null
        var truncated = false

        // 추론 시간 측정용 가짜 시계. generate 1회마다 generateMillis만큼 흐른다.
        var now = 0L
        var generateMillis = 0L

        // 상태 확인(AICore checkStatus) 1회마다 흐르는 시간
        var checkMillis = 0L
        val requests = mutableListOf<Pair<String?, String>>()

        override suspend fun generate(prompt: String, prefix: String?): PromptOutput {
            generateCalls++
            requests += prefix to prompt
            now += generateMillis
            if (prefix != null) prefixError?.let { throw it }
            generateError?.let { throw it }
            return PromptOutput(
                text = output,
                finishReason = if (truncated) PromptOutput.FINISH_MAX_TOKENS else PromptOutput.FINISH_STOP
            )
        }
    }

    /** prefix caching 경로를 검증하는 테스트는 [prefixCache]를 켠다. 운영 기본값은 끔. */
    private fun TestScope.repository(generator: FakePromptGenerator, prefixCache: Boolean = false) =
        CategoryRecommendRepositoryImpl(generator, backgroundScope, elapsedMillis = { generator.now }, prefixCacheEnabled = prefixCache)
            .also { runCurrent() }

    private fun TestScope.collectDownloadResults(repository: CategoryRecommendRepositoryImpl) =
        mutableListOf<OnDeviceAiDownloadResult>().also { results ->
            backgroundScope.launch { repository.getDownloadResults().collect { results += it } }
            runCurrent()
        }

    private fun cacheError() =
        PromptGenerationException(errorCode = -103, type = PromptErrorType.CACHE, cause = RuntimeException("prefix cache processing error"))

    /** 결과 자체만 비교할 때 측정값을 뺀다. */
    private fun CategoryRecommendResult.withoutMetrics(): CategoryRecommendResult = when (this) {
        is CategoryRecommendResult.Success -> copy(metrics = null)
        is CategoryRecommendResult.Failure -> copy(metrics = null)
    }

    @Test
    fun refreshStatus_mapsGeneratorAvailability() = runTest {
        val repository = repository(FakePromptGenerator(PromptModelAvailability.DOWNLOADABLE))
        assertEquals(OnDeviceAiStatus.DOWNLOADABLE, repository.getStatus().value)
    }

    @Test
    fun refreshStatus_exception_setsError() = runTest {
        val generator = FakePromptGenerator().apply { checkError = IllegalStateException() }
        val repository = repository(generator)
        assertEquals(OnDeviceAiStatus.ERROR, repository.getStatus().value)
    }

    @Test
    fun startDownload_isIdempotentWhileDownloading() = runTest {
        val generator = FakePromptGenerator(PromptModelAvailability.DOWNLOADABLE)
        val repository = repository(generator)
        repository.startDownload()
        repository.startDownload()
        runCurrent()
        assertEquals(1, generator.downloadCalls)
        assertEquals(OnDeviceAiStatus.DOWNLOADING, repository.getStatus().value)
    }

    @Test
    fun startDownload_completed_refreshesToAvailable() = runTest {
        val generator = FakePromptGenerator(PromptModelAvailability.DOWNLOADABLE)
        val repository = repository(generator)
        repository.startDownload()
        runCurrent()
        generator.downloadGate.complete(ModelDownloadUpdate.Completed)
        runCurrent()
        assertEquals(OnDeviceAiStatus.AVAILABLE, repository.getStatus().value)
    }

    @Test
    fun startDownload_failed_revertsToDownloadable() = runTest {
        val generator = FakePromptGenerator(PromptModelAvailability.DOWNLOADABLE)
        val repository = repository(generator)
        repository.startDownload()
        runCurrent()
        generator.downloadGate.complete(ModelDownloadUpdate.Failed(errorCode = null, message = "fail"))
        runCurrent()
        assertEquals(OnDeviceAiStatus.DOWNLOADABLE, repository.getStatus().value)
    }

    @Test
    fun refreshStatus_downloading_attachesToTrackCompletion() = runTest {
        val generator = FakePromptGenerator(PromptModelAvailability.DOWNLOADING)
        val repository = repository(generator)
        assertEquals(1, generator.downloadCalls)
        generator.downloadGate.complete(ModelDownloadUpdate.Completed)
        runCurrent()
        assertEquals(OnDeviceAiStatus.AVAILABLE, repository.getStatus().value)
    }

    @Test
    fun startDownload_flowEndsWithoutResult_resyncsWithSystemStatus() = runTest {
        val generator = FakePromptGenerator(PromptModelAvailability.DOWNLOADABLE)
        val repository = repository(generator)
        generator.endDownloadWithoutResult = true
        generator.availability = PromptModelAvailability.AVAILABLE
        repository.startDownload()
        runCurrent()
        assertEquals(OnDeviceAiStatus.AVAILABLE, repository.getStatus().value)
    }

    @Test
    fun startDownload_completed_emitsCompletedWithDuration() = runTest {
        val generator = FakePromptGenerator(PromptModelAvailability.DOWNLOADABLE)
        val repository = repository(generator)
        val results = collectDownloadResults(repository)

        generator.now = 1_000
        repository.startDownload()
        runCurrent()
        generator.now = 6_000
        generator.downloadGate.complete(ModelDownloadUpdate.Completed)
        runCurrent()

        assertEquals(listOf(OnDeviceAiDownloadResult.Completed(durationMillis = 5_000, resumed = false)), results)
    }

    @Test
    fun startDownload_completed_durationExcludesStatusCheckAfterCompletion() = runTest {
        val generator = FakePromptGenerator(PromptModelAvailability.DOWNLOADABLE)
        val repository = repository(generator)
        val results = collectDownloadResults(repository)

        repository.startDownload()
        runCurrent()
        generator.checkMillis = 50
        generator.now = 1_000
        generator.downloadGate.complete(ModelDownloadUpdate.Completed)
        runCurrent()

        // 완료 신호를 받은 시점까지만 센다(그 뒤 상태 확인 50ms는 빼야 한다).
        assertEquals(1_000L, results.single().durationMillis)
    }

    @Test
    fun startDownload_flowEndsWithoutResult_durationExcludesStatusCheck() = runTest {
        val generator = FakePromptGenerator(PromptModelAvailability.DOWNLOADABLE)
        val repository = repository(generator)
        val results = collectDownloadResults(repository)
        generator.endDownloadWithoutResult = true
        generator.checkMillis = 50

        repository.startDownload()
        runCurrent()

        assertEquals(0L, results.single().durationMillis)
    }

    @Test
    fun startDownload_failed_emitsErrorCodeAsReason() = runTest {
        val generator = FakePromptGenerator(PromptModelAvailability.DOWNLOADABLE)
        val repository = repository(generator)
        val results = collectDownloadResults(repository)

        repository.startDownload()
        runCurrent()
        generator.now = 300
        generator.downloadGate.complete(ModelDownloadUpdate.Failed(errorCode = 606, message = "feature not found"))
        runCurrent()

        assertEquals(
            listOf(OnDeviceAiDownloadResult.Failed(reason = "error_606", durationMillis = 300, resumed = false)),
            results
        )
    }

    @Test
    fun startDownload_failedWithoutCode_emitsUnknownReason() = runTest {
        val generator = FakePromptGenerator(PromptModelAvailability.DOWNLOADABLE)
        val repository = repository(generator)
        val results = collectDownloadResults(repository)

        repository.startDownload()
        runCurrent()
        generator.downloadGate.complete(ModelDownloadUpdate.Failed(errorCode = null, message = "fail"))
        runCurrent()

        assertEquals(OnDeviceAiDownloadResult.Failed.UNKNOWN_ERROR, (results.single() as OnDeviceAiDownloadResult.Failed).reason)
    }

    @Test
    fun startDownload_exception_emitsUnknownReason() = runTest {
        val generator = FakePromptGenerator(PromptModelAvailability.DOWNLOADABLE)
            .apply { downloadError = IllegalStateException("io") }
        val repository = repository(generator)
        val results = collectDownloadResults(repository)

        repository.startDownload()
        runCurrent()

        assertEquals(OnDeviceAiDownloadResult.Failed.UNKNOWN_ERROR, (results.single() as OnDeviceAiDownloadResult.Failed).reason)
        assertEquals(OnDeviceAiStatus.DOWNLOADABLE, repository.getStatus().value)
    }

    @Test
    fun startDownload_generationException_emitsErrorCodeAsReason() = runTest {
        val generator = FakePromptGenerator(PromptModelAvailability.DOWNLOADABLE)
            .apply { downloadError = PromptGenerationException(errorCode = 601, type = PromptErrorType.TRANSIENT, cause = RuntimeException("binding")) }
        val repository = repository(generator)
        val results = collectDownloadResults(repository)

        repository.startDownload()
        runCurrent()

        assertEquals("error_601", (results.single() as OnDeviceAiDownloadResult.Failed).reason)
    }

    @Test
    fun refreshStatus_downloading_emitsResumedResult() = runTest {
        val generator = FakePromptGenerator(PromptModelAvailability.DOWNLOADABLE)
        val repository = repository(generator)
        val results = collectDownloadResults(repository)

        // 앱 시작 시 이미 다른 경로로 다운로드 중이었던 경우
        generator.availability = PromptModelAvailability.DOWNLOADING
        repository.refreshStatus()
        runCurrent()
        generator.downloadGate.complete(ModelDownloadUpdate.Completed)
        runCurrent()

        assertEquals(true, results.single().resumed)
    }

    @Test
    fun startDownload_flowEndsWithoutResult_emitsBySystemStatus() = runTest {
        val generator = FakePromptGenerator(PromptModelAvailability.DOWNLOADABLE)
        val repository = repository(generator)
        val results = collectDownloadResults(repository)
        generator.endDownloadWithoutResult = true

        repository.startDownload()
        runCurrent()
        generator.availability = PromptModelAvailability.AVAILABLE
        repository.startDownload()
        runCurrent()

        assertEquals(
            listOf(
                OnDeviceAiDownloadResult.Failed(OnDeviceAiDownloadResult.Failed.ENDED_WITHOUT_RESULT, 0, false),
                OnDeviceAiDownloadResult.Completed(0, false)
            ),
            results
        )
    }

    @Test
    fun recommend_parsesGeneratorOutput() = runTest {
        val generator = FakePromptGenerator(output = "HEALING")
        val repository = repository(generator)
        assertEquals(
            CategoryRecommendResult.Success(GoodCategory.HEALING),
            repository.recommend(ConsumptionType.GOOD, "반신욕 했다").withoutMetrics()
        )

        generator.generateError = IllegalStateException()
        assertEquals(
            CategoryRecommendResult.Failure(CategoryRecommendResult.Failure.UNKNOWN_ERROR),
            repository.recommend(ConsumptionType.GOOD, "반신욕 했다").withoutMetrics()
        )
    }

    @Test
    fun recommend_unknownLabel_failsWithParseFail() = runTest {
        val generator = FakePromptGenerator(output = "카테고리를 모르겠어요")
        val repository = repository(generator)
        assertEquals(
            CategoryRecommendResult.Failure(CategoryRecommendResult.Failure.PARSE_FAIL, retry = RetryPolicy.ON_TEXT_CHANGE),
            repository.recommend(ConsumptionType.GOOD, "반신욕 했다").withoutMetrics()
        )
    }

    @Test
    fun recommend_truncatedUnknownLabel_failsWithMaxTokens() = runTest {
        val generator = FakePromptGenerator(output = "MEANINGL").apply { truncated = true }
        val repository = repository(generator)
        assertEquals(
            CategoryRecommendResult.Failure(CategoryRecommendResult.Failure.MAX_TOKENS, retry = RetryPolicy.ON_TEXT_CHANGE),
            repository.recommend(ConsumptionType.BAD, "괜히 샀다").withoutMetrics()
        )
    }

    @Test
    fun recommend_generationError_reportsErrorCode() = runTest {
        val generator = FakePromptGenerator()
        generator.generateError = PromptGenerationException(errorCode = 9, type = PromptErrorType.TRANSIENT, cause = RuntimeException("busy"))
        val repository = repository(generator)
        assertEquals(
            CategoryRecommendResult.Failure("error_9"),
            repository.recommend(ConsumptionType.GOOD, "반신욕 했다").withoutMetrics()
        )
    }

    @Test
    fun recommend_byDefault_sendsFullPromptWithoutPrefix() = runTest {
        // 2-3·3-1: 이 prompt 길이(약 300 token)에서는 prefix caching이 정확도·지연 모두 손해라 기본으로 끈다.
        val generator = FakePromptGenerator(output = "HEALING")
        val repository = CategoryRecommendRepositoryImpl(generator, backgroundScope).also { runCurrent() }

        val metrics = repository.recommend(ConsumptionType.GOOD, "반신욕 했다").metrics

        assertEquals(PrefixMode.OFF, metrics?.prefixMode)
        assertEquals(listOf(null to CategoryRecommendPrompt.build(ConsumptionType.GOOD, "반신욕 했다").fullText), generator.requests)
    }

    @Test
    fun recommend_sendsFixedPromptAsPrefixAndMemoAsPrompt() = runTest {
        val generator = FakePromptGenerator(output = "HEALING")
        val repository = repository(generator, prefixCache = true)
        repository.recommend(ConsumptionType.GOOD, "반신욕 했다")
        val (prefix, prompt) = generator.requests.single()
        assertEquals(CategoryRecommendPrompt.build(ConsumptionType.GOOD, "반신욕 했다").prefix, prefix)
        assertEquals("반신욕 했다", prompt)
    }

    @Test
    fun recommend_prefixCacheError_retriesWithFullPromptAndStopsUsingPrefix() = runTest {
        val generator = FakePromptGenerator(output = "HEALING")
        generator.prefixError = cacheError()
        val repository = repository(generator, prefixCache = true)

        assertEquals(
            CategoryRecommendResult.Success(GoodCategory.HEALING),
            repository.recommend(ConsumptionType.GOOD, "반신욕 했다").withoutMetrics()
        )
        val full = CategoryRecommendPrompt.build(ConsumptionType.GOOD, "반신욕 했다").fullText
        assertEquals(null to full, generator.requests.last())

        generator.requests.clear()
        repository.recommend(ConsumptionType.GOOD, "책을 샀다")
        assertEquals(listOf(null to CategoryRecommendPrompt.build(ConsumptionType.GOOD, "책을 샀다").fullText), generator.requests)
    }

    @Test
    fun recommend_prefixNonCacheError_doesNotFallbackAndKeepsPrefix() = runTest {
        val generator = FakePromptGenerator(output = "HEALING")
        generator.prefixError = PromptGenerationException(errorCode = 9, type = PromptErrorType.TRANSIENT, cause = RuntimeException("busy"))
        val repository = repository(generator, prefixCache = true)

        val first = repository.recommend(ConsumptionType.GOOD, "반신욕 했다")
        assertEquals("error_9", (first as CategoryRecommendResult.Failure).reason)
        assertEquals(1, generator.generateCalls)

        // 일시적인 오류였으므로 다음 요청도 prefix caching을 쓴다.
        generator.prefixError = null
        repository.recommend(ConsumptionType.GOOD, "책을 샀다")
        assertEquals(
            CategoryRecommendPrompt.build(ConsumptionType.GOOD, "책을 샀다").prefix to "책을 샀다",
            generator.requests.last()
        )
    }

    @Test
    fun recommend_cachingUnavailable_usesFullPromptFromStart() = runTest {
        val generator = FakePromptGenerator(output = "HEALING").apply { cachingAvailable = false }
        val repository = repository(generator, prefixCache = true)

        val metrics = repository.recommend(ConsumptionType.GOOD, "반신욕 했다").metrics

        assertEquals(PrefixMode.OFF, metrics?.prefixMode)
        assertEquals(listOf(null to CategoryRecommendPrompt.build(ConsumptionType.GOOD, "반신욕 했다").fullText), generator.requests)
    }

    @Test
    fun recommend_retryPolicy_followsErrorType() = runTest {
        val generator = FakePromptGenerator()
        val repository = repository(generator)
        suspend fun policyOf(type: PromptErrorType): RetryPolicy {
            generator.generateError = PromptGenerationException(errorCode = 0, type = type, cause = RuntimeException())
            return (repository.recommend(ConsumptionType.GOOD, "반신욕 했다") as CategoryRecommendResult.Failure).retry
        }

        assertEquals(RetryPolicy.NEXT_TRIGGER, policyOf(PromptErrorType.TRANSIENT))
        assertEquals(RetryPolicy.ON_TEXT_CHANGE, policyOf(PromptErrorType.INVALID_INPUT))
        assertEquals(RetryPolicy.STOP, policyOf(PromptErrorType.QUOTA))
        assertEquals(RetryPolicy.ON_FOREGROUND, policyOf(PromptErrorType.BACKGROUND))
    }

    @Test
    fun recommend_unavailableError_stopsAndRefreshesStatus() = runTest {
        val generator = FakePromptGenerator()
        val repository = repository(generator)
        val checksBefore = generator.checkCalls
        generator.generateError = PromptGenerationException(errorCode = 8, type = PromptErrorType.UNAVAILABLE, cause = RuntimeException("not available"))
        generator.availability = PromptModelAvailability.DOWNLOADABLE

        val result = repository.recommend(ConsumptionType.GOOD, "반신욕 했다")
        runCurrent()

        assertEquals(RetryPolicy.STOP, (result as CategoryRecommendResult.Failure).retry)
        assertEquals(checksBefore + 1, generator.checkCalls)
        assertEquals(OnDeviceAiStatus.DOWNLOADABLE, repository.getStatus().value)
    }

    @Test
    fun recommend_quotaError_stopsWithoutRefreshingStatus() = runTest {
        val generator = FakePromptGenerator()
        val repository = repository(generator)
        val checksBefore = generator.checkCalls
        generator.generateError = PromptGenerationException(errorCode = 27, type = PromptErrorType.QUOTA, cause = RuntimeException("quota"))

        val result = repository.recommend(ConsumptionType.GOOD, "반신욕 했다")
        runCurrent()

        assertEquals(RetryPolicy.STOP, (result as CategoryRecommendResult.Failure).retry)
        assertEquals(checksBefore, generator.checkCalls)
    }

    @Test
    fun recommend_whenNotAvailable_failsWithoutCalling() = runTest {
        val generator = FakePromptGenerator(PromptModelAvailability.DOWNLOADABLE)
        val repository = repository(generator)
        assertEquals(
            CategoryRecommendResult.Failure(CategoryRecommendResult.Failure.UNAVAILABLE),
            repository.recommend(ConsumptionType.GOOD, "반신욕 했다").withoutMetrics()
        )
        assertEquals(0, generator.generateCalls)
    }

    @Test
    fun recommend_reportsMetrics() = runTest {
        val generator = FakePromptGenerator(output = "HEALING").apply { generateMillis = 120 }
        val repository = repository(generator)

        val metrics = repository.recommend(ConsumptionType.GOOD, "반신욕 했다").metrics

        assertEquals(
            InferenceMetrics(
                modelName = "fake-model",
                inferenceMillis = 120,
                totalMillis = 120,
                callIndex = 1,
                warmedUp = false,
                prefixMode = PrefixMode.OFF,
                finishReason = PromptOutput.FINISH_STOP,
                memoLength = "반신욕 했다".length,
                rawOutput = "HEALING"
            ),
            metrics
        )
    }

    @Test
    fun recommend_countsCallsAndWarmUp() = runTest {
        val generator = FakePromptGenerator(output = "HEALING")
        val repository = repository(generator)

        repository.recommend(ConsumptionType.GOOD, "반신욕 했다")
        repository.warmUp()
        val second = repository.recommend(ConsumptionType.GOOD, "반신욕 했다").metrics

        assertEquals(2, second?.callIndex)
        assertEquals(true, second?.warmedUp)
    }

    @Test
    fun recommend_prefixFallback_measuresLastAttemptAndTotal() = runTest {
        val generator = FakePromptGenerator(output = "HEALING").apply {
            generateMillis = 100
            prefixError = cacheError()
        }
        val repository = repository(generator, prefixCache = true)

        val first = repository.recommend(ConsumptionType.GOOD, "반신욕 했다").metrics
        assertEquals(PrefixMode.FALLBACK, first?.prefixMode)
        assertEquals(100L, first?.inferenceMillis)
        assertEquals(200L, first?.totalMillis)

        val second = repository.recommend(ConsumptionType.GOOD, "책을 샀다").metrics
        assertEquals(PrefixMode.OFF, second?.prefixMode)
    }

    @Test
    fun recommend_generationError_keepsMetricsWithoutFinishReason() = runTest {
        val generator = FakePromptGenerator().apply {
            generateMillis = 50
            generateError = PromptGenerationException(errorCode = 9, type = PromptErrorType.TRANSIENT, cause = RuntimeException("busy"))
        }
        val repository = repository(generator, prefixCache = true)

        val metrics = repository.recommend(ConsumptionType.GOOD, "반신욕 했다").metrics

        assertEquals(null, metrics?.finishReason)
        assertEquals(null, metrics?.rawOutput)
        // prefix 캐시 오류가 아니면 전체 prompt로 재시도하지 않는다.
        assertEquals(PrefixMode.ON, metrics?.prefixMode)
        assertEquals(50L, metrics?.totalMillis)
    }

    @Test
    fun staleRefresh_doesNotOverwriteStartedDownload() = runTest {
        val generator = FakePromptGenerator(PromptModelAvailability.DOWNLOADABLE)
        val repository = repository(generator)
        generator.checkGate = CompletableDeferred()
        val refresh = async { repository.refreshStatus() }
        runCurrent()
        repository.startDownload()
        runCurrent()
        generator.checkGate?.complete(Unit)
        refresh.await()
        assertEquals(OnDeviceAiStatus.DOWNLOADING, repository.getStatus().value)
    }

    @Test
    fun concurrentRefreshAndStartDownload_neverRevertsToDownloadable() {
        repeat(STRESS_ITERATIONS) { iteration ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val repository = CategoryRecommendRepositoryImpl(
                FakePromptGenerator(PromptModelAvailability.DOWNLOADABLE),
                scope
            )
            val start = CountDownLatch(1)
            val refresher = thread {
                start.await()
                runBlocking { repository.refreshStatus() }
            }
            val downloader = thread {
                start.await()
                repository.startDownload()
            }
            start.countDown()
            refresher.join()
            downloader.join()
            assertEquals(
                "iteration $iteration",
                OnDeviceAiStatus.DOWNLOADING,
                repository.getStatus().value
            )
            scope.cancel()
        }
    }

    private companion object {
        const val STRESS_ITERATIONS = 20_000
    }
}
