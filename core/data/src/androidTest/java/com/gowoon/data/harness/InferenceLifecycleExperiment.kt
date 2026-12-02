package com.gowoon.data.harness

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 1-2 실험: 추론 취소 · 동시 요청 · background 전환 시 SDK/AICore 동작.
 *
 * 앱 경로(maxOutputTokens 10)는 0.3초 안에 끝나 도중 개입이 어려우므로,
 * SDK를 직접 호출해 긴 생성(maxOutputTokens [LONG_TOKENS])을 만들어 관찰한다.
 *
 * 인자: repeat(취소 실험 반복, 기본 3), cancelAfter(취소 시점 ms, 기본 300), only=background(E만 실행)
 * 결과: <files>/ondevice/results/<시각>_lifecycle.csv (experiment,iter,step,millis,outcome,detail)
 */
@RunWith(AndroidJUnit4::class)
class InferenceLifecycleExperiment {

    private lateinit var writer: java.io.BufferedWriter

    @Test
    fun run() {
        val args = InstrumentationRegistry.getArguments()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repeatCount = args.getString("repeat")?.toInt() ?: 3
        val cancelAfter = args.getString("cancelAfter")?.toLong() ?: 300L
        val backgroundOnly = args.getString("only") == "background"

        val runId = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val output = File(context.filesDir, "ondevice/results/${runId}_lifecycle.csv").apply { parentFile?.mkdirs() }

        ActivityScenario.launch(HarnessActivity::class.java).use {
            output.bufferedWriter().use { w ->
                writer = w
                writer.appendLine(HarnessCsv.row(listOf("experiment", "iter", "step", "millis", "outcome", "detail")))
                val model = Generation.getClient()
                runBlocking(Dispatchers.Default) {
                    model.warmup()
                    short(model, "warm", 0, "first") // 첫 호출 지연을 실험에서 빼기 위해 한 번 버린다.
                    if (!backgroundOnly) runForegroundExperiments(model, repeatCount, cancelAfter)

                    // E1. 홈 버튼으로 프로세스를 background로 보낸 뒤 요청
                    // (moveToState(CREATED)는 같은 프로세스의 Activity를 위에 띄우는 방식이라 프로세스가 foreground로 남는다.)
                    pressHome()
                    delay(1_000)
                    short(model, "E1_home", 0, "short_after_1s")
                    delay(5_000)
                    short(model, "E1_home", 0, "short_after_6s")
                    bringToFront(context)
                    delay(1_000)
                    short(model, "E1_home", 0, "short_after_return")

                    // E2. 긴 요청 도중 홈 버튼
                    coroutineScope {
                        val longJob = async { long(model, "E2_home_during", 0, "long") }
                        delay(cancelAfter)
                        pressHome()
                        record("E2_home_during", 0, "pressed_home", 0, "ok", "")
                        longJob.await()
                    }
                    bringToFront(context)
                    delay(1_000)
                    short(model, "E2_home_during", 0, "short_after_return")
                }
                model.close()
                Log.i(LOG_TAG, "done output=${output.absolutePath}")
            }
        }
    }

    /** A~D: 취소·동시 요청 */
    private suspend fun runForegroundExperiments(model: GenerativeModel, repeatCount: Int, cancelAfter: Long) = coroutineScope {
        // A. 짧은 요청 baseline
        repeat(5) { short(model, "A_baseline", it, "short") }

        // B. 긴 요청 자체의 소요 시간
        repeat(2) { long(model, "B_long", it, "long") }

        // C. 긴 요청을 도중에 취소하고 바로 짧은 요청
        repeat(repeatCount) { i ->
            val startedAt = now()
            val job = launch { long(model, "C_cancel", i, "long_cancelled") }
            delay(cancelAfter)
            val cancelAt = now()
            job.cancelAndJoin()
            record("C_cancel", i, "cancel_return", now() - cancelAt, "returned", "after=${cancelAt - startedAt}ms")
            short(model, "C_cancel", i, "short_after_cancel")
            // AICore가 취소된 생성을 계속 돌리는지 보기 위해 시간을 두고 한 번 더 잰다.
            delay(3_000)
            short(model, "C_cancel", i, "short_after_3s")
        }

        // D1. 짧은 요청 3개 동시
        concurrent(model, "D1_parallel3", 3)
        // D2. 짧은 요청 10개 동시(BUSY 유도)
        concurrent(model, "D2_burst10", 10)
        // D3. 긴 요청 진행 중 짧은 요청
        coroutineScope {
            val longJob = async { long(model, "D3_long_short", 0, "long") }
            delay(cancelAfter)
            short(model, "D3_long_short", 0, "short_during_long")
            longJob.await()
        }
    }

    private suspend fun concurrent(model: GenerativeModel, experiment: String, count: Int) = coroutineScope {
        (0 until count).map { i -> async { short(model, experiment, i, "short") } }.awaitAll()
    }

    private suspend fun short(model: GenerativeModel, experiment: String, iter: Int, step: String) =
        generate(model, experiment, iter, step, SHORT_PROMPT, SHORT_TOKENS)

    private suspend fun long(model: GenerativeModel, experiment: String, iter: Int, step: String) =
        generate(model, experiment, iter, step, LONG_PROMPT, LONG_TOKENS)

    private suspend fun generate(
        model: GenerativeModel, experiment: String, iter: Int, step: String, prompt: String, tokens: Int
    ) {
        val request = generateContentRequest(TextPart(prompt)) {
            temperature = 0f
            topK = 1
            maxOutputTokens = tokens
        }
        val startedAt = now()
        try {
            val candidate = model.generateContent(request).candidates.firstOrNull()
            record(experiment, iter, step, now() - startedAt, "ok", "finish=${candidate?.finishReason} chars=${candidate?.text?.length}")
        } catch (e: CancellationException) {
            record(experiment, iter, step, now() - startedAt, "cancelled", "")
            throw e
        } catch (e: GenAiException) {
            record(experiment, iter, step, now() - startedAt, "error_${e.errorCode}", e.message.orEmpty())
        } catch (e: Exception) {
            record(experiment, iter, step, now() - startedAt, "exception", "${e::class.simpleName}: ${e.message}")
        }
    }

    private fun pressHome() {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("input keyevent KEYCODE_HOME").close()
    }

    private fun bringToFront(context: Context) {
        context.startActivity(
            Intent(context, HarnessActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        )
    }

    @Synchronized
    private fun record(experiment: String, iter: Int, step: String, millis: Long, outcome: String, detail: String) {
        val row = listOf(experiment, iter, step, millis, outcome, detail)
        Log.i(LOG_TAG, row.joinToString(" "))
        writer.appendLine(HarnessCsv.row(row))
        writer.flush()
    }

    private fun now() = System.nanoTime() / 1_000_000

    companion object {
        private const val LOG_TAG = "OnDeviceLifecycle"
        private const val SHORT_TOKENS = 10
        private const val LONG_TOKENS = 256
        private const val SHORT_PROMPT = "다음 메모의 감정을 한 단어 영어로 답해: 퇴근하고 반신욕 했더니 개운했다"
        private const val LONG_PROMPT = "가계부 앱을 쓰는 사람의 하루를 주제로 한국어로 긴 이야기를 자세하게 써줘."
    }
}
