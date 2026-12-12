package com.screentrace.ui.screens

import android.os.PowerManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.screentrace.collect.Permissions
import com.screentrace.ui.AppViewModel
import com.screentrace.ui.PermUi
import com.screentrace.ui.SettingsUi
import com.screentrace.ui.components.StatusDot
import com.screentrace.util.Fmt
import kotlinx.coroutines.delay

/**
 * 护眼页：连续用眼提醒的开关、阈值、休息时长，以及这一轮的实时进度。
 *
 * 「已连续用眼」的基准值来自 `SettingsUi.continuousUseMs`（由服务端同一套
 * RestAccumulator 算出）。两次采集刷新之间用本地每秒插值让它走起来，熄屏时停走——
 * 这与累计口径一致（黑屏不计入用眼），但不代表精确值：每次刷新都会重新对表。
 *
 * 次数只记「完成」：倒计时走完才算，跳过不计（用户确认过的口径）。所以这里没有
 * 历史、没有跳过统计，也不需要额外建表。
 */
@Composable
fun RestScreen(
    vm: AppViewModel,
    perms: PermUi,
    ui: SettingsUi
) {
    val context = LocalContext.current
    var showThresholdDialog by remember { mutableStateOf(false) }
    var showRestDialog by remember { mutableStateOf(false) }

    val thresholdMs = ui.restThresholdMinutes * 60_000L

    // 本地插值：每个 tick 只在亮屏时 +1 秒，被采集刷新重置回真实值
    var usedMs by remember { mutableLongStateOf(ui.continuousUseMs) }
    LaunchedEffect(ui.restEnabled, ui.continuousUseMs) {
        usedMs = ui.continuousUseMs
        if (!ui.restEnabled) return@LaunchedEffect
        val pm = context.getSystemService(PowerManager::class.java)
        while (true) {
            delay(1_000)
            if (pm?.isInteractive == true) usedMs += 1_000
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        item(key = "title") {
            Text(
                text = "护眼",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 12.dp)
            )
        }

        // ------------------------------------------------------- 当前这一轮
        item(key = "current") {
            SettingCard("当前这一轮") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    if (!ui.restEnabled) {
                        Text(
                            text = "提醒已关闭",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "打开下面的开关后，这里显示这一轮已经连续用眼多久",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        return@Column
                    }

                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = Fmt.mmss(usedMs),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "/ 满 ${ui.restThresholdMinutes} 分钟",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 5.dp)
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    val fraction = (usedMs.toFloat() / thresholdMs).coerceIn(0f, 1f)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        if (fraction > 0f) {
                            Box(
                                Modifier
                                    .fillMaxWidth(fraction)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(
                                        if (perms.overlay) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.error
                                    )
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    val remaining = (thresholdMs - usedMs).coerceAtLeast(0L)
                    Text(
                        text = when {
                            !perms.overlay -> "缺少悬浮窗权限，到时间也弹不出来"
                            remaining <= 0L -> "马上提醒"
                            else -> "还差 ${Fmt.mmss(remaining)} 提醒"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (!perms.overlay) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        // ------------------------------------------------------- 今天
        item(key = "today") {
            SettingCard("今天") {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${ui.restCountToday}",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "次完整休息",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "倒计时走完才计一次，跳过不计入",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Box(
                        Modifier
                            .padding(horizontal = 14.dp)
                            .width(1.dp)
                            .height(34.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant)
                    )
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "${ui.restSkipToday}",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "次跳过",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        // ------------------------------------------------------- 提醒设置
        item(key = "rest") {
            SettingCard("提醒设置") {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(
                                color = when {
                                    ui.restEnabled && !perms.overlay -> MaterialTheme.colorScheme.error
                                    ui.restEnabled -> MaterialTheme.colorScheme.secondary
                                    else -> MaterialTheme.colorScheme.outline
                                }
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = "连续用眼提醒",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = when {
                                !ui.restEnabled -> "达到阈值时全屏提醒休息，倒计时结束自动消失"
                                !perms.overlay -> "缺少悬浮窗权限，提醒无法弹出"
                                // 进度与次数已经在上面两张卡片里，这里只说行为，不重复数字
                                else -> "到时间会全屏弹出遮罩，倒计时结束自动消失"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ui.restEnabled && !perms.overlay) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Switch(
                        checked = ui.restEnabled,
                        onCheckedChange = { on ->
                            vm.setRestEnabled(on)
                            if (on && !perms.overlay) Permissions.openOverlaySettings(context)
                        }
                    )
                }

                CardDivider()

                RestPresetSection(
                    title = "触发阈值",
                    desc = "连续用眼累计达到这个时长就弹出遮罩",
                    presets = listOf(20, 30, 45, 60),
                    value = ui.restThresholdMinutes,
                    unit = "分钟",
                    onPick = vm::setRestThreshold,
                    onCustom = { showThresholdDialog = true }
                )

                CardDivider()

                RestPresetSection(
                    title = "休息时长",
                    desc = "遮罩停留的时间，也是「短息屏」与「长息屏」的分界",
                    presets = listOf(10, 20, 30, 60),
                    value = ui.restRestSeconds,
                    unit = "秒",
                    onPick = vm::setRestRestSeconds,
                    onCustom = { showRestDialog = true }
                )

                CardDivider()

                PermissionRow(
                    title = "悬浮窗权限",
                    desc = "在其他应用之上显示全屏提醒的必要权限",
                    granted = perms.overlay,
                    onClick = { Permissions.openOverlaySettings(context) }
                )

                CardDivider()

                ActionRow(
                    title = "预览遮罩",
                    subtitle = "按当前休息时长演示一次，不计次数",
                    actionLabel = "预览",
                    onClick = {
                        if (!perms.overlay) {
                            Permissions.openOverlaySettings(context)
                        } else {
                            vm.previewRestOverlay()
                        }
                    }
                )
            }
        }
    }

    if (showThresholdDialog) {
        NumberInputDialog(
            title = "自定义触发阈值",
            suffix = "分钟",
            range = AppViewModel.MIN_REST_THRESHOLD_MIN..AppViewModel.MAX_REST_THRESHOLD_MIN,
            initial = ui.restThresholdMinutes,
            onDismiss = { showThresholdDialog = false },
            onConfirm = {
                vm.setRestThreshold(it)
                showThresholdDialog = false
            }
        )
    }

    if (showRestDialog) {
        NumberInputDialog(
            title = "自定义休息时长",
            suffix = "秒",
            range = AppViewModel.MIN_REST_SECONDS..AppViewModel.MAX_REST_SECONDS,
            initial = ui.restRestSeconds,
            onDismiss = { showRestDialog = false },
            onConfirm = {
                vm.setRestRestSeconds(it)
                showRestDialog = false
            }
        )
    }
}
