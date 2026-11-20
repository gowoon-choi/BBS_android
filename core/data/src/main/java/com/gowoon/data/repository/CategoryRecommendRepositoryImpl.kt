package com.gowoon.data.repository

import com.gowoon.domain.ondevice.CategoryRecommendPrompt
import com.gowoon.domain.ondevice.RecommendPrompt
import com.gowoon.domain.repository.CategoryRecommendRepository
import com.gowoon.genai.ModelDownloadUpdate
import com.gowoon.genai.PromptErrorType
import com.gowoon.genai.PromptGenerationException
import com.gowoon.genai.PromptGenerator
import com.gowoon.genai.PromptModelAvailability
import com.gowoon.genai.PromptModelInfo
import com.gowoon.genai.PromptOutput
import com.gowoon.model.ondevice.CategoryRecommendResult
import com.gowoon.model.ondevice.InferenceMetrics
import com.gowoon.model.ondevice.OnDeviceAiDownloadResult
import com.gowoon.model.ondevice.OnDeviceAiStatus
import com.gowoon.model.ondevice.PrefixMode
import com.gowoon.model.ondevice.RetryPolicy
import com.gowoon.model.record.ConsumptionType
import io.github.aakira.napier.Napier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * @param prefixCacheEnabled prefix caching 사용 여부(기본 끔). 현재 prompt 길이(약 300 token)에서는
 * prefix caching이 전체 prompt보다 정확도가 같거나 낮고 지연도 약 40ms 길어서 끈다(2-3·3-1 실험).
 * prompt가 길어지면 다시 측정해 켤 수 있도록 경로는 남겨 둔다.
 */
@Singleton
class CategoryRecommendRepositoryImpl internal constructor(
    private val generator: PromptGenerator,
    private val scope: CoroutineScope,
    private val elapsedMillis: () -> Long = { System.nanoTime() / 1_000_000 },
    prefixCacheEnabled: Boolean = false
) : CategoryRecommendRepository {

    @Inject
    constructor(generator: PromptGenerator) : this(
        generator,
        CoroutineScope(SupervisorJob() + Dispatchers.Default)
    )

    private val status = MutableStateFlow(OnDeviceAiStatus.CHECKING)

    // refreshStatus(Default/Main)와 startDownload(Main)가 다른 thread에서 호출되므로
    // downloadJob 확인과 status 쓰기를 하나의 lock 안에서 처리한다.
    private val lock = Any()
    private var downloadJob: Job? = null

    @Volatile
    private var usePrefixCache = prefixCacheEnabled

    /** 추론 로그에 붙일 모델 정보. 처음 AVAILABLE이 되면 한 번 조회한다. */
    @Volatile
    private var modelInfo: PromptModelInfo? = null

    // 첫 호출(cold)과 재호출(warm)을 구분하기 위한 프로세스 내 요청 순번
    private val callCount = AtomicInteger(0)

    @Volatile
    private var warmedUp = false

    // 다운로드가 끝날 때마다 한 번 내보내는 이벤트(replay 없음: 구독 전에 끝난 결과는 받지 못한다).
    // tryEmit이 suspend 없이 성공하려면 버퍼가 필요하다. 다운로드는 동시에 하나만 진행되므로 1이면 충분하다.
    // emit(suspend) 대신 tryEmit을 쓰는 이유: 구독자가 처리할 때까지 downloadJob이 active로 남지 않게 한다.
    private val downloadResults = MutableSharedFlow<OnDeviceAiDownloadResult>(extraBufferCapacity = DOWNLOAD_RESULT_BUFFER)

    init {
        scope.launch { refreshStatus() }
        scope.launch {
            status.first { it == OnDeviceAiStatus.AVAILABLE }
            modelInfo = try {
                generator.modelInfo()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            // 지원 여부를 확인할 수 있으면 실패로 추정하지 않고 처음부터 정한다(확인 실패 시 시도해 본다).
            if (modelInfo?.cachingAvailable == false) usePrefixCache = false
        }
    }

    override fun getStatus(): StateFlow<OnDeviceAiStatus> = status.asStateFlow()

    override suspend fun refreshStatus() {
        if (downloadJob?.isActive == true) return
        val newStatus = fetchStatus()
        synchronized(lock) {
            // 확인하는 사이 다운로드가 시작됐다면 이전 상태로 덮어쓰지 않는다.
            if (downloadJob?.isActive == true) return
            status.value = newStatus
        }
        // 다른 경로로 이미 다운로드 중이면 완료 시점을 알기 위해 진행 상황을 구독한다.
        if (newStatus == OnDeviceAiStatus.DOWNLOADING) startDownload(resumed = true)
    }

    override fun startDownload() = startDownload(resumed = false)

    override fun getDownloadResults(): Flow<OnDeviceAiDownloadResult> = downloadResults.asSharedFlow()

    /** @param resumed 이미 진행 중인 다운로드를 구독하는 경우(실제 시작 시점을 모름) */
    private fun startDownload(resumed: Boolean) {
        synchronized(lock) {
            if (downloadJob?.isActive == true) return
            status.value = OnDeviceAiStatus.DOWNLOADING
            val startedAt = elapsedMillis()
            // 소요 시간은 끝난 시점(endedAt)까지만 센다. 그 뒤의 상태 확인(fetchStatus IPC)은 포함하지 않는다.
            fun completed(endedAt: Long = elapsedMillis()) =
                OnDeviceAiDownloadResult.Completed(endedAt - startedAt, resumed)

            fun failed(reason: String, endedAt: Long = elapsedMillis()) =
                OnDeviceAiDownloadResult.Failed(reason, endedAt - startedAt, resumed)

            downloadJob = scope.launch {
                var result: OnDeviceAiDownloadResult? = null
                try {
                    generator.download().collect { update ->
                        when (update) {
                            ModelDownloadUpdate.Completed -> {
                                result = completed()
                                status.value = fetchStatus()
                            }

                            is ModelDownloadUpdate.Failed -> {
                                status.value = OnDeviceAiStatus.DOWNLOADABLE
                                result = failed(
                                    update.errorCode?.let(OnDeviceAiDownloadResult.Failed::downloadError)
                                        ?: OnDeviceAiDownloadResult.Failed.UNKNOWN_ERROR
                                )
                            }

                            else -> Unit
                        }
                    }
                    // 완료/실패 신호 없이 Flow가 끝난 경우, 시스템의 실제 상태로 맞춘다.
                    val endedAt = elapsedMillis()
                    if (status.value == OnDeviceAiStatus.DOWNLOADING) status.value = fetchStatus()
                    if (result == null) {
                        result = if (status.value == OnDeviceAiStatus.AVAILABLE) completed(endedAt)
                        else failed(OnDeviceAiDownloadResult.Failed.ENDED_WITHOUT_RESULT, endedAt)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: PromptGenerationException) {
                    status.value = OnDeviceAiStatus.DOWNLOADABLE
                    result = failed(OnDeviceAiDownloadResult.Failed.downloadError(e.errorCode))
                } catch (e: Exception) {
                    status.value = OnDeviceAiStatus.DOWNLOADABLE
                    result = failed(OnDeviceAiDownloadResult.Failed.UNKNOWN_ERROR)
                }
                result?.let {
                    if (!downloadResults.tryEmit(it)) Napier.w("download result dropped: $it", tag = LOG_TAG)
                }
            }
        }
    }

    override suspend fun warmUp() {
        if (status.value != OnDeviceAiStatus.AVAILABLE) return
        try {
            generator.warmUp()
            warmedUp = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // warm up 실패는 추론 시 다시 로드되므로 무시한다.
        }
    }

    override suspend fun recommend(type: ConsumptionType, memo: String): CategoryRecommendResult {
        if (status.value != OnDeviceAiStatus.AVAILABLE) {
            return CategoryRecommendResult.Failure(CategoryRecommendResult.Failure.UNAVAILABLE)
        }
        val callIndex = callCount.incrementAndGet()
        val warmedUpBefore = warmedUp
        val trace = InferenceTrace()
        val result = try {
            val output = generate(CategoryRecommendPrompt.build(type, memo), trace)
            CategoryRecommendPrompt.parse(type, output.text)
                ?.let { CategoryRecommendResult.Success(it) }
                ?: CategoryRecommendResult.Failure(
                    reason = if (output.truncated) CategoryRecommendResult.Failure.MAX_TOKENS
                    else CategoryRecommendResult.Failure.PARSE_FAIL,
                    // temperature 0이라 같은 메모로 다시 돌려도 같은 결과가 나온다.
                    retry = RetryPolicy.ON_TEXT_CHANGE
                )
        } catch (e: CancellationException) {
            throw e
        } catch (e: PromptGenerationException) {
            // 기능을 쓸 수 없다는 오류면 상태를 다시 확인해 화면의 추천 모드도 맞춘다.
            if (e.type == PromptErrorType.UNAVAILABLE) scope.launch { refreshStatus() }
            CategoryRecommendResult.Failure(
                reason = CategoryRecommendResult.Failure.generationError(e.errorCode),
                retry = e.type.retryPolicy()
            )
        } catch (e: Exception) {
            CategoryRecommendResult.Failure(CategoryRecommendResult.Failure.UNKNOWN_ERROR)
        }
        val metrics = trace.toMetrics(callIndex = callIndex, warmedUp = warmedUpBefore, memoLength = memo.length)
        val outcome = when (result) {
            is CategoryRecommendResult.Success -> "success:${(result.category as Enum<*>).name}"
            is CategoryRecommendResult.Failure -> "fail:${result.reason}"
        }
        Napier.d("recommend type=$type outcome=$outcome metrics=$metrics", tag = LOG_TAG)
        return when (result) {
            is CategoryRecommendResult.Success -> result.copy(metrics = metrics)
            is CategoryRecommendResult.Failure -> result.copy(metrics = metrics)
        }
    }

    /**
     * prefix caching은 켠 경우([prefixCacheEnabled])에만 쓴다. 실험 기능이라 일부 기기에서만 동작한다.
     * 지원 여부는 modelInfo(cachingAvailable)로 먼저 정하고, prefix 캐시 처리 오류([PromptErrorType.CACHE])가 나면
     * 그때만 전체 prompt로 다시 시도하고 이후 prefix를 쓰지 않는다.
     * 다른 오류(BUSY 등 일시적인 실패 포함)는 prefix 문제가 아니므로 그대로 실패로 돌려준다.
     */
    private suspend fun generate(prompt: RecommendPrompt, trace: InferenceTrace): PromptOutput {
        if (usePrefixCache) {
            try {
                return trace.attempt(PrefixMode.ON) { generator.generate(prompt = prompt.memo, prefix = prompt.prefix) }
            } catch (e: PromptGenerationException) {
                if (e.type != PromptErrorType.CACHE) throw e
            }
            usePrefixCache = false
            return trace.attempt(PrefixMode.FALLBACK) { generator.generate(prompt.fullText) }
        }
        return trace.attempt(PrefixMode.OFF) { generator.generate(prompt.fullText) }
    }

    /** 추천 1회 동안의 generateContent 호출 시간을 모은다. prefix fallback이면 마지막 시도 기준이다. */
    private inner class InferenceTrace {
        private val startedAt = elapsedMillis()
        private var attemptStartedAt = startedAt
        private var endedAt = startedAt
        private var prefixMode = PrefixMode.OFF
        private var finishReason: String? = null
        var rawOutput: String? = null
            private set

        suspend fun attempt(mode: PrefixMode, block: suspend () -> PromptOutput): PromptOutput {
            prefixMode = mode
            finishReason = null
            rawOutput = null
            attemptStartedAt = elapsedMillis()
            try {
                return block().also {
                    finishReason = it.finishReason
                    rawOutput = it.text
                }
            } finally {
                endedAt = elapsedMillis()
            }
        }

        fun toMetrics(callIndex: Int, warmedUp: Boolean, memoLength: Int) = InferenceMetrics(
            modelName = modelInfo?.baseModelName,
            inferenceMillis = endedAt - attemptStartedAt,
            totalMillis = endedAt - startedAt,
            callIndex = callIndex,
            warmedUp = warmedUp,
            prefixMode = prefixMode,
            finishReason = finishReason,
            memoLength = memoLength,
            rawOutput = rawOutput
        )
    }

    private suspend fun fetchStatus(): OnDeviceAiStatus = try {
        when (generator.checkAvailability()) {
            PromptModelAvailability.AVAILABLE -> OnDeviceAiStatus.AVAILABLE
            PromptModelAvailability.DOWNLOADABLE -> OnDeviceAiStatus.DOWNLOADABLE
            PromptModelAvailability.DOWNLOADING -> OnDeviceAiStatus.DOWNLOADING
            PromptModelAvailability.UNAVAILABLE -> OnDeviceAiStatus.UNAVAILABLE
            PromptModelAvailability.ERROR -> OnDeviceAiStatus.ERROR
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        OnDeviceAiStatus.ERROR
    }
}

private const val LOG_TAG = "OnDeviceAI"
private const val DOWNLOAD_RESULT_BUFFER = 1

/** 생성 오류 종류별 재시도 정책 */
private fun PromptErrorType.retryPolicy(): RetryPolicy = when (this) {
    // 다음 트리거에서 다시 시도한다. CACHE는 fallback까지 실패한 경우라 일시적인 실패로 본다.
    PromptErrorType.TRANSIENT, PromptErrorType.CACHE -> RetryPolicy.NEXT_TRIGGER
    // temperature 0이라 같은 메모로는 같은 결과가 나오므로 메모가 바뀌었을 때만 다시 시도한다.
    PromptErrorType.INVALID_INPUT -> RetryPolicy.ON_TEXT_CHANGE
    // 기능을 쓸 수 없거나 할당량을 넘었으면 이 화면에서는 추론을 멈춘다.
    PromptErrorType.UNAVAILABLE, PromptErrorType.QUOTA -> RetryPolicy.STOP
    // background에서 들어간 요청은 바로 거절되므로 화면에 돌아왔을 때 다시 시도한다.
    PromptErrorType.BACKGROUND -> RetryPolicy.ON_FOREGROUND
}
