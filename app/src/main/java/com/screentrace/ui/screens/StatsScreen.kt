package com.screentrace.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.screentrace.ui.AppViewModel
import com.screentrace.ui.StatsUi
import com.screentrace.ui.components.AppIcon
import com.screentrace.ui.components.DailyBars
import com.screentrace.ui.components.DateHeader
import com.screentrace.ui.components.HourlyBars
import com.screentrace.ui.components.RatioBar
import com.screentrace.util.Fmt
import com.screentrace.util.AppInfo
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.launch
import kotlin.math.abs

/** 「单日」可回看的最大天数，与时间线一致。 */
private const val STATS_DAY_COUNT = 3650

/** 「近 7 天」那一页的页号：紧跟在今天后面，左滑越过今天即进入，右滑回到今天。 */
private const val STATS_RANGE_PAGE = STATS_DAY_COUNT

/** 总页数：3650 个单日页 + 1 个「近 7 天」页。 */
private const val STATS_PAGE_COUNT = STATS_DAY_COUNT + 1

/** 跨页超过这个数就不做滚动动画，直接跳过去。 */
private const val STATS_JUMP_PAGES = 3

@Composable
fun StatsScreen(
    vm: AppViewModel,
    onOpenDetail: (String, LocalDate) -> Unit
) {
    // 进入统计页时停在哪一页由「统计默认范围」决定；之后页与范围一一对应：
    // 第 0–3649 页是单日（最后一天是今天），第 3650 页是近 7 天。
    val initialRange = remember { vm.statsRange.value }
    val today = remember { LocalDate.now() }
    val pagerState = rememberPagerState(
        initialPage = if (initialRange == 7) STATS_RANGE_PAGE else STATS_DAY_COUNT - 1,
        pageCount = { STATS_PAGE_COUNT }
    )
    val scope = rememberCoroutineScope()

    // 上方标签的高亮进度：今天页（3649）为 0，近 7 天页（3650）为 1，
    // 手指拖动 / 点击切换动画过程中实时变化，高亮块跟着 pager 一起滑
    val rangeProgress = {
        ((pagerState.currentPage + pagerState.currentPageOffsetFraction) -
            (STATS_DAY_COUNT - 1)).coerceIn(0f, 1f)
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 10.dp)) {
            Text(
                text = "统计",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        RangeSelector(
            progress = rangeProgress,
            onSelect = { days ->
                val target = if (days == 7) STATS_RANGE_PAGE else STATS_DAY_COUNT - 1
                scope.launch {
                    val cur = pagerState.currentPage
                    if (target == cur) return@launch
                    // 与日历跳转同一规则：跨得远就直接跳，不做一长串翻页动画
                    if (abs(target - cur) > STATS_JUMP_PAGES) {
                        pagerState.scrollToPage(target)
                    } else {
                        pagerState.animateScrollToPage(target)
                    }
                }
            }
        )
        Spacer(Modifier.height(12.dp))

        StatsPager(vm, pagerState, today, onOpenDetail)
    }
}

/**
 * 「单日 / 近 7 天」切换条。
 *
 * 高亮不直接切选中态，而是按 [progress]（0 = 单日，1 = 近 7 天）在两个槽位间平移，
 * 文字颜色同步渐变：手指拖到一半松开或点击动画滚动时，高亮块跟着下方页面一起滑，
 * 不会出现内容已经换页、标签还停在旧位置或等停稳才跳过去的延迟感。
 */
@Composable
private fun RangeSelector(progress: () -> Float, onSelect: (Int) -> Unit) {
    val options = listOf(1 to "单日", 7 to "近 7 天")
    val fraction = progress()
    val shape = RoundedCornerShape(10.dp)
    val idleBg = MaterialTheme.colorScheme.surface
    val activeBg = MaterialTheme.colorScheme.primary
    val idleText = MaterialTheme.colorScheme.onSurfaceVariant
    val activeText = MaterialTheme.colorScheme.onPrimary

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .height(40.dp)
    ) {
        val gap = 8.dp
        val slotWidth = (maxWidth - gap) / 2

        // 两个槽位的底色
        Row(Modifier.matchParentSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            options.forEach { (days, _) ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(shape)
                        .background(idleBg)
                        .clickable { onSelect(days) }
                )
            }
        }

        // 高亮块：随 pager 进度在两个槽位之间平移
        Box(
            modifier = Modifier
                .offset(x = (slotWidth + gap) * fraction)
                .width(slotWidth)
                .fillMaxHeight()
                .clip(shape)
                .background(activeBg)
        )

        // 文字层：颜色随高亮块靠近 / 离开而渐变
        Row(Modifier.matchParentSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            options.forEachIndexed { index, (days, label) ->
                val weight = if (index == 0) 1f - fraction else fraction
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { onSelect(days) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        color = lerp(idleText, activeText, weight)
                    )
                }
            }
        }
    }
}

/**
 * 统计内容的一整条横滑：3650 个单日页 + 末尾 1 个「近 7 天」页。
 *
 * 单日与近 7 天共用同一个 pager，所以越界切换和翻日期是同一套手感：
 * 今天（第 3649 页）继续向左滑就翻到第 3650 页「近 7 天」，向右滑又回到今天；
 * 「近 7 天」是最末一页，再向左滑滑不动。每页内容分别是那一天的统计与 7 天聚合。
 * 每次进入都停在哪一页由调用方的 initialPage 决定，不记上次翻到了哪天。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ColumnScope.StatsPager(
    vm: AppViewModel,
    pagerState: PagerState,
    today: LocalDate,
    onOpenDetail: (String, LocalDate) -> Unit
) {
    var showPicker by remember { mutableStateOf(false) }
    var jumpTo by remember { mutableStateOf<LocalDate?>(null) }

    val lastPage = STATS_DAY_COUNT - 1
    fun pageOf(date: LocalDate): Int =
        (lastPage - ChronoUnit.DAYS.between(date, today).toInt()).coerceIn(0, lastPage)
    fun dateOf(page: Int): LocalDate = today.minusDays((lastPage - page).toLong())

    val cache by vm.statsDayCache.collectAsStateWithLifecycle()
    val range7 by vm.statsRange7.collectAsStateWithLifecycle()

    HorizontalPager(
        state = pagerState,
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f),
        key = { page -> if (page == STATS_RANGE_PAGE) "__range7__" else dateOf(page) }
    ) { page ->
        if (page == STATS_RANGE_PAGE) {
            // 正常路径下进统计页时已经预取好，这里只是兜底（如默认范围就是近 7 天）
            LaunchedEffect(Unit) { vm.ensureRangeStats7() }
            RangeStatsPage(range7, onOpenDetail)
        } else {
            val date = dateOf(page)
            // 邻页在手指还没松开时就会组合，顺带预取前后一天；
            // 停在今天这页时把左邻的近 7 天也一起预取，滑过去直接有内容
            LaunchedEffect(date) {
                vm.ensureStatsDay(date)
                vm.prefetchStatsAround(date)
                if (date == today) vm.ensureRangeStats7()
            }
            DayStatsPage(
                date = date,
                today = today,
                ui = cache[date],
                onPick = { showPicker = true },
                onToday = { jumpTo = today },
                onOpenDetail = onOpenDetail
            )
        }
    }

    // 日历挑了一天或点了「显示今天」：滚到对应页。
    // jumpTo 必须在滚动完成后再清空——提前清会改 key 把正在播的滚动动画取消掉。
    LaunchedEffect(jumpTo) {
        val target = jumpTo ?: return@LaunchedEffect
        val targetPage = pageOf(target)
        if (targetPage != pagerState.currentPage) {
            if (abs(targetPage - pagerState.currentPage) > STATS_JUMP_PAGES) {
                pagerState.scrollToPage(targetPage)
            } else {
                pagerState.animateScrollToPage(targetPage)
            }
        }
        jumpTo = null
    }

    if (showPicker) {
        // 用 pager 当前页而不是别的状态：滑完立刻点日历，打开的是眼前这一天
        val state = rememberDatePickerState(
            initialSelectedDateMillis = Fmt.utcMillisOf(dateOf(pagerState.currentPage))
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { millis ->
                        val picked = Fmt.dateOfUtc(millis)
                        // 未来日期不开放：那一段必然没有数据
                        if (!picked.isAfter(LocalDate.now())) jumpTo = picked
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

/** 「单日」里的一天：日期条 + 摘要卡 + 时段分布 + 应用使用排行 + 口径脚注。 */
@Composable
private fun DayStatsPage(
    date: LocalDate,
    today: LocalDate,
    ui: StatsUi?,
    onPick: () -> Unit,
    onToday: () -> Unit,
    onOpenDetail: (String, LocalDate) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        DateHeader(
            date = date,
            onPick = onPick,
            onToday = onToday
        )
        if (ui == null) {
            // 邻页数据还没到：明确写读取中，不要先摆一个全 0 的页面再被顶掉
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "正在读取…",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                item(key = "summary") { SummaryCard(ui, isToday = date == today) }
                item(key = "hourly") { HourlyCard(ui) }
                item(key = "topapps") { TopAppsCard(ui, date, onOpenDetail) }
                item(key = "footnote") { StatsFootnote() }
            }
        }
    }
}

/** 「近 7 天」聚合页：数据还没算完时先显示读取中，不拿单日的数据顶替。 */
@Composable
private fun RangeStatsPage(
    ui: StatsUi?,
    onOpenDetail: (String, LocalDate) -> Unit
) {
    if (ui == null) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "正在读取…",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }
    RangeStatsList(ui, onOpenDetail)
}

/** 「近 7 天」聚合视图：与原来 7 天模式一致，只少了 30 天选项。 */
@Composable
private fun RangeStatsList(
    ui: StatsUi,
    onOpenDetail: (String, LocalDate) -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(bottom = 20.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "summary") { SummaryCard(ui) }

        item(key = "trend") { TrendCard(ui) }

        item(key = "hourly") { HourlyCard(ui) }

        item(key = "topapps") { TopAppsCard(ui, LocalDate.now(), onOpenDetail) }

        item(key = "footnote") { StatsFootnote() }
    }
}

@Composable
private fun StatsFootnote() {
    Text(
        text = "统计口径：会话按时段裁剪后累加，跨零点的会话会分别计入两天；" +
            "不足 1 秒的误触会话不计入时长。",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)
    )
}

@Composable
private fun SummaryCard(ui: StatsUi, isToday: Boolean = false) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(Modifier.padding(18.dp)) {
            Text(
                text = when {
                    ui.rangeDays != 1 -> "${ui.rangeDays} 天累计点亮"
                    isToday -> "今日屏幕点亮"
                    else -> "当日屏幕点亮"
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = Fmt.duration(ui.screenOnMs),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth()) {
                MiniStat("日均", Fmt.durationCompact(ui.dailyAvgScreenMs), Modifier.weight(1f))
                MiniStat("点亮次数", "${ui.unlockCount} 次", Modifier.weight(1f))
                MiniStat("应用前台", Fmt.durationCompact(ui.totalAppMs), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String, modifier: Modifier = Modifier) {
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
private fun TrendCard(ui: StatsUi) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(Modifier.padding(18.dp)) {
            Text(
                text = "每日点亮时长",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(14.dp))
            DailyBars(
                values = ui.dailyScreen.map { it.value },
                labels = ui.dailyScreen.map { Fmt.md(it.date).replace("月", "/").replace("日", "") }
            )
        }
    }
}

@Composable
private fun HourlyCard(ui: StatsUi) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "时段分布",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (ui.rangeDays == 1) "按小时" else "日均每小时",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(14.dp))
            HourlyBars(values = ui.hourlyAvg)
        }
    }
}

@Composable
private fun TopAppsCard(
    ui: StatsUi,
    date: LocalDate,
    onOpenDetail: (String, LocalDate) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(Modifier.padding(vertical = 16.dp)) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "应用使用排行",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "${ui.topApps.size} 个应用",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(8.dp))

            if (ui.topApps.isEmpty()) {
                Text(
                    text = if (ui.rangeDays == 1) "这一天没有应用前台记录" else "这段时间没有应用前台记录",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 18.dp)
                )
                return@Column
            }

            val maxDuration = ui.topApps.first().durationMs.coerceAtLeast(1L)
            val total = ui.topApps.sumOf { it.durationMs }.coerceAtLeast(1L)

            ui.topApps.take(12).forEachIndexed { index, item ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 64.dp, end = 18.dp),
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                }
                val label = AppInfo.label(item.pkg)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenDetail(item.pkg, date) }
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${index + 1}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(16.dp)
                    )
                    AppIcon(pkg = item.pkg, label = label, size = 32.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                                maxLines = 1
                            )
                            Text(
                                text = Fmt.durationCompact(item.durationMs),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        RatioBar(
                            ratio = item.durationMs.toFloat() / maxDuration,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "${Fmt.percent(item.durationMs, total)} · ${item.sessionCount} 次打开",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
