package com.gowoon.data.harness

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.Process
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.PromptPrefix
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.gowoon.domain.ondevice.CategoryRecommendPrompt
import com.gowoon.model.record.ConsumptionType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Phase 3 성능·리소스 실험. SDK를 직접 호출한다(앱과 같은 요청 설정: temperature 0, topK 1, maxOutputTokens 10).
 *
 * 인자 mode
 * - first (3-1): 프로세스 첫 추론 지연 원인 분리. `am instrument` 1회 = 1 시나리오.
 *   scenario = warm_on | warm_off | nowarm_on | warm_wait_on | warm_two_type | two_clients
 *   aicore = cold(시작 전에 AICore 프로세스를 force-stop) | warm(기본)
 * - warm (3-1): warm 상태에서 testset_v0 메모마다 prefix ON/OFF를 번갈아 추론해 지연 분포를 본다.
 * - memory (3-2): 시점별 앱·AICore 메모리. AICore를 force-stop한 상태에서 시작한다.
 * - thermal (3-3): 연속 추론 중 지연·thermal·배터리 온도·AICore CPU 시간 변화.
 * - unload (3-2 추가): close 없이 앱 상태가 바뀔 때 AICore가 모델을 내리는가.
 *   scenario = background: 홈으로 나가 10분 동안 메모리를 재고, 돌아와 첫 추론 지연(모델 재로드 여부)을 본다.
 *   scenario = foreground_idle: background 대조군. 화면을 띄운 채 12분 동안 메모리를 재고 다시 추론한다.
 *   scenario = process_death: 추론 후 close 없이 끝낸다. instrumentation 종료로 앱 프로세스가 죽은 뒤의
 *   AICore 메모리는 기기 쪽 스크립트(docs/ondevice/scripts/unload_process_death.sh)가 잰다.
 *
 * 결과: <files>/ondevice/results/<시각>_perf_<mode>.csv (mode,scenario,aicore,step,millis,outcome,detail)
 */
@RunWith(AndroidJUnit4::class)
class PerformanceExperiment {

    private lateinit var writer: java.io.BufferedWriter
    private lateinit var context: Context
    private var scenario = ""
    private var aiCoreState = ""
    private var mode = ""
    private var memoIndex = 0

    @Test
    fun run() {
        val args = InstrumentationRegistry.getArguments()
        context = InstrumentationRegistry.getInstrumentation().targetContext
        mode = args.getString("mode") ?: "first"
        scenario = args.getString("scenario") ?: "-"
        aiCoreState = args.getString("aicore") ?: "warm"
        val runId = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val output = File(context.filesDir, "ondevice/results/${runId}_perf_$mode.csv").apply { parentFile?.mkdirs() }

        ActivityScenario.launch(HarnessActivity::class.java).use {
            output.bufferedWriter().use { w ->
                writer = w
                writer.appendLine(HarnessCsv.row(listOf("mode", "scenario", "aicore", "step", "millis", "outcome", "detail")))
                runBlocking(Dispatchers.Default) {
                    when (mode) {
                        "first" -> firstCall()
                        "warm" -> warmDistribution()
                        "memory" -> memory()
                        "thermal" -> thermal()
                        "unload" -> unload()
                        else -> error("unknown mode $mode")
                    }
                }
                Log.i(LOG_TAG, "done output=${output.absolutePath}")
            }
        }
    }

    // region 3-1
    private suspend fun firstCall() {
        if (aiCoreState == "cold") stopAiCore()
        val model = timed("get_client") { Generation.getClient() }
        when (scenario) {
            "warm_on" -> {
                warmUp(model)
                infer(model, "first", prefix = true)
                infer(model, "second", prefix = true)
                infer(model, "third_off", prefix = false)
            }
            "warm_off" -> {
                warmUp(model)
                infer(model, "first", prefix = false)
                infer(model, "second", prefix = false)
                // prefix 없이 이미 한 번 추론한 뒤의 첫 prefix 호출 = prefix 캐시 생성 비용
                infer(model, "third_on", prefix = true)
                infer(model, "fourth_on", prefix = true)
            }
            "nowarm_on" -> {
                infer(model, "first", prefix = true)
                infer(model, "second", prefix = true)
            }
            "warm_wait_on" -> {
                warmUp(model)
                delay(WAIT_AFTER_WARMUP_MILLIS)
                infer(model, "first", prefix = true)
                infer(model, "second", prefix = true)
            }
            "warm_two_type" -> {
                warmUp(model)
                infer(model, "first_bad", prefix = true, type = ConsumptionType.BAD)
                infer(model, "first_good", prefix = true, type = ConsumptionType.GOOD)
                infer(model, "second_good", prefix = true, type = ConsumptionType.GOOD)
            }
            "two_clients" -> {
                warmUp(model)
                infer(model, "first_c1", prefix = true)
                val second = timed("get_client2") { Generation.getClient() }
                infer(second, "first_c2", prefix = true)
                infer(second, "second_c2", prefix = true)
                second.close()
            }
            else -> error("unknown scenario $scenario")
        }
        model.close()
    }

    private suspend fun warmDistribution() {
        val model = Generation.getClient()
        warmUp(model)
        // 첫 호출 영향은 버린다(prefix ON/OFF 각각 첫 사용).
        infer(model, "discard_on", prefix = true)
        infer(model, "discard_off", prefix = false)
        val testset = HarnessCsv.readTestset(File(context.filesDir, "ondevice/testsets/testset_v0.csv"))
        testset.forEachIndexed { i, case ->
            val order = if (i % 2 == 0) listOf(true, false) else listOf(false, true)
            order.forEach { prefix ->
                infer(
                    model, if (prefix) "on" else "off", prefix = prefix, type = case.type, memo = case.memo,
                    extra = "id=${case.id} len=${case.memo.length} tag=${case.tags.joinToString("|")}"
                )
            }
        }
        model.close()
    }
    // endregion

    // region 3-2
    private suspend fun memory() {
        stopAiCore()
        snapshot("aicore_stopped")
        val model = Generation.getClient()
        snapshot("get_client")
        model.checkStatus()
        snapshot("check_status")
        warmUp(model)
        snapshot("warmup")
        infer(model, "first", prefix = true)
        snapshot("first_inference")
        repeat(10) { infer(model, "repeat_$it", prefix = true) }
        snapshot("after_11_inferences")
        // close 없이 foreground에서 대기: AICore가 스스로 모델을 내리는가
        repeat(IDLE_SAMPLES) {
            delay(SAMPLE_INTERVAL_MILLIS)
            snapshot("idle_${(it + 1) * SAMPLE_INTERVAL_MILLIS / 1000}s")
        }
        infer(model, "after_idle", prefix = true)
        snapshot("after_idle_inference")
        model.close()
        snapshot("close")
        repeat(4) {
            delay(SAMPLE_INTERVAL_MILLIS)
            snapshot("closed_${(it + 1) * SAMPLE_INTERVAL_MILLIS / 1000}s")
        }
        // close 후 새 client로 다시 추론하면 모델을 다시 올리는가
        val again = Generation.getClient()
        infer(again, "new_client_after_close", prefix = true)
        snapshot("new_client_inference")
        again.close()
    }

    private fun snapshot(step: String) {
        val app = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
        val aiCore = aiCoreMemory()
        record(
            step, 0, "mem",
            "app_pss_kb=${app.totalPss} app_native_kb=${app.nativePss} importance=${importance()} " +
                "aicore_pid=${aiCorePid() ?: "none"} $aiCore"
        )
    }

    /** dumpsys meminfo의 TOTAL PSS·Graphics·Native Heap·SWAP (KB) */
    private fun aiCoreMemory(): String {
        val pid = aiCorePid() ?: return "aicore_pss_kb=0"
        val text = shell("dumpsys meminfo $pid")
        fun pick(regex: Regex) = regex.find(text)?.groupValues?.get(1) ?: "?"
        return "aicore_pss_kb=${pick(Regex("TOTAL PSS:\\s+(\\d+)"))} " +
            "aicore_graphics_kb=${pick(Regex("Graphics:\\s+(\\d+)"))} " +
            "aicore_native_kb=${pick(Regex("Native Heap:\\s+(\\d+)"))} " +
            "aicore_swap_kb=${pick(Regex("TOTAL SWAP PSS:\\s+(\\d+)"))}"
    }
    // endregion

    // region 3-2 추가: background · 프로세스 종료
    private suspend fun unload() {
        stopAiCore()
        val model = Generation.getClient()
        warmUp(model)
        infer(model, "first", prefix = true)
        repeat(3) { infer(model, "repeat_$it", prefix = true) }
        snapshot("foreground_loaded")
        when (scenario) {
            "background" -> {
                shell("input keyevent KEYCODE_HOME")
                delay(2_000)
                snapshot("background_0s")
                repeat(BACKGROUND_SAMPLES) {
                    delay(SAMPLE_INTERVAL_MILLIS)
                    snapshot("background_${(it + 1) * SAMPLE_INTERVAL_MILLIS / 1000}s")
                }
                bringToFront()
                snapshot("returned")
                // 모델이 내려갔다면 첫 호출(약 850ms), 남아 있다면 warm(약 230ms) 수준이 나온다.
                infer(model, "after_return", prefix = true)
                infer(model, "after_return_2", prefix = true)
                snapshot("after_return_inference")
                model.close()
            }
            "foreground_idle" -> {
                repeat(FOREGROUND_IDLE_SAMPLES) {
                    delay(SAMPLE_INTERVAL_MILLIS)
                    snapshot("foreground_idle_${(it + 1) * SAMPLE_INTERVAL_MILLIS / 1000}s")
                }
                infer(model, "after_idle", prefix = true)
                infer(model, "after_idle_2", prefix = true)
                snapshot("after_idle_inference")
                model.close()
            }
            // close 하지 않고 끝낸다. 이후 측정은 기기 쪽 스크립트가 한다.
            "process_death" -> record("exit_without_close", 0, "ok", "app_pid=${Process.myPid()}")
            else -> error("unknown scenario $scenario")
        }
    }

    private suspend fun bringToFront() {
        context.startActivity(
            Intent(context, HarnessActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        )
        repeat(10) {
            delay(500)
            if (importance() == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) return
        }
    }

    private fun importance(): Int =
        ActivityManager.RunningAppProcessInfo().also { ActivityManager.getMyMemoryState(it) }.importance
    // endregion

    // region 3-3
    private suspend fun thermal() {
        val model = Generation.getClient()
        warmUp(model)
        infer(model, "discard", prefix = true)
        thermalSample("baseline_0s")
        repeat(2) {
            delay(SAMPLE_INTERVAL_MILLIS)
            thermalSample("baseline_${(it + 1) * SAMPLE_INTERVAL_MILLIS / 1000}s")
        }
        val testset = HarnessCsv.readTestset(File(context.filesDir, "ondevice/testsets/testset_v0.csv"))
        val cpuBefore = aiCoreCpuMillis()
        val appCpuBefore = Process.getElapsedCpuTime()
        val startedAt = now()
        repeat(THERMAL_CALLS) { i ->
            val case = testset[i % testset.size]
            infer(model, "load_$i", prefix = true, type = case.type, memo = case.memo)
            if ((i + 1) % 10 == 0) thermalSample("load_${i + 1}")
        }
        val elapsed = now() - startedAt
        val cpu = aiCoreCpuMillis()?.let { after -> cpuBefore?.let { after - it } }
        record(
            "load_summary", elapsed, "ok",
            "calls=$THERMAL_CALLS aicore_cpu_ms=$cpu app_cpu_ms=${Process.getElapsedCpuTime() - appCpuBefore}"
        )
        repeat(COOLDOWN_SAMPLES) {
            delay(SAMPLE_INTERVAL_MILLIS)
            thermalSample("cooldown_${(it + 1) * SAMPLE_INTERVAL_MILLIS / 1000}s")
        }
        model.close()
    }

    private fun thermalSample(step: String) {
        val power = context.getSystemService(PowerManager::class.java)
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val batteryManager = context.getSystemService(BatteryManager::class.java)
        val headroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) power.getThermalHeadroom(10) else null
        record(
            step, 0, "thermal",
            "thermal_status=${power.currentThermalStatus} headroom_10s=$headroom " +
                "battery_temp_c=${battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)?.div(10.0)} " +
                "current_now_ua=${batteryManager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)} " +
                "plugged=${battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)} aicore_cpu_ms=${aiCoreCpuMillis()}"
        )
    }

    /** /proc/<pid>/stat의 utime+stime(clock tick = 10ms). GPU 사용 시간은 포함되지 않는다. */
    private fun aiCoreCpuMillis(): Long? {
        val pid = aiCorePid() ?: return null
        val fields = shell("cat /proc/$pid/stat").substringAfterLast(')').trim().split(' ')
        // ')' 뒤 기준 index: state=0 ... utime=11, stime=12
        return runCatching { (fields[11].toLong() + fields[12].toLong()) * 10 }.getOrNull()
    }
    // endregion

    private suspend fun warmUp(model: GenerativeModel) {
        val startedAt = now()
        runCatching { model.warmup() }
            .onSuccess { record("warmup", now() - startedAt, "ok", "") }
            .onFailure { record("warmup", now() - startedAt, errorText(it), "") }
    }

    private suspend fun infer(
        model: GenerativeModel,
        step: String,
        prefix: Boolean,
        type: ConsumptionType = ConsumptionType.BAD,
        memo: String = nextMemo(),
        extra: String = ""
    ) {
        val prompt = CategoryRecommendPrompt.build(type, memo)
        val request = generateContentRequest(TextPart(if (prefix) prompt.memo else prompt.fullText)) {
            if (prefix) promptPrefix = PromptPrefix(prompt.prefix)
            temperature = 0f
            topK = 1
            maxOutputTokens = 10
        }
        val startedAt = now()
        try {
            val text = model.generateContent(request).candidates.firstOrNull()?.text?.trim()
            record(step, now() - startedAt, "ok", "prefix=$prefix type=$type out=$text $extra".trim())
        } catch (e: GenAiException) {
            record(step, now() - startedAt, errorText(e), "prefix=$prefix type=$type $extra".trim())
        }
    }

    /** 같은 메모 반복으로 생길 수 있는 캐시 영향을 피하려고 호출마다 다른 메모를 쓴다. */
    private fun nextMemo(): String = MEMOS[memoIndex++ % MEMOS.size]

    private suspend fun stopAiCore() {
        shell("am force-stop $AICORE_PACKAGE")
        delay(2_000)
        record("aicore_force_stop", 0, "ok", "pid_after=${aiCorePid() ?: "none"}")
    }

    private fun aiCorePid(): String? = shell("pidof $AICORE_PACKAGE").trim().takeIf { it.isNotEmpty() }

    private fun shell(command: String): String {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    private inline fun <T> timed(step: String, block: () -> T): T {
        val startedAt = now()
        return block().also { record(step, now() - startedAt, "ok", "") }
    }

    private fun errorText(e: Throwable) =
        if (e is GenAiException) "error_${e.errorCode}" else "${e::class.simpleName}: ${e.message}"

    private fun record(step: String, millis: Long, outcome: String, detail: String) {
        val row = listOf(mode, scenario, aiCoreState, step, millis, outcome, detail)
        Log.i(LOG_TAG, row.joinToString(" "))
        writer.appendLine(HarnessCsv.row(row))
        writer.flush()
    }

    private fun now() = System.nanoTime() / 1_000_000

    companion object {
        private const val LOG_TAG = "OnDevicePerf"
        private const val AICORE_PACKAGE = "com.google.android.aicore"
        private const val WAIT_AFTER_WARMUP_MILLIS = 5_000L
        private const val SAMPLE_INTERVAL_MILLIS = 30_000L
        private const val IDLE_SAMPLES = 10 // 5분
        private const val BACKGROUND_SAMPLES = 20 // 10분
        private const val FOREGROUND_IDLE_SAMPLES = 24 // 12분
        private const val COOLDOWN_SAMPLES = 6 // 3분
        private const val THERMAL_CALLS = 100

        private val MEMOS = listOf(
            "인스타 광고 보고 새벽 2시에 결제함",
            "올리브영 세일이라 잠깐 들어갔다가 계획에 없던 거 잔뜩 집어옴",
            "배달비 아까운데 귀찮아서 또 시켜 먹었다",
            "또 가챠 돌렸다… 이번 달만 벌써 15만원째",
            "사이즈 확인 안 하고 바지 샀는데 너무 작음. 반품비가 더 나올 듯",
        )
    }
}
