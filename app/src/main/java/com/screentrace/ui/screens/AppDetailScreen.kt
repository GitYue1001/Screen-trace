package com.screentrace.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.screentrace.data.EndReason
import com.screentrace.ui.AppDetailUi
import com.screentrace.ui.AppViewModel
import com.screentrace.ui.components.AppIcon
import com.screentrace.ui.components.DailyBars
import com.screentrace.ui.components.DateHeader
import com.screentrace.util.Fmt
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** 可回看的最大天数，与时间线一致。 */
private const val DATE_PAGE_COUNT = 3650

/** 跨页超过这个数就不做滚动动画，否则从今天飞回三个月前会糊成一片。 */
private const val JUMP_PAGES = 3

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
    vm: AppViewModel,
    ui: AppDetailUi,
    onBack: () -> Unit
) {
    var showPicker by remember { mutableStateOf(false) }

    // 页码 ↔ 日期：最后一页是今天。于是「往右划看前一天」和「滑到今天为止滑不动」
    // 都是 pager 的自然行为，不需要在手势回调里手动判断。
    val today = remember { LocalDate.now() }
    val lastPage = DATE_PAGE_COUNT - 1
    fun pageOf(date: LocalDate): Int =
        (lastPage - ChronoUnit.DAYS.between(date, today).toInt()).coerceIn(0, lastPage)
    fun dateOf(page: Int): LocalDate = today.minusDays((lastPage - page).toLong())

    val cache by vm.detailCache.collectAsStateWithLifecycle()
    val pagerState = rememberPagerState(
        initialPage = pageOf(ui.date),
        pageCount = { DATE_PAGE_COUNT }
    )

    // 停稳后把日期交回 ViewModel。详情页不写回时间线的选中日期，这里只改 detail。
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { vm.selectDetailDate(dateOf(it)) }
    }

    // 外部改日期（日历、趋势图点柱子、左右箭头）时把 pager 滚到对应页
    LaunchedEffect(ui.date) {
        val target = pageOf(ui.date)
        if (target == pagerState.currentPage) return@LaunchedEffect
        if (abs(target - pagerState.currentPage) > JUMP_PAGES) {
            pagerState.scrollToPage(target)
        } else {
            pagerState.animateScrollToPage(target)
        }
    }

    Column(Modifier.fillMaxSize()) {
        // 应用身份固定在顶部：滑的是日子，不是「你在看哪个应用」
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 16.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            AppIcon(pkg = ui.pkg, label = ui.label, size = 34.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = ui.label,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                // 名字没解析出来时标题本身就是包名，副标题再写一遍只是重复
                if (ui.label != ui.pkg) {
                    Text(
                        text = ui.pkg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            key = { dateOf(it) }
        ) { page ->
            val date = dateOf(page)
            // 邻页在手指还没松开时就会组合，顺带预取前后一天
            LaunchedEffect(date, ui.pkg) {
                vm.ensureDetail(ui.pkg, date)
                vm.prefetchDetailAround(ui.pkg, date)
            }
            val pageUi = cache[ui.pkg to date]
                ?: ui.takeIf { it.date == date }
                ?: ui.copy(
                    date = date,
                    dayTotalMs = 0,
                    daySessionCount = 0,
                    sessions = emptyList(),
                    weekTrend = emptyList(),
                    weekTotalMs = 0,
                    loading = true
                )
            DetailPage(
                ui = pageUi,
                today = today,
                onPick = { showPicker = true },
                onToday = { vm.selectDetailDate(today) },
                onShift = { vm.selectDetailDate(pageUi.date.plusDays(it.toLong())) },
                onSelectDate = { vm.selectDetailDate(it) }
            )
        }
    }

    if (showPicker) {
        // 用 pager 当前页而不是 ui.date：滑动停稳后 ui.date 还可能停在上一页
        val state = rememberDatePickerState(
            initialSelectedDateMillis = Fmt.utcMillisOf(dateOf(pagerState.currentPage))
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { millis ->
                        val picked = Fmt.dateOfUtc(millis)
                        // 未来日期不开放：那一段必然没有数据，翻过去只会看到空白
                        if (!picked.isAfter(LocalDate.now())) vm.selectDetailDate(picked)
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
 * 一天的内容（日期条 + 摘要卡 + 趋势 + 会话列表）。
 *
 * 日期条放在页内：横滑时它跟着内容一起走，前一天才是完整的一页。
 * 列表滚动位置由每页各自的 LazyColumn 持有，来回滑不会互相带跑。
 */
@Composable
private fun DetailPage(
    ui: AppDetailUi,
    today: LocalDate,
    onPick: () -> Unit,
    onToday: () -> Unit,
    onShift: (Int) -> Unit,
    onSelectDate: (LocalDate) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        DateHeader(
            date = ui.date,
            onPick = onPick,
            onToday = onToday,
            onShift = onShift
        )

        LazyColumn(
            contentPadding = PaddingValues(bottom = 32.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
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
                        // 数据没到之前不摆「0 秒」：那会被当成「这天真的没用过」
                        Text(
                            text = if (ui.loading) "正在读取…" else Fmt.duration(ui.dayTotalMs),
                            style = MaterialTheme.typography.headlineSmall,
                            color = if (ui.loading) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth()) {
                            InfoPair(
                                "打开次数",
                                if (ui.loading) "—" else "${ui.daySessionCount} 次",
                                Modifier.weight(1f)
                            )
                            InfoPair(
                                "7 天累计",
                                if (ui.loading) "—" else Fmt.durationCompact(ui.weekTotalMs),
                                Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            if (ui.loading) return@LazyColumn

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
                                ui.weekTrend.getOrNull(index)?.let { onSelectDate(it.date) }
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
                                    text = "${Fmt.hm(s.start)} – " + when {
                                        s.stale -> "${Fmt.hm(s.end)}（数据止于此）"
                                        s.ongoing -> "现在"
                                        else -> Fmt.hm(s.end)
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (s.ongoing && !s.stale) {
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
    }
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
