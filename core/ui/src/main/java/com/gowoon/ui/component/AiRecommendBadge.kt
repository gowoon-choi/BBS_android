package com.gowoon.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.gowoon.designsystem.theme.DonmaniTheme
import com.gowoon.ui.R

@Composable
fun AiRecommendBadge(modifier: Modifier = Modifier) {
    Text(
        modifier = modifier
            .shadow(elevation = 4.dp, shape = CircleShape)
            .background(color = DonmaniTheme.colors.Common0, shape = CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        text = stringResource(R.string.ai_recommend_badge),
        color = DonmaniTheme.colors.DeepBlue50,
        style = DonmaniTheme.typography.Body3.copy(fontWeight = FontWeight.Bold)
    )
}

@Preview
@Composable
private fun AiRecommendBadgePreview() {
    AiRecommendBadge()
}
