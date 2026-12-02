package com.screentrace.ui.screens

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.HelpOutline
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.screentrace.data.EndReason
import com.screentrace.ui.AppViewModel
import com.screentrace.ui.TimelineRow
import com.screentrace.ui.TimelineUi
import com.screentrace.ui.components.AppIcon
import com.screentrace.ui.components.HourStackBars
import com.screentrace.ui.components.StatusDot
import com.screentrace.util.Fmt
import kotlinx.coroutines.launch
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(
    vm: AppViewModel,
    ui: TimelineUi,
    onOpenDetail: (String) -> Unit
) {
    var showPicker by remember { mutableStateOf(false) }
    var focusHour by remember { mutableIntStateOf(-1) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var dragX by remember { mutableFloatStateOf(0f) }

    // 换日期后旧的高亮小时没有意义，清掉
    LaunchedEffect(ui.date) { focusHour = -1 }

    // 切换筛选后列表内容整体换掉了，回到顶部；否则会停在旧的滚动位置上看着像空了
    LaunchedEffect(focusHour, ui.date) { listState.scrollToItem(0) }

    // 选中某小时后只保留与该小时相交的记录。
    // 熄屏 / 无采集段也要按区间判断而不是按起点：22:00 开始的整夜熄屏，
    // 在凌晨 03 点那一格里起点不在范围内，按起点筛会凭空消失。
    val hourStart = if (focusHour >= 0) Fmt.startOfDay(ui.date) + focusHour * 3_600_000L else 0L
    val hourEnd = hourStart + 3_600_000L
    val rows = if (focusHour < 0) ui.rows else ui.rows.filter { overlapsHour(it, hourStart, hourEnd) }

    // 日期条和概览卡固定，只有下面的记录列表滚动
    Column(
        Modifier
            .fillMaxSize()
            .graphicsLayer { translationX = dragX }
            .pointerInput(Unit) {
                val w = size.width.toFloat()
                var raw = 0f
                // 右滑看前一天、左滑看后一天。跟手位移只做十分之一屏宽的阻尼摆动，
                // 幅度小是故意的：整页平移太多会露出背景，看着像页面被拽飞了。
                // 竖直滚动由列表自己处理，方向判定不同，两者不会互抢。
                detectHorizontalDragGestures(
                    onDragStart = {
                        raw = 0f
                        dragX = 0f
                    },
                    onDragCancel = {
                        scope.launch { animate(dragX, 0f) { v, _ -> dragX = v } }
                    },
                    onDragEnd = {
                        if (raw > w * SWIPE_THRESHOLD) vm.shiftDate(-1)
                        else if (raw < -w * SWIPE_THRESHOLD) vm.shiftDate(1)
                        scope.launch { animate(dragX, 0f) { v, _ -> dragX = v } }
                    },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        raw += amount
                        dragX = (raw * SWIPE_FOLLOW).coerceIn(-w * 0.1f, w * 0.1f)
                    }
                )
            }
    ) {
        DateBar(
            date = ui.date,
            onPrev = { vm.shiftDate(-1) },
            onNext = { vm.shiftDate(1) },
            onPick = { showPicker = true }
        )
        DayHero(
            ui = ui,
            focusHour = focusHour,
            onSelectHour = { hour -> focusHour = if (focusHour == hour) -1 else hour }
        )
        Spacer(Modifier.height(6.dp))

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = 20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (rows.isEmpty()) {
                item(key = "empty") { EmptyDay(ui, focusHour) }
            } else {
                items(rows, key = { keyOf(it) }) { row ->
                    when (row) {
                        is TimelineRow.App -> AppRow(row, onClick = { onOpenDetail(row.ui.pkg) })
                        is TimelineRow.Off -> GapRow(row.from, row.to, "熄屏", unknown = false)
                        is TimelineRow.Unknown -> GapRow(row.from, row.to, "无采集记录", unknown = true)
                    }
                }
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
                        if (!picked.isAfter(LocalDate.now())) vm.selectDate(picked)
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

private fun keyOf(row: TimelineRow): String = when (row) {
    is TimelineRow.App -> "a-${row.ui.id}-${row.ui.start}"
    is TimelineRow.Off -> "o-${row.from}"
    is TimelineRow.Unknown -> "u-${row.from}"
}

/** 横向滑动切日期的触发比例：手指实际移动超过屏宽的这么多才算。 */
private const val SWIPE_THRESHOLD = 0.18f

/** 跟手位移的阻尼系数。1f 是完全跟手，会让整页平移露出背景。 */
private const val SWIPE_FOLLOW = 0.35f

/** 该行是否与 [from, to) 有交集。三类行都按区间判断，不按起点。 */
private fun overlapsHour(row: TimelineRow, from: Long, to: Long): Boolean = when (row) {
    is TimelineRow.App -> row.ui.start < to && row.ui.end > from
    is TimelineRow.Off -> row.from < to && row.to > from
    is TimelineRow.Unknown -> row.from < to && row.to > from
}

@Composable
private fun DateBar(
    date: LocalDate,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onPick: () -> Unit
) {
    val today = LocalDate.now()
    val canGoNext = date.isBefore(today)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onPrev) {
            Icon(Icons.Filled.ChevronLeft, contentDescription = "前一天")
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onPick)
                .padding(vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = Fmt.dayLabel(date, today),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(Modifier.width(6.dp))
                Icon(
                    Icons.Outlined.DateRange,
                    contentDescription = "选择日期",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp)
                )
            }
            Spacer(Modifier.height(1.dp))
            Text(
                text = Fmt.full(date),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(onClick = onNext, enabled = canGoNext) {
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = "后一天",
                tint = if (canGoNext) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                }
            )
        }
    }
}

@Composable
private fun DayHero(
    ui: TimelineUi,
    focusHour: Int,
    onSelectHour: (Int) -> Unit
) {
    val h = ui.header
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(color = MaterialTheme.colorScheme.primary, size = 9.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "亮屏活动时长",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = Fmt.duration(h.screenOnMs),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(Modifier.height(14.dp))
            HourStackBars(
                screenOnMs = h.hourOn,
                selectedHour = focusHour,
                onSelectHour = onSelectHour
            )

            if (focusHour >= 0) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "仅显示 ${twoDigit(focusHour)}:00–${twoDigit(focusHour + 1)}:00 · 再点一次柱子取消",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = "${h.unlockCount} 次点亮 · 应用前台 ${Fmt.durationCompact(h.appTotalMs)}" +
                    " · 息屏活动 ${Fmt.durationCompact(h.offTotalMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (h.firstOn != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "首次点亮 ${Fmt.hm(h.firstOn)}" +
                        (h.lastOff?.let { " · 末次熄屏 ${Fmt.hm(it)}" } ?: ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun twoDigit(hour: Int): String = (hour % 24).toString().padStart(2, '0')

@Composable
private fun AppRow(row: TimelineRow.App, onClick: () -> Unit) {
    val s = row.ui
    val dim = s.noise
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 16.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = Fmt.hm(s.start),
            style = MaterialTheme.typography.labelMedium,
            color = if (dim) {
                MaterialTheme.colorScheme.outline
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.width(44.dp)
        )

        AppIcon(pkg = s.pkg, label = s.label, size = 34.dp)

        Spacer(Modifier.width(11.dp))

        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = s.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (dim) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (s.ongoing) {
                    Spacer(Modifier.width(6.dp))
                    OngoingChip()
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = buildString {
                    append(if (s.ongoing) "至现在" else "至 ${Fmt.hm(s.end)}")
                    if (s.endReason == EndReason.SCREEN_OFF) append(" · 因熄屏结束")
                    if (s.endReason == EndReason.SWITCHED) append(" · 切换到其他应用")
                    if (s.noise) append(" · 不足 1 秒")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.width(10.dp))

        Text(
            text = Fmt.durationCompact(s.duration),
            style = MaterialTheme.typography.labelLarge,
            color = if (dim) {
                MaterialTheme.colorScheme.outline
            } else {
                MaterialTheme.colorScheme.onSurface
            }
        )
    }
}

@Composable
private fun OngoingChip() {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(
            text = "进行中",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer
        )
    }
}

@Composable
private fun GapRow(from: Long, to: Long, label: String, unknown: Boolean) {
    val color = if (unknown) {
        MaterialTheme.colorScheme.tertiary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = Fmt.hm(from),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.width(44.dp)
        )
        Box(
            modifier = Modifier.size(34.dp),
            contentAlignment = Alignment.Center
        ) {
            if (unknown) {
                Icon(
                    Icons.Outlined.HelpOutline,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(17.dp)
                )
            } else {
                StatusDot(color = MaterialTheme.colorScheme.outline, size = 6.dp)
            }
        }
        Spacer(Modifier.width(11.dp))
        Text(
            text = if (unknown) {
                "$label · 这段时间没有采集到数据"
            } else {
                "$label 至 ${Fmt.hm(to)} · ${Fmt.durationCompact(to - from)}"
            },
            style = MaterialTheme.typography.bodySmall,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun EmptyDay(ui: TimelineUi, focusHour: Int = -1) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = when {
                ui.loading -> "正在读取…"
                focusHour >= 0 -> "这一小时没有记录"
                else -> "这一天没有记录"
            },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (focusHour >= 0) {
                "这一小时没有应用在前台，也没有熄屏记录。\n点一下柱子上的其他小时，或者再点一次这根柱子看全天。"
            } else {
                "可能的原因：\n" +
                    "· 采集服务当时被系统冻结或手动停止\n" +
                    "· 权限被系统回收\n" +
                    "· 时间超出系统保留使用记录的期限（通常几天）\n\n" +
                    "可以回到今天后点「立即补采」尝试回填。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Start
        )
    }
}
