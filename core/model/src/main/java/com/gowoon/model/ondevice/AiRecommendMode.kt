package com.gowoon.model.ondevice

/** 설정 ON 여부와 모델 상태를 합친, 화면에서 사용할 AI 카테고리 추천 상태 */
enum class AiRecommendMode {
    DISABLED, // 설정 OFF 또는 미지원/확인 실패
    DOWNLOADABLE,
    DOWNLOADING,
    AVAILABLE
}
