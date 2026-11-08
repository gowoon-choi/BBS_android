package com.gowoon.home.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.gowoon.designsystem.component.BottomSheet
import com.gowoon.designsystem.component.NegativeButton
import com.gowoon.designsystem.component.PositiveButton
import com.gowoon.designsystem.theme.DonmaniTheme
import com.gowoon.home.R
import com.gowoon.model.ondevice.AiRecommendMode
import com.gowoon.model.record.GoodCategory
import com.gowoon.ui.component.AiRecommendBadge
import com.gowoon.ui.component.CategorySelectChip

@Composable
internal fun AiRecommendGuideBottomSheet(
    mode: AiRecommendMode,
    onExpanded: () -> Unit,
    onDismissRequest: () -> Unit,
    onClickPositive: () -> Unit,
    onClickNegative: () -> Unit
) {
    // canDismiss=false면 confirmValueChange가 Expanded 전환까지 막아 onExpanded가 불리지 않는다.
    // 버튼 외에 바깥 영역 클릭·드래그·뒤로가기로도 닫을 수 있게 열어 두고, X 버튼만 숨긴다.
    BottomSheet(
        onDismissRequest = onDismissRequest,
        onExpanded = onExpanded,
        showCloseButton = false,
        isSpaceBetweenBtn = false,
        content = {
            AiRecommendGuideContent(
                needDownload = mode == AiRecommendMode.DOWNLOADABLE,
                onClickPositive = onClickPositive,
                onClickNegative = onClickNegative
            )
        }
    )
}

@Composable
private fun AiRecommendGuideContent(
    needDownload: Boolean,
    onClickPositive: () -> Unit,
    onClickNegative: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stringResource(R.string.ai_recommend_guide_title),
            style = DonmaniTheme.typography.Heading1.copy(fontWeight = FontWeight.Bold),
            color = DonmaniTheme.colors.DeepBlue99,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.ai_recommend_guide_description),
            style = DonmaniTheme.typography.Body1,
            color = DonmaniTheme.colors.Gray95,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
        AiRecommendGuideIllustration()
        Spacer(Modifier.height(32.dp))
        if (needDownload) {
            PositiveButton(
                modifier = Modifier.fillMaxWidth(),
                label = stringResource(R.string.ai_recommend_guide_download),
                onClick = onClickPositive
            )
            Spacer(Modifier.height(10.dp))
            NegativeButton(
                modifier = Modifier.fillMaxWidth(),
                label = stringResource(R.string.ai_recommend_guide_later),
                onClick = onClickNegative
            )
        } else {
            PositiveButton(
                modifier = Modifier.fillMaxWidth(),
                label = stringResource(R.string.ai_recommend_guide_confirm),
                onClick = onClickPositive
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.ai_recommend_guide_note),
            style = DonmaniTheme.typography.Body3,
            color = DonmaniTheme.colors.DeepBlue90,
            textAlign = TextAlign.Center
        )
    }
}

// 메모 → AI 추천 칩
@Composable
private fun AiRecommendGuideIllustration() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            modifier = Modifier
                .width(132.dp)
                .background(
                    color = DonmaniTheme.colors.Common0.copy(alpha = 0.08f),
                    shape = RoundedCornerShape(12.dp)
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            text = stringResource(R.string.ai_recommend_guide_example),
            style = DonmaniTheme.typography.Body3,
            color = DonmaniTheme.colors.DeepBlue95
        )
        Text(
            text = "→",
            style = DonmaniTheme.typography.Body1,
            color = DonmaniTheme.colors.DeepBlue80
        )
        Box {
            CategorySelectChip(category = GoodCategory.HEALING, selected = true)
            AiRecommendBadge(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = 10.dp)
            )
        }
    }
}

@Preview
@Composable
private fun AiRecommendGuideContentPreview() {
    AiRecommendGuideContent(needDownload = true, onClickPositive = {}, onClickNegative = {})
}
