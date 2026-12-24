package com.screentrace.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.screentrace.data.BatteryDelta
import com.screentrace.data.EndReason
import com.screentrace.domain.TimelineCompact
import com.screentrace.ui.AppViewModel
import com.screentrace.ui.TimelineRow
import com.screentrace.ui.TimelineUi
import com.screentrace.ui.components.AppIcon
import com.screentrace.ui.components.DateHeader
import com.screentrace.ui.components.HourStackBars
import com.screentrace.ui.components.StatusDot
import com.screentrace.util.Fmt
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** 可回看的最大天数。再往前翻既没有记录，也会让 pager 页码失去意义。 */
private const val PAGE_COUNT = 3650

/** 跨页超过这个数就不做滚动动画：从今天飞到三个月前，动画会糊成一片。 */
private const val JUMP_PAGES = 3

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(
    vm: AppViewModel,
    ui: TimelineUi,
    compact: Boolean,
    onOpenDetail: (String) -> Unit
) {
    var showPicker by remember { mutableStateOf(false) }

    // 页码 ↔ 日期：最后一页是今天，往前一页早一天。
    // 于是「往右划看前一天」和「滑到今天为止滑不动」都成了 pager 的自然行为，
    // 不再需要像以前那样在手势回调里判断 isAfter(now)。
    val today = remember { LocalDate.now() }
    val lastPage = PAGE_COUNT - 1
    fun pageOf(date: LocalDate): Int =
        (lastPage - ChronoUnit.DAYS.between(date, today).toInt()).coerceIn(0, lastPage)
    fun dateOf(page: Int): LocalDate = today.minusDays((lastPage - page).toLong())

    val cache by vm.dayCache.collectAsStateWithLifecycle()
    val pagerState = rememberPagerState(
        initialPage = pageOf(ui.date),
        pageCount = { PAGE_COUNT }
    )

    // 停稳后把日期交回 ViewModel：统计页、详情页、refreshAll 都按它工作
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            vm.selectDate(dateOf(page))
        }
    }

    // 外部改日期（日历、显示今天、读屏翻页）时把 pager 滚到对应页。
    // settle 会把日期写回 ViewModel，同日期的回写在这里正好等于当前页，不会自己拽自己。
    LaunchedEffect(ui.date) {
        val target = pageOf(ui.date)
        if (target == pagerState.currentPage) return@LaunchedEffect
        if (abs(target - pagerState.currentPage) > JUMP_PAGES) {
            pagerState.scrollToPage(target)
        } else {
            pagerState.animateScrollToPage(target)
        }
    }

    HorizontalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
        key = { dateOf(it) }
    ) { page ->
        val date = dateOf(page)
        // 邻页在手指还没松开时就会组合，顺带预取前后一天：
        // 否则停下那一刻先露出「正在读取…」，再被内容顶掉，像闪了一下。
        LaunchedEffect(date) {
            vm.ensureDay(date)
            vm.prefetchAround(date)
        }
        DayPage(
            date = date,
            ui = cache[date] ?: TimelineUi.empty(date, loading = true),
            compact = compact,
            onPick = { showPicker = true },
            onToday = { vm.selectDate(LocalDate.now()) },
            onShift = { vm.shiftDate(it.toLong()) },
            onOpenDetail = onOpenDetail
        )
    }

    if (showPicker) {
        // 用 pager 当前页而不是 ui.date：滑动停稳后 ui.date 还要等一次查询才更新，
        // 滑完立刻点日历会打开前一天。
        val state = rememberDatePickerState(
            initialSelectedDateMillis = Fmt.utcMillisOf(dateOf(pagerState.currentPage))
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

/**
 * 一天的完整内容（日期条 + 概览卡 + 记录列表）。
 *
 * pager 里当前页和邻页同时存在，所以小时筛选和列表滚动位置必须留在页内：
 * 共用一份会让邻页把你的筛选清掉，横滑回来时还停在被别人动过的状态上。
 */
@Composable
private fun DayPage(
    date: LocalDate,
    ui: TimelineUi,
    compact: Boolean,
    onPick: () -> Unit,
    onToday: () -> Unit,
    onShift: (Int) -> Unit,
    onOpenDetail: (String) -> Unit
) {
    var focusHour by remember(date) { mutableIntStateOf(-1) }
    var expandedAnchors by remember(date) { mutableStateOf(emptySet<Long>()) }
    val listState = rememberLazyListState()

    // 切换筛选后列表内容整体换掉了，回到顶部；否则会停在旧的滚动位置上看着像空了
    LaunchedEffect(focusHour) { listState.scrollToItem(0) }
    LaunchedEffect(compact) { listState.scrollToItem(0) }

    // 选中某小时后只保留与该小时相交的记录。
    // 熄屏 / 无采集段也要按区间判断而不是按起点：22:00 开始的整夜熄屏，
    // 在凌晨 03 点那一格里起点不在范围内，按起点筛会凭空消失。
    val hourStart = if (focusHour >= 0) Fmt.startOfDay(date) + focusHour * 3_600_000L else 0L
    val hourEnd = hourStart + 3_600_000L
    val showBattery = focusHour < 0
    val rows = if (showBattery) {
        ui.rows
    } else {
        ui.rows.filter { it !is TimelineRow.SessionDelta && overlapsHour(it, hourStart, hourEnd) }
    }
    val displayRows = if (compact) TimelineCompact.fold(rows, expandedAnchors) else rows

    // 日期行和概览卡固定，只有下面的记录列表滚动
    Column(Modifier.fillMaxSize()) {
        DateHeader(
            date = date,
            onPick = onPick,
            onToday = onToday,
            onShift = onShift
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
                items(displayRows, key = { keyOf(it) }) { row ->
                    when (row) {
                        is TimelineRow.App -> AppRow(
                            row,
                            showBattery = showBattery,
                            onClick = { onOpenDetail(row.ui.pkg) }
                        )
                        is TimelineRow.Off -> GapRow(
                            row.from, row.to, "熄屏", unknown = false,
                            battery = if (showBattery) row.battery else null
                        )
                        is TimelineRow.Unknown -> GapRow(
                            row.from, row.to, "无采集记录", unknown = true,
                            battery = if (showBattery) row.battery else null
                        )
                        is TimelineRow.SessionDelta -> SessionDeltaRow(row)
                        is TimelineRow.MoreApps -> MoreAppsRow(
                            row = row,
                            expanded = row.anchor in expandedAnchors,
                            showBattery = showBattery,
                            onClick = {
                                expandedAnchors = if (row.anchor in expandedAnchors) {
                                    expandedAnchors - row.anchor
                                } else {
                                    expandedAnchors + row.anchor
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

private fun keyOf(row: TimelineRow): String = when (row) {
    is TimelineRow.App -> "a-${row.ui.id}-${row.ui.start}"
    is TimelineRow.Off -> "o-${row.from}"
    is TimelineRow.Unknown -> "u-${row.from}"
    is TimelineRow.SessionDelta -> "sd-${row.from}-${row.to}"
    is TimelineRow.MoreApps -> "m-${row.anchor}"
}

/** 该行是否与 [from, to) 有交集。三类行都按区间判断，不按起点。 */
private fun overlapsHour(row: TimelineRow, from: Long, to: Long): Boolean = when (row) {
    is TimelineRow.App -> row.ui.start < to && row.ui.end > from
    is TimelineRow.Off -> row.from < to && row.to > from
    is TimelineRow.Unknown -> row.from < to && row.to > from
    is TimelineRow.SessionDelta -> false
    is TimelineRow.MoreApps -> false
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
            // 不再有「● 亮屏活动时长」这行标签：日期行就在正上方，
            // 再写一遍说明等于占一行高度说废话。下面的统计行会交代口径。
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
@OptIn(ExperimentalLayoutApi::class)
private fun AppRow(row: TimelineRow.App, showBattery: Boolean, onClick: () -> Unit) {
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
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = s.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (dim) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (s.ongoing && !s.stale) {
                    OngoingChip()
                }
                if (showBattery) {
                    row.unlockLevel?.let { level ->
                        BatteryTag(
                            text = "解锁电量 $level%",
                            background = MaterialTheme.colorScheme.primaryContainer,
                            foreground = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    row.currentLevel?.let { level ->
                        BatteryTag(
                            text = "当前电量 $level%",
                            background = MaterialTheme.colorScheme.secondaryContainer,
                            foreground = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    row.lockLevel?.let { level ->
                        BatteryTag(
                            text = "息屏时电量 $level%",
                            background = MaterialTheme.colorScheme.surfaceVariant,
                            foreground = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = buildString {
                    // stale 的会话 end 只是上次采集的时刻，写「至现在」是在骗人
                    when {
                        s.stale -> append("数据止于 ${Fmt.hm(s.end)}")
                        s.ongoing -> append("至现在")
                        else -> append("至 ${Fmt.hm(s.end)}")
                    }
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
private fun BatteryTag(
    text: String,
    background: Color,
    foreground: Color
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = foreground,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(background)
            .padding(horizontal = 5.dp, vertical = 1.dp)
    )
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
private fun MoreAppsRow(
    row: TimelineRow.MoreApps,
    expanded: Boolean,
    showBattery: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 14.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SessionDeltaCell(if (showBattery) row.delta else null)
        Spacer(Modifier.width(4.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    if (expanded) MaterialTheme.colorScheme.secondaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant
                )
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (expanded) {
                    "收起详情"
                } else {
                    "查看详情 · 本次亮屏还有 ${row.hiddenCount} 段应用"
                },
                style = MaterialTheme.typography.labelMedium,
                color = if (expanded) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
    }
}

@Composable
private fun SessionDeltaRow(row: TimelineRow.SessionDelta) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 14.dp, top = 3.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SessionDeltaCell(row.delta)
        Spacer(Modifier.width(4.dp))
    }
}

@Composable
private fun SessionDeltaCell(delta: BatteryDelta?) {
    Box(
        modifier = Modifier.width(44.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (delta != null) {
            Text(
                text = batteryChangeText(delta),
                style = MaterialTheme.typography.labelSmall,
                color = batteryChangeColor(delta),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun batteryChangeColor(delta: BatteryDelta): Color = when {
    delta.change < 0 -> MaterialTheme.colorScheme.tertiary
    delta.change > 0 -> MaterialTheme.colorScheme.secondary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun GapRow(
    from: Long,
    to: Long,
    label: String,
    unknown: Boolean,
    battery: BatteryDelta? = null
) {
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
        Column(Modifier.weight(1f)) {
            Text(
                text = if (unknown) {
                    "$label · 这段时间没有采集到数据"
                } else {
                    "$label 至 ${Fmt.hm(to)} · ${Fmt.durationCompact(to - from)}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (battery != null) {
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "锁屏 ${battery.startLevel}% → 解锁 ${battery.endLevel}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = batteryChangeText(battery),
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            battery.change < 0 -> MaterialTheme.colorScheme.tertiary
                            battery.change > 0 -> MaterialTheme.colorScheme.secondary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1
                    )
                }
            }
        }
    }
}

private fun batteryChangeText(delta: BatteryDelta): String = when {
    delta.change < 0 -> "耗电 ${-delta.change}%"
    delta.change > 0 -> "充电 +${delta.change}%"
    else -> "电量不变"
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
