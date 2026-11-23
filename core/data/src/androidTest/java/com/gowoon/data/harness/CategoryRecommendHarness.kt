package com.gowoon.data.harness

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gowoon.data.repository.CategoryRecommendRepositoryImpl
import com.gowoon.genai.OnDevicePromptGenerator
import com.gowoon.genai.PromptPreference
import com.gowoon.genai.PromptReleaseStage
import com.gowoon.model.ondevice.CategoryRecommendResult
import com.gowoon.model.ondevice.OnDeviceAiStatus
import com.gowoon.model.record.ConsumptionType
import com.gowoon.model.record.activeCategories
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 온디바이스 카테고리 추천 평가 하네스.
 *
 * 테스트셋 CSV를 실제 추론 경로(CategoryRecommendRepositoryImpl.recommend)로 일괄 실행하고
 * 결과를 CSV로 남긴다. `am instrument` 1회 = 테스트 프로세스 1개라서 실행마다 앱 쪽은 cold 상태로 시작한다.
 *
 * 인자(-e key value)
 * - testset: 테스트셋 파일명 (기본 testset_v0.csv, 위치: <files>/ondevice/testsets/)
 * - repeat: 테스트셋 반복 횟수 (기본 1)
 * - warmup: 시작 전에 warmUp 호출 여부 (기본 true)
 * - stage: stable | preview (기본 stable)
 * - preference: full | fast (기본 full)
 * - label: 결과 파일명에 붙일 실험 이름 (기본 run)
 * - truncate: 메모를 앞에서부터 N%까지만 잘라 추론할 비율 목록 (예: 30,50,70,90,100, 기본 100)
 *   부분 입력 결과와 전체 입력 결과 비교(2-4)용. 앱의 최소 글자 수와 상관없이 잘린 그대로 추론한다.
 * - prefix: on | off (기본 on). 운영 앱과 같은 조건은 `-e prefix off`(4-1 회귀 루틴 기준). on이면 repository의 prefix caching을 켜고(운영 기본은 끔), off면 전체 prompt로 추론한다.
 *   변형 프롬프트는 generator가 prefix를 다시 나누므로 CSV prefix_mode 대신 prefix_arg 열로 구분한다.
 * - prompt: current | korean | guide_v2 (기본 current). 2-3 프롬프트 비교용 변형([PromptVariants]).
 *   korean은 한글 이름 출력을 코드로 바꿔 기록하므로 raw_output이 코드로 남는다(이름이 정확히 일치하지 않으면 원문).
 *   structured는 current 프롬프트 + @Generable enum 제약 출력([StructuredPromptGenerator]). 기기가 지원하지 않으면 실패로 끝난다.
 * - schema_in_prompt: true | false (기본 true, structured에서만). SDK가 스키마 설명을 prompt에 붙일지.
 *
 * 테스트셋 expected가 `*`이면 정답이 없는 입력으로 보고, 유효한 카테고리가 나오면 정답으로 센다(2-2 엣지케이스).
 *
 * 결과: <files>/ondevice/results/<시각>_<label>.csv
 * <files> = 테스트 APK 내부 저장소(/data/data/com.gowoon.data.test/files).
 * shell이 만든 외부 저장소 파일은 앱이 읽지 못하므로 `adb shell run-as com.gowoon.data.test`로 넣고 꺼낸다.
 */
@RunWith(AndroidJUnit4::class)
class CategoryRecommendHarness {

    @Test
    fun run() {
        val args = InstrumentationRegistry.getArguments()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val testsetName = args.getString("testset") ?: "testset_v0.csv"
        val repeatCount = args.getString("repeat")?.toInt() ?: 1
        val warmUp = args.getString("warmup")?.toBoolean() ?: true
        val stage = PromptReleaseStage.valueOf((args.getString("stage") ?: "stable").uppercase())
        val preference = PromptPreference.valueOf((args.getString("preference") ?: "full").uppercase())
        val label = args.getString("label") ?: "run"
        val truncates = (args.getString("truncate") ?: "100").split(',').map { it.trim().toInt() }
        val prefixArg = args.getString("prefix") ?: "on"
        val promptArg = args.getString("prompt") ?: PromptVariant.CURRENT.value
        val structured = promptArg == STRUCTURED
        val schemaInPrompt = args.getString("schema_in_prompt")?.toBoolean() ?: true

        val baseDir = File(context.filesDir, "ondevice")
        val testset = HarnessCsv.readTestset(File(baseDir, "testsets/$testsetName"))
        val runId = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val output = File(baseDir, "results/${runId}_$label.csv").apply { parentFile?.mkdirs() }

        // AICore는 foreground 앱의 추론만 허용하므로 실행 내내 화면을 띄워 둔다.
        ActivityScenario.launch(HarnessActivity::class.java).use {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                runBlocking {
                    val generator = OnDevicePromptGenerator(stage, preference)
                    val prefixOn = prefixArg != "off"
                    val repository = CategoryRecommendRepositoryImpl(
                        when {
                            structured -> StructuredPromptGenerator(generator, stage, preference, prefixOn, schemaInPrompt)
                            // current는 운영과 같은 경로: repository가 prefixCacheEnabled에 따라 prefix를 나눠 보낸다.
                            promptArg != PromptVariant.CURRENT.value ->
                                PromptVariantGenerator(generator, PromptVariant.of(promptArg), prefixOn)
                            else -> generator
                        },
                        scope,
                        // 운영 기본은 prefix caching 끔. prefix=on 실험은 repository의 prefix 경로(fallback 포함)를 그대로 탄다.
                        prefixCacheEnabled = prefixOn
                    )
                    val status = withTimeout(STATUS_TIMEOUT_MILLIS) {
                        repository.getStatus().first { it != OnDeviceAiStatus.CHECKING }
                    }
                    assertEquals("모델을 쓸 수 없는 상태", OnDeviceAiStatus.AVAILABLE, status)

                    val modelInfo = generator.modelInfo()
                    if (structured) {
                        assertEquals("structured output 미지원 기기", true, modelInfo.structuredOutputAvailable)
                        ConsumptionType.entries.forEach { type ->
                            assertEquals(
                                "@Generable enumValues와 activeCategories 불일치",
                                type.activeCategories().map { (it as Enum<*>).name },
                                STRUCTURED_CODES.getValue(type)
                            )
                        }
                    }
                    val env = listOf(
                        modelInfo.baseModelName, modelInfo.releaseStage, modelInfo.preference,
                        Build.MODEL, aiCoreVersion(context)
                    )
                    // 실제로 보낸 변형 prefix를 확인할 수 있게 남긴다.
                    val logVariant = if (structured) PromptVariant.CURRENT else PromptVariant.of(promptArg)
                    ConsumptionType.entries.forEach { type ->
                        Log.i(LOG_TAG, "prompt=$promptArg type=$type prefix=\n${PromptVariants.prefix(logVariant, type)}")
                    }
                    if (warmUp) repository.warmUp()

                    output.bufferedWriter().use { writer ->
                        writer.appendLine(HarnessCsv.row(HEADER))
                        var correct = 0
                        var total = 0
                        repeat(repeatCount) { round ->
                            testset.forEach { case -> truncates.forEach { percent ->
                                val input = case.memo.truncatedTo(percent)
                                val result = repository.recommend(case.type, input)
                                val metrics = result.metrics
                                val predicted = (result as? CategoryRecommendResult.Success)
                                    ?.let { (it.category as Enum<*>).name }
                                val isCorrect = predicted != null &&
                                    (ANY_CATEGORY in case.expected || predicted in case.expected)
                                total++
                                if (isCorrect) correct++
                                writer.appendLine(
                                    HarnessCsv.row(
                                        listOf(
                                            runId, label, round + 1, case.id, case.type.name,
                                            case.expected.joinToString("|"), case.tags.joinToString("|"),
                                            predicted, if (isCorrect) 1 else 0,
                                            (result as? CategoryRecommendResult.Failure)?.reason,
                                            metrics?.rawOutput, metrics?.finishReason,
                                            metrics?.inferenceMillis, metrics?.totalMillis, metrics?.callIndex,
                                            metrics?.warmedUp, metrics?.prefixMode?.value, case.memo.length,
                                            percent, input.length, prefixArg
                                        ) + env + thermalStatus(context) + promptArg +
                                        (if (structured) schemaInPrompt else null)
                                    )
                                )
                                writer.flush()
                            } }
                        }
                        Log.i(LOG_TAG, "done label=$label model=${modelInfo.baseModelName} accuracy=$correct/$total output=${output.absolutePath}")
                    }
                }
            } finally {
                scope.cancel()
            }
        }
    }

    /** 앞에서부터 [percent]%까지 자른다(올림). 100이면 원문 그대로 */
    private fun String.truncatedTo(percent: Int): String =
        if (percent >= 100) this else take((length * percent + 99) / 100)

    private fun aiCoreVersion(context: Context): String? = runCatching {
        context.packageManager.getPackageInfo(AICORE_PACKAGE, 0).versionName
    }.getOrNull()

    private fun thermalStatus(context: Context): Int? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.getSystemService(PowerManager::class.java).currentThermalStatus
        } else {
            null
        }

    companion object {
        private const val LOG_TAG = "OnDeviceHarness"
        private const val AICORE_PACKAGE = "com.google.android.aicore"
        private const val STATUS_TIMEOUT_MILLIS = 30_000L
        private const val ANY_CATEGORY = "*"
        private const val STRUCTURED = "structured"

        private val HEADER = listOf(
            "run_id", "label", "round", "id", "type", "expected", "tags",
            "predicted", "correct", "fail_reason", "raw_output", "finish_reason",
            "inference_ms", "total_ms", "call_index", "warmed_up", "prefix_mode", "memo_length",
            "truncate_percent", "input_length", "prefix_arg",
            "model_name", "release_stage", "preference", "device", "aicore_version", "thermal_status",
            "prompt_arg", "schema_in_prompt"
        )
    }
}
