package com.screentrace.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.screentrace.data.EndReason
import com.screentrace.domain.BatteryTimeline
import com.screentrace.ui.AppViewModel
import com.screentrace.ui.CompactTimeline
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
    val settings by vm.settings.collectAsStateWithLifecycle()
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
            onPick = { showPicker = true },
            onToday = { vm.selectDate(LocalDate.now()) },
            onShift = { vm.shiftDate(it.toLong()) },
            onOpenDetail = onOpenDetail,
            compact = settings.compactTimeline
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
    onPick: () -> Unit,
    onToday: () -> Unit,
    onShift: (Int) -> Unit,
    onOpenDetail: (String) -> Unit,
    compact: Boolean
) {
    var focusHour by remember(date) { mutableIntStateOf(-1) }
    // 展开的亮屏段按点亮时刻记，页面重建后仍记得展开状态；各天互不干扰
    var expandedSegments by rememberSaveable(
        date,
        saver = listSaver<MutableState<Set<Long>>, Long>(
            save = { it.value.toList() },
            restore = { mutableStateOf(it.toSet()) }
        )
    ) { mutableStateOf(emptySet()) }
    val listState = rememberLazyListState()

    // 切换筛选后列表内容整体换掉了，回到顶部；否则会停在旧的滚动位置上看着像空了
    LaunchedEffect(focusHour) { listState.scrollToItem(0) }

    // 选中某小时后只保留与该小时相交的记录。
    // 熄屏 / 无采集段也要按区间判断而不是按起点：22:00 开始的整夜熄屏，
    // 在凌晨 03 点那一格里起点不在范围内，按起点筛会凭空消失。
    val hourStart = if (focusHour >= 0) Fmt.startOfDay(date) + focusHour * 3_600_000L else 0L
    val hourEnd = hourStart + 3_600_000L
    val filtered = if (focusHour < 0) ui.rows else ui.rows.filter { overlapsHour(it, hourStart, hourEnd) }
    val rows = if (compact) {
        CompactTimeline.fold(filtered, ui.screenSpans, expandedSegments, ui.usageDeltas)
    } else {
        filtered
    }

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
                items(rows, key = { keyOf(it) }) { row ->
                    when (row) {
                        is TimelineRow.App -> AppRow(row, onClick = { onOpenDetail(row.ui.pkg) })
                        is TimelineRow.Off -> GapRow(row.from, row.to, "熄屏", unknown = false)
                        is TimelineRow.Unknown -> GapRow(row.from, row.to, "无采集记录", unknown = true)
                        is TimelineRow.Battery -> BatteryRow(row)
                        is TimelineRow.Details -> DetailsRow(row, onToggle = {
                            expandedSegments = if (row.expanded) {
                                expandedSegments - row.segmentKey
                            } else {
                                expandedSegments + row.segmentKey
                            }
                        })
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
    is TimelineRow.Details -> "d-${row.segmentKey}-${row.expanded}"
    is TimelineRow.Battery -> "bat-${row.key}"
}

/** 该行是否与 [from, to) 有交集。三类行都按区间判断，不按起点。 */
private fun overlapsHour(row: TimelineRow, from: Long, to: Long): Boolean = when (row) {
    is TimelineRow.App -> row.ui.start < to && row.ui.end > from
    is TimelineRow.Off -> row.from < to && row.to > from
    is TimelineRow.Unknown -> row.from < to && row.to > from
    is TimelineRow.Battery -> row.start < to && row.end > from
    // 折叠行在小时筛选之后才生成，不会走到这里
    is TimelineRow.Details -> true
}

@Composable
private fun BatteryRow(row: TimelineRow.Battery) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = Fmt.hm(row.start),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.width(44.dp)
        )
        Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Outlined.BatteryStd,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }
        Spacer(Modifier.width(11.dp))
        Text(
            text = batteryRowText(row),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

private fun batteryRowText(row: TimelineRow.Battery): String {
    val s = row.segment
    val sb = StringBuilder()
    if (row.lockPeriod) {
        sb.append(if (row.crossDay) "跨夜锁屏" else "锁屏期间")
        sb.append(" · ")
    } else {
        sb.append("本段亮屏 · ")
    }
    when {
        s.startLevel != null && s.endLevel != null && s.delta != null -> {
            if (row.lockPeriod) {
                sb.append("锁屏 ${s.startLevel}% → 解锁 ${s.endLevel}% · ")
            } else {
                sb.append("解锁 ${s.startLevel}% → 锁屏 ${s.endLevel}% · ")
            }
            sb.append(BatteryTimeline.deltaText(s.delta))
        }
        row.lockPeriod && s.ongoing && s.startLevel != null ->
            sb.append("锁屏 ${s.startLevel}% · 待解锁后结算")
        !row.lockPeriod && s.ongoing && s.startLevel != null ->
            sb.append("解锁 ${s.startLevel}% · 亮屏中")
        s.startLevel != null ->
            sb.append("${if (row.lockPeriod) "锁屏" else "解锁"} ${s.startLevel}%")
        s.endLevel != null ->
            sb.append("${if (row.lockPeriod) "解锁" else "锁屏"} ${s.endLevel}%")
    }
    return sb.toString()
}

@Composable
private fun DetailsRow(row: TimelineRow.Details, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(Modifier.width(44.dp))
        Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = if (row.expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(Modifier.width(11.dp))
        val label = if (row.expanded) {
            "收起中间 ${row.hiddenCount} 条"
        } else {
            "查看详情 · 中间还有 ${row.hiddenCount} 条"
        }
        Text(
            // 该亮屏段的耗电/充电量并到这里：有折叠行时不再单独显示「本段亮屏」电量行
            text = row.batteryDelta?.let { "$label · ${BatteryTimeline.deltaText(it)}" } ?: label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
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
                if (s.ongoing && !s.stale) {
                    Spacer(Modifier.width(6.dp))
                    OngoingChip()
                }
                // 边界电量贴到对应应用行：解锁后第一个应用 / 锁屏前最后一个应用 / 进行中应用
                row.battery.unlock?.let {
                    Spacer(Modifier.width(6.dp))
                    BatteryTag("解锁 $it%")
                }
                row.battery.lock?.let {
                    Spacer(Modifier.width(6.dp))
                    BatteryTag("熄屏 $it%")
                }
                row.battery.current?.let {
                    Spacer(Modifier.width(6.dp))
                    BatteryTag("当前 $it%")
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

/** 应用行上的电量标签：解锁 / 熄屏 / 当前 */
@Composable
private fun BatteryTag(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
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
