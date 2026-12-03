package com.screentrace.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.screentrace.util.Fmt
import java.time.LocalDate

/**
 * 日期行：左边「今天 / 昨天 / 11月30日 周一」+ 日历按钮，右边「显示今天」。
 *
 * 时间线和应用详情共用一份。日期左对齐、按钮钉在右端，
 * 所以日期从「昨天」变成「11月30日 周一」时按钮不会跟着横跳。
 *
 * 这个版本没有左右箭头：翻日期靠整页左右滑（时间线和详情页都用分页器）。
 * 因此给读屏补了两个不可见的「前一天 / 后一天」动作，
 * 否则 TalkBack 用户只剩「开日历挑一天」这一条路。
 */
@Composable
fun DateHeader(
    date: LocalDate,
    onPick: () -> Unit,
    onToday: () -> Unit,
    modifier: Modifier = Modifier,
    onShift: ((Int) -> Unit)? = null
) {
    val today = LocalDate.now()
    val actions = if (onShift == null) {
        emptyList()
    } else {
        listOf(
            CustomAccessibilityAction("前一天") { onShift(-1); true },
            CustomAccessibilityAction("后一天") { onShift(1); true }
        )
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 14.dp, top = 4.dp, bottom = 4.dp)
            .semantics { customActions = actions },
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 左侧整块（日期 + 日历）吃掉按钮之外的全部宽度：
        // 于是日历紧贴日期，而多出来的空白留在右端，「显示今天」才不会跟日期一起漂移。
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 文字用 fill = false：既能在超长时省略，又不会把自己撑满把日历推走
            Text(
                text = Fmt.dayLabel(date, today),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onPick)
                    .padding(vertical = 4.dp)
            )

            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onPick),
                // 图标贴左：点日期右边紧接着就是它，中间不留一段空白
                contentAlignment = Alignment.CenterStart
            ) {
                Icon(
                    Icons.Outlined.DateRange,
                    contentDescription = "选择日期",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        if (date != today) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = "显示今天",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(onClick = onToday)
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            )
        }
    }
}
