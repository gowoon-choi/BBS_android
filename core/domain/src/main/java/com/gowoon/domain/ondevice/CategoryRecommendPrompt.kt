package com.gowoon.domain.ondevice

import com.gowoon.model.record.BadCategory
import com.gowoon.model.record.Category
import com.gowoon.model.record.ConsumptionType
import com.gowoon.model.record.GoodCategory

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
        BadCategory.OVERFRUGALITY to "너무 아끼려다 오히려 손해를 본 소비",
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
        val categoryLines = activeCategories(type).joinToString("\n") { category ->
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

    fun parse(type: ConsumptionType, raw: String): Category? {
        val normalized = raw.trim().filter { it in 'A'..'Z' || it in 'a'..'z' || it == '_' }.uppercase()
        if (normalized.isEmpty()) return null
        return activeCategories(type).firstOrNull { (it as Enum<*>).name == normalized }
    }

    private fun activeCategories(type: ConsumptionType): List<Category> = when (type) {
        ConsumptionType.GOOD -> GoodCategory.entries.filterNot { it.deleted }
        ConsumptionType.BAD -> BadCategory.entries.filterNot { it.deleted }
    }
}

data class RecommendPrompt(val prefix: String, val memo: String) {
    val fullText: String
        get() = prefix + memo
}
