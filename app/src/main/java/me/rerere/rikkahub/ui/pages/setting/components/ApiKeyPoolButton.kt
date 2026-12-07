package me.rerere.rikkahub.ui.pages.setting.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Key01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.SettingsStore
import org.koin.compose.koinInject

/**
 * 密钥池的入口胶囊按钮。
 *
 * 结构照 LastChat 原样：整条 pill，左边图标（有 key 用钥匙、没有用加号）+ 文案
 * （有 key 显示「API 密钥池」、没有显示「添加 API 密钥」），右边是 key 数量圆标。
 * 点击打开 BottomSheet，列表不在页面里直接铺开。
 */
@Composable
fun ApiKeyPoolButton(
    providerId: kotlin.uuid.Uuid,
    providerName: String,
    modifier: Modifier = Modifier,
) {
    val settingsStore: SettingsStore = koinInject()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    var showSheet by remember { mutableStateOf(false) }

    val pool = settings.keyPools[providerId.toString()].orEmpty()
    val hasKeys = pool.isNotEmpty()

    val buttonHeight = 52.dp
    val ballSize = 32.dp
    val ballPadding = (buttonHeight - ballSize) / 2 // 10dp：上下与外侧弧边一致

    val containerColor by animateColorAsState(
        targetValue = MaterialTheme.colorScheme.surfaceContainerHigh,
        label = "ApiKeyPoolButtonColor",
    )
    val iconColor by animateColorAsState(
        targetValue = if (hasKeys) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
        label = "ApiKeyPoolButtonIconColor",
    )
    val textColor by animateColorAsState(
        targetValue = MaterialTheme.colorScheme.onSurface,
        label = "ApiKeyPoolButtonTextColor",
    )
    val circleColor by animateColorAsState(
        targetValue = MaterialTheme.colorScheme.surfaceContainerLow,
        label = "ApiKeyPoolButtonCircleColor",
    )

    Surface(
        modifier = modifier
            .padding(top = 8.dp)
            .fillMaxWidth()
            .height(buttonHeight),
        shape = RoundedCornerShape(26.dp),
        color = containerColor,
        onClick = { showSheet = true },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = if (hasKeys) ballPadding else 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = if (hasKeys) HugeIcons.Key01 else HugeIcons.Add01,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = iconColor,
                )
                Text(
                    text = if (hasKeys) {
                        stringResource(R.string.key_pool_title)
                    } else {
                        stringResource(R.string.key_pool_add)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = textColor,
                )
            }

            if (hasKeys) {
                Surface(
                    shape = CircleShape,
                    color = circleColor,
                    modifier = Modifier.size(ballSize),
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = pool.count { it.enabled }.toString(),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    if (showSheet) {
        ApiKeyPoolBottomSheet(
            providerId = providerId,
            providerName = providerName,
            onDismiss = { showSheet = false },
        )
    }
}
