package com.gowoon.record.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.gowoon.designsystem.theme.DonmaniTheme
import com.gowoon.designsystem.util.noRippleClickable
import com.gowoon.model.ondevice.AiRecommendMode
import com.gowoon.record.R

@Composable
internal fun AiRecommendNotice(
    modifier: Modifier = Modifier,
    mode: AiRecommendMode,
    onClickDownload: () -> Unit
) {
    val contentColor = DonmaniTheme.colors.PurpleBlue90
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                color = DonmaniTheme.colors.PurpleBlue70.copy(alpha = 0.12f),
                shape = RoundedCornerShape(12.dp)
            )
            .padding(vertical = 8.dp, horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (mode == AiRecommendMode.DOWNLOADING) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                color = contentColor,
                strokeWidth = 2.dp
            )
        } else {
            Icon(
                imageVector = ImageVector.vectorResource(com.gowoon.designsystem.R.drawable.icon_default),
                tint = contentColor,
                contentDescription = null
            )
        }
        Spacer(Modifier.width(4.dp))
        Text(
            modifier = Modifier.weight(1f),
            text = stringResource(
                if (mode == AiRecommendMode.DOWNLOADING) R.string.ai_recommend_downloading_message
                else R.string.ai_recommend_download_message
            ),
            color = contentColor,
            style = DonmaniTheme.typography.Body2.copy(fontWeight = FontWeight.SemiBold)
        )
        if (mode == AiRecommendMode.DOWNLOADABLE) {
            Text(
                modifier = Modifier
                    .background(
                        color = DonmaniTheme.colors.PurpleBlue70,
                        shape = RoundedCornerShape(8.dp)
                    )
                    .noRippleClickable { onClickDownload() }
                    .padding(vertical = 4.dp, horizontal = 8.dp),
                text = stringResource(R.string.ai_recommend_download_button),
                color = DonmaniTheme.colors.Common0,
                style = DonmaniTheme.typography.Body3.copy(fontWeight = FontWeight.SemiBold)
            )
        }
    }
}

@Preview
@Composable
private fun AiRecommendNoticePreview() {
    AiRecommendNotice(mode = AiRecommendMode.DOWNLOADABLE) {}
}
