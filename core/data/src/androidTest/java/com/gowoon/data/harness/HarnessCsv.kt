package com.gowoon.data.harness

import com.gowoon.model.record.ConsumptionType
import java.io.File

/** 테스트셋 한 줄. [expected]는 허용 정답 목록(애매한 기록은 2개) */
data class TestCase(
    val id: String,
    val type: ConsumptionType,
    val memo: String,
    val expected: List<String>,
    val tags: List<String>
)

object HarnessCsv {

    /** 헤더 `id,type,memo,expected,tags`. expected/tags는 `|`로 구분한다. */
    fun readTestset(file: File): List<TestCase> {
        val lines = parse(file.readText(Charsets.UTF_8))
        val header = lines.first()
        fun List<String>.col(name: String) = this[header.indexOf(name)]
        return lines.drop(1).filter { it.size == header.size }.map { row ->
            TestCase(
                id = row.col("id"),
                type = ConsumptionType.valueOf(row.col("type")),
                memo = row.col("memo"),
                expected = row.col("expected").split('|').filter { it.isNotBlank() },
                tags = row.col("tags").split('|').filter { it.isNotBlank() }
            )
        }
    }

    fun row(values: List<Any?>): String = values.joinToString(",") { escape(it?.toString().orEmpty()) }

    private fun escape(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else {
            value
        }

    /** 큰따옴표로 감싼 칸(쉼표·줄바꿈·"" 포함)을 지원하는 최소 CSV 파서 */
    private fun parse(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                !quoted && c == ',' -> { row += cell.toString(); cell.clear() }
                !quoted && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && text.getOrNull(i + 1) == '\n') i++
                    row += cell.toString(); cell.clear()
                    if (row.any { it.isNotEmpty() }) rows += row
                    row = mutableListOf()
                }
                else -> cell.append(c)
            }
            i++
        }
        row += cell.toString()
        if (row.any { it.isNotEmpty() }) rows += row
        return rows
    }
}
