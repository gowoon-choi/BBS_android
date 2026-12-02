package com.gowoon.data.harness

import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.gowoon.domain.ondevice.CategoryRecommendPrompt
import com.gowoon.model.record.activeCategories
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 3-4 B 트랙: 앱에 직접 넣는 모델(LiteRT-LM)로 같은 테스트셋·프롬프트·파서를 돌려 양자화 영향을 본다.
 * AICore(Gemini Nano)와 달리 모델이 테스트 앱 프로세스 안에서 돈다.
 *
 * 인자(-e key value)
 * - model: <files>/models/ 아래 파일명 (.litertlm 또는 .task). adb로 넣은 외부 저장소 파일은 앱이 못 읽어서
 *   `adb push` → /data/local/tmp 또는 외부 경로 → `run-as com.gowoon.data.test cp ... files/models/`로 넣는다.
 * - backend: cpu | gpu (기본 cpu). Gemma3-1B-IT .task의 블록 int4는 GPU에서 엔진 생성 실패(zero point dtype 미지원) → 품질 비교는 CPU로 통일
 * - testset: 기본 testset_v0.csv, limit: 앞에서부터 N개만(기본 전체)
 * - label: 결과 파일명
 * - max_tokens: 엔진 최대 token(입력+출력, 기본 1280 = ekv1280)
 * - constrained: true면 출력을 해당 type의 카테고리 코드 중 하나로 제약(정규식 제약 디코딩, 기본 false)
 *
 * 생각 모드(Qwen3 계열 thinking)는 항상 끈다. 켜면 답 전에 추론 글이 나와 출력 16 token에서 잘린다.
 *
 * 조건은 운영과 같게 둔다: CategoryRecommendPrompt 전체 prompt(prefix 없이) → 같은 파서. greedy(topK 1), 출력 최대 16 token.
 * 대화 형식(chat template)은 모델 파일 메타데이터를 쓰는 Conversation API에 맡긴다. 기록마다 새 Conversation(이전 맥락 없음).
 *
 * 결과: <files>/ondevice/results/<시각>_<label>.csv
 */
// getBenchmarkInfo(prefill/decode token 수·속도)가 실험 API라 opt-in한다.
@OptIn(ExperimentalApi::class)
@RunWith(AndroidJUnit4::class)
class LocalLlmHarness {

    @Test
    fun run() {
        val args = InstrumentationRegistry.getArguments()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val modelName = requireNotNull(args.getString("model")) { "-e model 필요" }
        val backendArg = args.getString("backend") ?: "cpu"
        val testsetName = args.getString("testset") ?: "testset_v0.csv"
        val limit = args.getString("limit")?.toInt()
        val label = args.getString("label") ?: "local"
        val maxTokens = args.getString("max_tokens")?.toInt() ?: 1280
        val constrained = args.getString("constrained")?.toBoolean() ?: false

        val modelFile = File(context.filesDir, "models/$modelName")
        require(modelFile.exists()) { "모델 없음: ${modelFile.absolutePath}" }
        val baseDir = File(context.filesDir, "ondevice")
        val testset = HarnessCsv.readTestset(File(baseDir, "testsets/$testsetName")).let { if (limit != null) it.take(limit) else it }
        val runId = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val output = File(baseDir, "results/${runId}_$label.csv").apply { parentFile?.mkdirs() }

        val backend = when (backendArg) {
            "gpu" -> Backend.GPU()
            else -> Backend.CPU()
        }
        // prefill/decode token 수·속도를 Conversation.getBenchmarkInfo()로 받으려면 엔진 생성 전에 켜야 한다.
        ExperimentalFlags.enableBenchmark = true
        ExperimentalFlags.enableConversationConstrainedDecoding = constrained
        val pssBefore = pssKb()
        val initStartedAt = now()
        val engine = Engine(EngineConfig(modelFile.absolutePath, backend, maxNumTokens = maxTokens, cacheDir = context.cacheDir.absolutePath))
        engine.initialize()
        val initMillis = now() - initStartedAt
        val pssAfterInit = pssKb()
        Log.i(LOG_TAG, "init model=$modelName backend=$backendArg init_ms=$initMillis pss_kb=$pssBefore→$pssAfterInit")

        output.bufferedWriter().use { writer ->
            writer.appendLine(HarnessCsv.row(HEADER))
            engine.use {
                testset.forEachIndexed { index, case ->
                    val prompt = CategoryRecommendPrompt.build(case.type, case.memo).fullText
                    val conversation = engine.createConversation(
                        ConversationConfig(
                            samplerConfig = SamplerConfig(1, 1.0, 0.0, 0),
                            maxOutputToken = MAX_OUTPUT_TOKENS,
                            thinkingConfig = ThinkingConfig(false)
                        )
                    )
                    val startedAt = now()
                    val (raw, error) = try {
                        val message = if (constrained) {
                            val codes = case.type.activeCategories().joinToString("|") { (it as Enum<*>).name }
                            conversation.sendMessage(prompt, responseFormat = ResponseFormat.regex("($codes)"))
                        } else {
                            conversation.sendMessage(prompt)
                        }
                        message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text } to null
                    } catch (e: Exception) {
                        "" to "${e::class.simpleName}: ${e.message}"
                    }
                    val millis = now() - startedAt
                    val bench = runCatching { conversation.getBenchmarkInfo() }.getOrNull()
                    conversation.close()
                    val predicted = CategoryRecommendPrompt.parse(case.type, raw)?.let { (it as Enum<*>).name }
                    val correct = predicted != null && (ANY in case.expected || predicted in case.expected)
                    writer.appendLine(
                        HarnessCsv.row(
                            listOf(
                                runId, label, modelName, backendArg, constrained, index + 1, case.id, case.type.name,
                                case.expected.joinToString("|"), case.tags.joinToString("|"), predicted, if (correct) 1 else 0,
                                if (error != null) "error" else if (predicted == null) "parse_fail" else null,
                                raw.trim(), millis, bench?.lastPrefillTokenCount, bench?.lastPrefillTokensPerSecond,
                                bench?.lastDecodeTokenCount, bench?.lastDecodeTokensPerSecond, bench?.timeToFirstTokenInSecond,
                                initMillis, pssBefore, pssAfterInit, if (index == testset.lastIndex) pssKb() else null,
                                thermalStatus(context), error
                            )
                        )
                    )
                    writer.flush()
                }
            }
        }
        Log.i(LOG_TAG, "done output=${output.absolutePath}")
    }

    /** CPU를 오래 쓰면 발열로 느려질 수 있어 정밀도 간 지연 비교가 왜곡되지 않았는지 확인용 */
    private fun thermalStatus(context: android.content.Context): Int? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) context.getSystemService(PowerManager::class.java).currentThermalStatus else null

    private fun pssKb(): Int = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss

    private fun now() = System.nanoTime() / 1_000_000

    private companion object {
        const val LOG_TAG = "LocalLlmHarness"
        const val ANY = "*"
        const val MAX_OUTPUT_TOKENS = 16
        val HEADER = listOf(
            "run_id", "label", "model", "backend", "constrained", "call_index", "id", "type", "expected", "tags", "predicted", "correct",
            "fail_reason", "raw_output", "inference_ms", "prefill_tokens", "prefill_tps", "decode_tokens", "decode_tps",
            "ttft_s", "init_ms", "pss_before_kb", "pss_after_init_kb", "pss_end_kb", "thermal_status", "error"
        )
    }
}
