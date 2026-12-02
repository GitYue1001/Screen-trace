package com.screentrace.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.screentrace.data.EndReason
import com.screentrace.ui.AppViewModel
import com.screentrace.ui.TimelineRow
import com.screentrace.ui.TimelineUi
import com.screentrace.ui.components.AppIcon
import com.screentrace.ui.components.DayStrip
import com.screentrace.ui.components.StatusDot
import com.screentrace.util.Fmt
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(
    vm: AppViewModel,
    ui: TimelineUi,
    onOpenDetail: (String) -> Unit
) {
    var showPicker by remember { mutableStateOf(false) }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        item(key = "datebar") {
            DateBar(
                date = ui.date,
                onPrev = { vm.shiftDate(-1) },
                onNext = { vm.shiftDate(1) },
                onPick = { showPicker = true }
            )
        }
        item(key = "hero") {
            DayHero(ui)
            Spacer(Modifier.height(6.dp))
        }

        if (ui.rows.isEmpty()) {
            item(key = "empty") { EmptyDay(ui) }
        } else {
            items(ui.rows, key = { keyOf(it) }) { row ->
                when (row) {
                    is TimelineRow.App -> AppRow(row, onClick = { onOpenDetail(row.ui.pkg) })
                    is TimelineRow.Off -> GapRow(row.from, row.to, "熄屏", unknown = false)
                    is TimelineRow.Unknown -> GapRow(row.from, row.to, "无采集记录", unknown = true)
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
private fun DayHero(ui: TimelineUi) {
    val h = ui.header
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "屏幕点亮",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = Fmt.duration(h.screenOnMs),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "${h.unlockCount} 次点亮",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "应用前台 ${Fmt.durationCompact(h.appTotalMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            DayStrip(blocks = h.screenBlocks)

            if (h.firstOn != null) {
                Spacer(Modifier.height(10.dp))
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
private fun EmptyDay(ui: TimelineUi) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (ui.loading) "正在读取…" else "这一天没有记录",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "可能的原因：\n" +
                "· 采集服务当时被系统冻结或手动停止\n" +
                "· 权限被系统回收\n" +
                "· 时间超出系统保留使用记录的期限（通常几天）\n\n" +
                "可以回到今天后点「立即补采」尝试回填。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Start
        )
    }
}
