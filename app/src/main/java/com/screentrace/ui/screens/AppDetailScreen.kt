package com.screentrace.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.screentrace.data.EndReason
import com.screentrace.ui.AppDetailUi
import com.screentrace.ui.components.AppIcon
import com.screentrace.ui.components.DailyBars
import com.screentrace.util.Fmt
import java.time.LocalDate

/**
 * 应用详情。
 *
 * 日期在这里是一等状态，不是从上一页继承来的常量：
 * 看单个应用时最常冒出的疑问是「昨天呢」「周一呢」，
 * 必须能在本页直接前后翻、直接跳某一天，而不是退回时间线改日期再点进来。
 *
 * 但翻日期只影响本页，不回写时间线的选中日期——返回时仍然回到你离开的那一天。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDetailScreen(
    ui: AppDetailUi,
    onBack: () -> Unit,
    onShiftDate: (Int) -> Unit,
    onPickDate: (LocalDate) -> Unit
) {
    var showPicker by remember { mutableStateOf(false) }
    val today = LocalDate.now()

    LazyColumn(
        contentPadding = PaddingValues(bottom = 32.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        item(key = "top") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 16.dp, top = 6.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Filled.ChevronLeft, contentDescription = "返回")
                }
                AppIcon(pkg = ui.pkg, label = ui.label, size = 34.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = ui.label,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1
                    )
                    Text(
                        text = ui.pkg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
        }

        item(key = "datebar") {
            DetailDateBar(
                date = ui.date,
                canGoNext = ui.date.isBefore(today),
                onPrev = { onShiftDate(-1) },
                onNext = { onShiftDate(1) },
                onPick = { showPicker = true },
                onToday = { onPickDate(today) }
            )
        }

        item(key = "summary") {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Column(Modifier.padding(18.dp)) {
                    Text(
                        text = summaryLabel(ui.date, today),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = Fmt.duration(ui.dayTotalMs),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth()) {
                        InfoPair("打开次数", "${ui.daySessionCount} 次", Modifier.weight(1f))
                        InfoPair("7 天累计", Fmt.durationCompact(ui.weekTotalMs), Modifier.weight(1f))
                    }
                }
            }
        }

        item(key = "trend") {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "近 7 天趋势",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "点柱子可跳到那天",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    DailyBars(
                        values = ui.weekTrend.map { it.value },
                        labels = ui.weekTrend.map { Fmt.md(it.date).replace("月", "/").replace("日", "") },
                        onSelectIndex = { index ->
                            ui.weekTrend.getOrNull(index)?.let { onPickDate(it.date) }
                        }
                    )
                }
            }
        }

        item(key = "listheader") {
            Text(
                text = "${Fmt.md(ui.date)} ${Fmt.weekday(ui.date)}的会话",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp)
            )
        }

        if (ui.sessions.isEmpty()) {
            item(key = "empty") {
                Text(
                    text = "这一天没有该应用的前台记录",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 20.dp)
                )
            }
        } else {
            items(ui.sessions, key = { it.id * 31 + it.start }) { s ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${Fmt.hm(s.start)} – ${if (s.ongoing) "现在" else Fmt.hm(s.end)}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (s.ongoing) {
                                Spacer(Modifier.width(6.dp))
                                EndChip("进行中", MaterialTheme.colorScheme.secondaryContainer)
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = reasonText(s.endReason),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = Fmt.durationCompact(s.duration),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
            }
        }
    }

    if (showPicker) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = Fmt.utcMillisOf(ui.date)
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { millis ->
                        val picked = Fmt.dateOfUtc(millis)
                        // 未来日期不开放：那一段必然没有数据，翻过去只会看到空白
                        if (!picked.isAfter(LocalDate.now())) onPickDate(picked)
                    }
                    showPicker = false
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) { Text("取消") }
            }
        ) {
            DatePicker(state = state)
        }
    }
}

/**
 * 详情页的日期条。比时间线那条更紧凑，因为它不是页面主角。
 * 中间区域点开日期选择器；不在今天时右侧多一个「今天」，避免从一个月前连点箭头爬回来。
 */
@Composable
private fun DetailDateBar(
    date: LocalDate,
    canGoNext: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onPick: () -> Unit,
    onToday: () -> Unit
) {
    val today = LocalDate.now()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 2.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onPrev, modifier = Modifier.size(40.dp)) {
            Icon(
                Icons.Filled.ChevronLeft,
                contentDescription = "前一天",
                modifier = Modifier.size(20.dp)
            )
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onPick)
                .padding(vertical = 7.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = Fmt.dayLabel(date, today),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = dateHint(date, today),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (date != today) {
            Text(
                text = "今天",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onToday)
                    .padding(horizontal = 9.dp, vertical = 6.dp)
            )
        }

        IconButton(
            onClick = onNext,
            enabled = canGoNext,
            modifier = Modifier.size(40.dp)
        ) {
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = "后一天",
                tint = if (canGoNext) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** 「今天 / 昨天」后面补具体日期；更早的日期用年份补位，避免与主标签重复。 */
private fun dateHint(date: LocalDate, today: LocalDate): String = when (date) {
    today, today.minusDays(1) -> "${Fmt.md(date)} ${Fmt.weekday(date)}"
    else -> "${date.year} 年"
}

/** 摘要卡标题：只有今天/昨天能直接说，其它日期交给上方日期条指明。 */
private fun summaryLabel(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "今天前台时长"
    today.minusDays(1) -> "昨天前台时长"
    else -> "当日前台时长"
}

@Composable
private fun InfoPair(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun EndChip(text: String, color: androidx.compose.ui.graphics.Color) {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color)
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer
        )
    }
}

private fun reasonText(reason: Int): String = when (reason) {
    EndReason.LEFT_APP -> "主动切走或按了返回"
    EndReason.SWITCHED -> "切换到其他应用"
    EndReason.SCREEN_OFF -> "屏幕熄灭"
    EndReason.SHUTDOWN -> "设备关机"
    EndReason.ONGOING -> "仍在前台"
    else -> "会话被后续记录截断"
}
