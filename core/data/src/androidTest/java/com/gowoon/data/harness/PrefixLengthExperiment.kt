package com.gowoon.data.harness

import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.GenAiException.ErrorCode
import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.PromptPrefix
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.createCachedContextRequest
import com.google.mlkit.genai.prompt.generateContentRequest
import com.gowoon.domain.ondevice.CategoryRecommendPrompt
import com.gowoon.model.record.ConsumptionType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.BufferedWriter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

/**
 * 3-1 추가: prefix 길이에 따라 prefix caching(자동 implicit / 명시 explicit) 이득이 어떻게 바뀌는가.
 *
 * 운영 prefix([CategoryRecommendPrompt]) 뒤에 같은 type의 라벨 예시(testset_v0 + edge_v0, few-shot 형태)를 붙여
 * [target] token까지 늘린다. 예시가 모자라면 반복한다. prefill 비용은 내용보다 token 수에 달려 있어 지연 측정에는
 * 반복이어도 되지만, 정확도는 운영 후보 prompt가 아니므로 참고로만 남긴다.
 *
 * 인자: -e target <token 수> (0이면 예시 없이 운영 prefix 그대로)
 *
 * 순서(실행 1회 = 길이 1개, 약 110회 호출)
 * 1. 모델 로드용 더미 추론(OFF) → 모델 로드 비용이 측정에 섞이지 않게 한다.
 * 2. 자동 캐시 비우기(clearImplicitCaches) + 이전 실행의 명시 캐시 삭제
 * 3. countTokens로 type별 prefix 길이를 [target]에 맞춘다(±5%).
 * 4. 명시 캐시 생성(caches.create) 시간
 * 5. 캐시 생성 첫 호출: 자동(miss라 이때 캐시가 만들어짐), 명시(만든 뒤 첫 사용)를 type별 1회씩
 * 6. 본 측정: real_v0 메모 30개(GOOD 15 / BAD 15 번갈아) × OFF·자동·명시. 순서는 메모마다 돌려 drift를 상쇄한다.
 * 7. 캐시 파일 크기(<files>/.mlkit_prefix_cache)
 *
 * 화면 꺼짐(error_30)·quota(error_9)가 나오면 결과가 오염되므로 바로 중단한다.
 * 결과: <files>/ondevice/results/<시각>_plen_<target>.csv
 */
@RunWith(AndroidJUnit4::class)
class PrefixLengthExperiment {

    private lateinit var writer: BufferedWriter
    private var target = 0
    private val prefixTokens = mutableMapOf<ConsumptionType, Int>()

    @Test
    fun run() {
        val args = InstrumentationRegistry.getArguments()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        target = args.getString("target")?.toInt() ?: 0
        val baseDir = File(context.filesDir, "ondevice")
        val examples = (readTestset(baseDir, "testset_v0.csv") + readTestset(baseDir, "testset_edge_v0.csv"))
            .filter { ANY !in it.expected && it.memo.length <= MAX_EXAMPLE_LENGTH }
        val memos = readTestset(baseDir, "testset_real_v0.csv").let { all ->
            val good = all.filter { it.type == ConsumptionType.GOOD }
            val bad = all.filter { it.type == ConsumptionType.BAD }
            (0 until MAIN_PER_TYPE + 1).flatMap { listOf(good[it], bad[it]) }
        }
        val runId = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val output = File(baseDir, "results/${runId}_plen_$target.csv").apply { parentFile?.mkdirs() }

        ActivityScenario.launch(HarnessActivity::class.java).use {
            output.bufferedWriter().use { w ->
                writer = w
                writer.appendLine(HarnessCsv.row(HEADER))
                runBlocking(Dispatchers.Default) {
                    val model = Generation.getClient()
                    try {
                        measure(model, examples, memos, File(context.filesDir, CACHE_DIR))
                    } finally {
                        model.close()
                    }
                }
            }
        }
        Log.i(LOG_TAG, "done output=${output.absolutePath}")
    }

    private suspend fun measure(model: GenerativeModel, examples: List<TestCase>, memos: List<TestCase>, cacheDir: File) {
        val types = ConsumptionType.entries
        // 1. 모델 로드
        call(model, "load", Mode.OFF, CategoryRecommendPrompt.build(ConsumptionType.GOOD, "").prefix, memos.last())

        // 2. 캐시 비우기
        model.clearImplicitCaches()
        model.caches.list().filter { it.name.startsWith(CACHE_NAME_PREFIX) }.forEach { model.caches.delete(it.name) }
        record("cache_cleared", null, null, null, 0, "ok", "files=${cacheFiles(cacheDir)}")

        // 3. 길이 맞추기
        val prefixes = types.associateWith { type -> fitPrefix(model, type, examples.filter { it.type == type }) }

        // 4. 명시 캐시 생성
        types.forEach { type ->
            val startedAt = now()
            model.caches.create(createCachedContextRequest(cacheName(type), PromptPrefix(prefixes.getValue(type))))
            record("explicit_create", Mode.EXPLICIT, type, null, now() - startedAt, "ok", "")
        }

        // 5. 캐시 생성 첫 호출(본 측정과 다른 메모 사용)
        val firstMemos = memos.takeLast(2)
        firstMemos.forEach { call(model, "first", Mode.IMPLICIT, prefixes.getValue(it.type), it) }
        firstMemos.forEach { call(model, "first", Mode.EXPLICIT, prefixes.getValue(it.type), it) }

        // 6. 본 측정
        memos.dropLast(2).forEachIndexed { index, memo ->
            val modes = Mode.entries.let { it.drop(index % it.size) + it.take(index % it.size) }
            modes.forEach { mode -> call(model, "main", mode, prefixes.getValue(memo.type), memo) }
        }

        // 7. 캐시 파일
        record("cache_files", null, null, null, 0, "ok", cacheFiles(cacheDir))
    }

    /** 예시 줄을 붙여 countTokens 기준 [target] ±5%로 맞춘다. 예시가 모자라면 반복한다. */
    private suspend fun fitPrefix(model: GenerativeModel, type: ConsumptionType, examples: List<TestCase>): String {
        val base = CategoryRecommendPrompt.build(type, "").prefix
        val baseTokens = countTokens(model, base)
        if (target <= baseTokens) {
            prefixTokens[type] = baseTokens
            record("fit", null, type, null, 0, "ok", "lines=0 tokens=$baseTokens base=$baseTokens")
            return base
        }
        val lines = examples.map { "- ${it.memo.replace('\n', ' ')} → ${it.expected.first()}" }
        fun withLines(count: Int) = base.replace(
            RECORD_HEADER,
            "[예시]\n" + (0 until count).joinToString("\n") { lines[it % lines.size] } + "\n\n" + RECORD_HEADER
        )
        val probe = SAMPLE_LINES
        val tokensPerLine = (countTokens(model, withLines(probe)) - baseTokens).toDouble() / probe
        var count = ceil((target - baseTokens) / tokensPerLine).toInt()
        var tokens = countTokens(model, withLines(count))
        repeat(FIT_ATTEMPTS) {
            if (tokens in (target * 0.95).toInt()..(target * 1.05).toInt()) return@repeat
            count = (count + ((target - tokens) / tokensPerLine).toInt()).coerceAtLeast(1)
            tokens = countTokens(model, withLines(count))
        }
        prefixTokens[type] = tokens
        record("fit", null, type, null, 0, "ok", "lines=$count tokens=$tokens base=$baseTokens per_line=${"%.1f".format(tokensPerLine)}")
        return withLines(count)
    }

    private suspend fun countTokens(model: GenerativeModel, text: String): Int =
        model.countTokens(generateContentRequest(TextPart(text)) {}).totalTokens

    private suspend fun call(model: GenerativeModel, step: String, mode: Mode, prefix: String, memo: TestCase) {
        val request: GenerateContentRequest = when (mode) {
            Mode.OFF -> request(prefix + memo.memo)
            Mode.IMPLICIT -> request(memo.memo) { promptPrefix = PromptPrefix(prefix) }
            Mode.EXPLICIT -> request(memo.memo) { cachedContextName = cacheName(memo.type) }
        }
        val startedAt = now()
        try {
            val text = model.generateContent(request).candidates.firstOrNull()?.text?.trim().orEmpty()
            val code = CategoryRecommendPrompt.parse(memo.type, text)?.let { (it as Enum<*>).name }
            record(step, mode, memo.type, memo, now() - startedAt, "ok", "out=$text code=$code")
        } catch (e: GenAiException) {
            record(step, mode, memo.type, memo, now() - startedAt, "error_${e.errorCode}", e.message.orEmpty())
            if (e.errorCode == ErrorCode.BACKGROUND_USE_BLOCKED || e.errorCode == ErrorCode.BUSY) throw e
        }
    }

    private fun request(text: String, block: GenerateContentRequest.Builder.() -> Unit = {}) =
        generateContentRequest(TextPart(text)) {
            block()
            temperature = 0f
            topK = 1
            maxOutputTokens = 10
        }

    private fun cacheName(type: ConsumptionType) = "${CACHE_NAME_PREFIX}${type.name.lowercase()}_$target"

    private fun cacheFiles(dir: File): String =
        dir.listFiles()?.sortedBy { it.name }?.joinToString(" ") { "${it.name}:${it.length()}" } ?: "none"

    private fun readTestset(baseDir: File, name: String) = HarnessCsv.readTestset(File(baseDir, "testsets/$name"))

    private fun record(step: String, mode: Mode?, type: ConsumptionType?, memo: TestCase?, millis: Long, outcome: String, detail: String) {
        val row = listOf(
            target, type?.let { prefixTokens[it] }, step, mode?.value, type?.name, memo?.id,
            memo?.expected?.joinToString("|"), millis, outcome, detail
        )
        Log.i(LOG_TAG, row.joinToString(" "))
        writer.appendLine(HarnessCsv.row(row))
        writer.flush()
    }

    private fun now() = System.nanoTime() / 1_000_000

    private enum class Mode(val value: String) { OFF("off"), IMPLICIT("implicit"), EXPLICIT("explicit") }

    private companion object {
        const val LOG_TAG = "OnDevicePrefixLength"
        const val CACHE_DIR = ".mlkit_prefix_cache"
        const val CACHE_NAME_PREFIX = "plen_"
        const val RECORD_HEADER = "[기록]\n"
        const val ANY = "*"
        const val MAX_EXAMPLE_LENGTH = 60
        const val MAIN_PER_TYPE = 15
        const val SAMPLE_LINES = 20
        const val FIT_ATTEMPTS = 3
        val HEADER = listOf(
            "target_tokens", "prefix_tokens", "step", "mode", "type", "id", "expected", "millis", "outcome", "detail"
        )
    }
}
