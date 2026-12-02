package com.gowoon.data.harness

import com.gowoon.domain.ondevice.CategoryRecommendPrompt
import com.gowoon.genai.PromptGenerator
import com.gowoon.genai.PromptOutput
import com.gowoon.model.record.BadCategory
import com.gowoon.model.record.Category
import com.gowoon.model.record.ConsumptionType
import com.gowoon.model.record.GoodCategory
import com.gowoon.model.record.activeCategories

/**
 * 2-3 프롬프트 비교용 변형. 운영 프롬프트([CategoryRecommendPrompt])는 그대로 두고,
 * repository가 만든 요청을 [PromptVariantGenerator]가 변형 프롬프트로 바꿔 보낸다.
 *
 * - current: 운영 프롬프트 그대로
 * - korean: 코드 대신 한글 카테고리 이름을 출력하게 하고, 출력 이름을 코드로 바꿔 repository에 돌려준다.
 * - guide_v2: 출력 형식은 같고 카테고리 설명만 개선(2-1 실데이터 오답 패턴: FLEX·DIGNITY 쏠림, MISS·MEANINGLESSNESS·ADDICTION 누락).
 *   특정 기록에 맞추지 않고 카테고리 정의를 분명히 하는 방향으로만 고쳤다.
 */
internal enum class PromptVariant(val value: String) {
    CURRENT("current"), KOREAN("korean"), GUIDE_V2("guide_v2");

    companion object {
        fun of(value: String) = entries.first { it.value == value }
    }
}

internal object PromptVariants {
    private val goodGuidesV2 = mapOf(
        GoodCategory.ENERGY to "일상에 활기와 즐거움을 준 소비 (커피, 맛있는 음식, 친구와의 모임, 공연·놀거리)",
        GoodCategory.GROWTH to "배움과 자기계발을 위한 소비 (책, 강의, 공부, 업무·공부 도구 구독)",
        GoodCategory.HEALING to "몸과 마음을 쉬게 하고 회복시킨 소비 (휴식, 수면, 반신욕, 마사지, 여행)",
        GoodCategory.HAPPINESS to "작지만 확실한 기쁨을 준 소소한 소비 (간식, 소품, 취미 용품, 갖고 싶던 작은 물건)",
        GoodCategory.FLEX to "평소보다 큰돈을 마음먹고 나를 위해 쓴 소비 (고가 물건, 비싼 경험). 단순히 필요한 물건을 산 것은 해당하지 않음",
        GoodCategory.DIGNITY to "외모와 차림새를 가꾸는 소비 (옷, 신발, 화장품, 미용실, 네일)",
        GoodCategory.AFFECTION to "다른 사람을 위해 쓴 소비 (선물, 축의금, 대접, 기부, 가족·친구에게 사 준 것)",
        GoodCategory.HEALTH to "건강을 위한 소비 (운동, 운동 등록·용품, 병원, 약, 영양제, 건강식)",
        GoodCategory.SAVING to "아끼거나 현명하게 줄여서 만족한 소비 (할인, 대체품, 직접 해 먹기, 지출 참기)"
    )

    private val badGuidesV2 = mapOf(
        BadCategory.GREED to "필요 이상으로 욕심을 내서 한 소비 (이미 있는데 더 삼, 너무 비싼데도 삼)",
        BadCategory.ADDICTION to "끊지 못하고 자꾸 빠져드는 소비 (야식, 디저트·간식, 게임·웹툰 결제, 술, 담배)",
        BadCategory.LAZINESS to "귀찮아서 더 비싸게 치른 소비 (배달, 택시, 연체료)",
        BadCategory.IMPULSE to "계획 없이 순간의 기분으로 한 소비 (충동구매, 갑자기 산 것)",
        BadCategory.MEANINGLESSNESS to "굳이 쓰지 않아도 됐거나 쓰고 나서 남는 게 없는 소비 (깜빡해서 또 산 것, 안 써도 될 지출)",
        BadCategory.BOASTFULNESS to "남에게 보여주거나 과시하려고 한 소비",
        BadCategory.HABIT to "습관처럼 생각 없이 반복한 소비 (구독, 매일 사는 것)",
        BadCategory.OVERFRUGALITY to "너무 아껴서 오히려 후회가 남는 소비",
        BadCategory.MISS to "잘못 고르거나 판단을 잘못해서 후회한 소비 ('~할 걸', 비교하지 않고 삼, 더 나은 선택이 있었음)"
    )

    private val categoryLine = Regex("^- ([A-Z_]+): (.*)$")

    /** 운영 prefix의 카테고리 줄을 바꿔 변형 prefix를 만든다. 나머지 문장은 운영과 같게 둔다. */
    fun prefix(variant: PromptVariant, type: ConsumptionType): String {
        val current = CategoryRecommendPrompt.build(type, "").prefix
        return when (variant) {
            PromptVariant.CURRENT -> current
            PromptVariant.GUIDE_V2 -> current.lines().joinToString("\n") { line ->
                val match = categoryLine.find(line) ?: return@joinToString line
                val category = categoryOf(type, match.groupValues[1])
                "- ${match.groupValues[1]}: ${guidesV2(type)[category] ?: match.groupValues[2]}"
            }
            PromptVariant.KOREAN -> current
                .replace("반드시 카테고리 코드(영문 대문자) 하나만 출력", "반드시 카테고리 이름 하나만 출력")
                .lines().joinToString("\n") { line ->
                    val match = categoryLine.find(line) ?: return@joinToString line
                    "- ${titleOf(categoryOf(type, match.groupValues[1]))}: ${match.groupValues[2]}"
                }
        }
    }

    /** 한글 이름 출력을 코드로 바꾼다. 정확히 일치하지 않으면 원문 그대로(=repository 파싱 실패로 기록). */
    fun toCode(type: ConsumptionType, raw: String): String {
        val name = raw.trim().trimEnd('.', '!')
        return type.activeCategories().firstOrNull { titleOf(it) == name }?.let { (it as Enum<*>).name } ?: raw
    }

    fun typeOf(prefix: String): ConsumptionType =
        ConsumptionType.entries.first { "'${it.title} 소비'" in prefix }

    private fun guidesV2(type: ConsumptionType): Map<out Category, String> = when (type) {
        ConsumptionType.GOOD -> goodGuidesV2
        ConsumptionType.BAD -> badGuidesV2
    }

    private fun titleOf(category: Category): String = when (category) {
        is GoodCategory -> category.title
        is BadCategory -> category.title
    }

    private fun categoryOf(type: ConsumptionType, code: String): Category =
        type.activeCategories().first { (it as Enum<*>).name == code }
}

/**
 * repository가 보낸 운영 프롬프트를 [variant] 프롬프트로 바꿔 보낸다.
 * [prefixOn]이 false면 prefix caching 없이 전체 prompt 한 번으로 보낸다.
 */
internal class PromptVariantGenerator(
    private val delegate: PromptGenerator,
    private val variant: PromptVariant,
    private val prefixOn: Boolean
) : PromptGenerator by delegate {
    override suspend fun generate(prompt: String, prefix: String?): PromptOutput {
        // repository는 prefix ON이면 (memo, prefix), fallback이면 전체 prompt만 보낸다.
        val full = prefix.orEmpty() + prompt
        val splitAt = full.indexOf(RECORD_MARKER) + RECORD_MARKER.length
        val type = PromptVariants.typeOf(full)
        val variantPrefix = PromptVariants.prefix(variant, type)
        val memo = full.substring(splitAt)
        val output = if (prefixOn) delegate.generate(memo, variantPrefix) else delegate.generate(variantPrefix + memo, null)
        return if (variant == PromptVariant.KOREAN) output.copy(text = PromptVariants.toCode(type, output.text)) else output
    }

    private companion object {
        const val RECORD_MARKER = "[기록]\n"
    }
}
