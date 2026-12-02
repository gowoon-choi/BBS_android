package com.gowoon.domain.ondevice

import com.gowoon.model.record.BadCategory
import com.gowoon.model.record.Category
import com.gowoon.model.record.ConsumptionType
import com.gowoon.model.record.GoodCategory
import com.gowoon.model.record.activeCategories

// TODO 카테고리별 판단 기준(guide) 문구는 초안. 출시 전 기획 검토 필요
object CategoryRecommendPrompt {
    private val goodGuides = mapOf(
        GoodCategory.ENERGY to "기운을 북돋고 일상에 활기를 준 소비 (커피, 맛있는 음식, 기분 전환)",
        GoodCategory.GROWTH to "배움과 자기계발을 위한 소비 (책, 강의, 공부, 도구)",
        GoodCategory.HEALING to "몸과 마음의 피로를 풀고 쉬게 해준 소비 (휴식, 반신욕, 여행, 마사지)",
        GoodCategory.HAPPINESS to "작지만 확실한 기쁨을 준 소소한 소비 (간식, 소품, 작은 선물)",
        GoodCategory.FLEX to "평소보다 크게 마음먹고 나를 위해 쓴 소비 (고가 물건, 특별한 경험)",
        GoodCategory.DIGNITY to "나를 가꾸고 품위를 지키기 위한 소비 (옷, 미용, 관리)",
        GoodCategory.AFFECTION to "다른 사람에게 마음을 전한 소비 (선물, 대접, 기부)",
        GoodCategory.HEALTH to "건강을 위한 소비 (운동, 병원, 영양제, 건강식)",
        GoodCategory.SAVING to "아끼거나 현명하게 줄여서 만족한 소비 (할인, 대체품, 지출 절제)"
    )

    private val badGuides = mapOf(
        BadCategory.GREED to "필요 이상으로 욕심을 내서 한 소비",
        BadCategory.ADDICTION to "끊지 못하고 반복적으로 빠져드는 소비 (게임 결제, 술, 담배, 야식)",
        BadCategory.LAZINESS to "귀찮아서 더 비싸게 치른 소비 (배달, 택시, 연체료)",
        BadCategory.IMPULSE to "계획 없이 순간의 기분으로 한 소비",
        BadCategory.MEANINGLESSNESS to "돈을 쓰고도 남는 것이나 의미가 없었던 소비",
        BadCategory.BOASTFULNESS to "남에게 보여주거나 과시하려고 한 소비",
        BadCategory.HABIT to "습관처럼 생각 없이 반복한 소비 (구독, 매일 사는 것)",
        BadCategory.OVERFRUGALITY to "너무 아껴서 오히려 후회가 남는 소비",
        BadCategory.MISS to "잘못 고르거나 판단 실수로 후회한 소비"
    )

    /**
     * 메모 앞까지([prefix])는 type별로 항상 같아서 prefix caching 대상이 되고, 메모만 매번 달라진다.
     */
    fun build(type: ConsumptionType, memo: String): RecommendPrompt {
        val guides: Map<out Category, String> = when (type) {
            ConsumptionType.GOOD -> goodGuides
            ConsumptionType.BAD -> badGuides
        }
        val categoryLines = type.activeCategories().joinToString("\n") { category ->
            "- ${(category as Enum<*>).name}: ${guides[category].orEmpty()}"
        }
        val prefix = buildString {
            appendLine("너는 소비 회고 기록을 카테고리로 분류하는 도우미야.")
            appendLine("아래 '${type.title} 소비' 카테고리 중 기록에 가장 어울리는 것 하나를 골라.")
            appendLine("반드시 카테고리 코드(영문 대문자) 하나만 출력하고 다른 말은 하지 마.")
            appendLine()
            appendLine("[카테고리]")
            appendLine(categoryLines)
            appendLine()
            appendLine("[기록]")
        }
        return RecommendPrompt(prefix = prefix, memo = memo)
    }

    /**
     * 출력에서 코드를 찾는다. 정확히 일치하지 않으면 한 글자 오타(삽입·삭제·교체·인접 자리바꿈)까지 보정한다.
     * 모델이 대문자 코드를 subword로 나눠 생성하다 IMSPULSE·IMPULE처럼 없는 조합을 내는 경우가 있어서다(2-3 실험).
     * 같은 type 코드끼리는 편집거리가 3 이상이라 한 글자 보정이 다른 카테고리로 잘못 가지 않는다.
     */
    fun parse(type: ConsumptionType, raw: String): Category? {
        val normalized = raw.trim().filter { it in 'A'..'Z' || it in 'a'..'z' || it == '_' }.uppercase()
        if (normalized.isEmpty()) return null
        val categories = type.activeCategories().associateBy { (it as Enum<*>).name }
        val code = if (normalized in categories) normalized else closestCode(normalized, categories.keys.toList())
        return code?.let(categories::get)
    }

    /** [raw]와 편집거리 [MAX_TYPO_DISTANCE] 이내인 코드가 하나뿐이면 그 코드, 없거나 여러 개면 null */
    internal fun closestCode(raw: String, codes: List<String>): String? =
        codes.filter { editDistance(raw, it) <= MAX_TYPO_DISTANCE }.singleOrNull()

    /** 삽입·삭제·교체·인접 자리바꿈을 1로 세는 편집거리(optimal string alignment) */
    private fun editDistance(a: String, b: String): Int {
        val d = Array(a.length + 1) { i -> IntArray(b.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
            }
        }
        return d[a.length][b.length]
    }

    private const val MAX_TYPO_DISTANCE = 1
}

data class RecommendPrompt(val prefix: String, val memo: String) {
    val fullText: String
        get() = prefix + memo
}
