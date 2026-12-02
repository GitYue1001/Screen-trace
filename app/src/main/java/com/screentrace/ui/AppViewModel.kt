package com.screentrace.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.screentrace.collect.CollectWorker
import com.screentrace.collect.CollectorService
import com.screentrace.collect.Permissions
import com.screentrace.collect.UsageCollector
import com.screentrace.data.EventRepository
import com.screentrace.data.IngestResult
import com.screentrace.data.Prefs
import com.screentrace.data.ScreenSession
import com.screentrace.util.AppInfo
import com.screentrace.util.CsvExport
import com.screentrace.util.Fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.atomic.AtomicInteger

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx = app.applicationContext
    private val repo = EventRepository(ctx)
    private val prefs = Prefs(ctx)
    private val collector = UsageCollector(ctx)

    val perms = MutableStateFlow(PermUi(false, false, false))
    val selectedDate = MutableStateFlow(LocalDate.now())
    val timeline = MutableStateFlow(TimelineUi.empty(LocalDate.now(), loading = true))
    val stats = MutableStateFlow(StatsUi.empty(7))
    val settings = MutableStateFlow(SettingsUi())
    val detail = MutableStateFlow<AppDetailUi?>(null)

    /**
     * 详情页请求序号。
     * 连点日期左右箭头会并发发起多次查询，而 IO 线程完成顺序不保证与发起顺序一致；
     * 只让「最后一次请求」写回 UI，否则会出现点两下停在中间那天、或者旧数据覆盖新数据。
     */
    private val detailSeq = AtomicInteger(0)
    val statsRange = MutableStateFlow(7)
    val ingesting = MutableStateFlow(false)

    private val _message = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val message = _message.asSharedFlow()

    init {
        refreshAll()
    }

    // ------------------------------------------------------------------ 刷新

    fun refreshAll() {
        viewModelScope.launch {
            refreshPermissions()
            loadTimeline(selectedDate.value)
            loadStats(statsRange.value)
            loadSettings()
            // 详情页打开时同步刷新，沿用详情自身的日期（可能不是时间线当前日期）
            detail.value?.let { loadDetail(it.pkg, it.date) }
        }
    }

    suspend fun refreshPermissions() {
        perms.value = withContext(Dispatchers.IO) {
            PermUi(
                usageAccess = Permissions.hasUsageAccess(ctx),
                notifications = Permissions.hasNotificationPermission(ctx),
                batteryWhitelist = Permissions.isIgnoringBatteryOptimizations(ctx)
            )
        }
    }

    fun selectDate(date: LocalDate) {
        if (date == selectedDate.value) return
        selectedDate.value = date
        viewModelScope.launch { loadTimeline(date) }
    }

    fun shiftDate(days: Long) {
        val next = selectedDate.value.plusDays(days)
        if (next.isAfter(LocalDate.now())) return
        selectDate(next)
    }

    fun setStatsRange(days: Int) {
        if (statsRange.value == days) return
        statsRange.value = days
        viewModelScope.launch { loadStats(days) }
    }

    // ------------------------------------------------------------------ 采集动作

    fun ingestNow() {
        if (ingesting.value) return
        viewModelScope.launch {
            ingesting.value = true
            val result = withContext(Dispatchers.IO) {
                runCatching { collector.ingest() }.getOrElse {
                    com.screentrace.data.IngestResult.fail(it.message ?: "采集失败")
                }
            }
            ingesting.value = false
            _message.emit(result.reason)
            refreshAll()
        }
    }

    fun setCollecting(enabled: Boolean) {
        prefs.collectingEnabled = enabled
        if (enabled) {
            CollectWorker.schedule(ctx)
            if (Permissions.hasUsageAccess(ctx)) CollectorService.start(ctx)
        } else {
            CollectorService.stop(ctx)
            CollectWorker.cancel(ctx)
        }
        settings.value = settings.value.copy(collecting = enabled)
    }

    fun setRetentionDays(days: Int) {
        prefs.retentionDays = days
        settings.value = settings.value.copy(retentionDays = days)
        if (days > 0) {
            viewModelScope.launch(Dispatchers.IO) {
                val cutoff = System.currentTimeMillis() - days * 86_400_000L
                repo.pruneBefore(cutoff)
            }
        }
    }

    fun clearAllData() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.clearAll() }
            _message.emit("已清空全部记录")
            refreshAll()
        }
    }

    fun exportCsv() {
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) { CsvExport.export(ctx, repo) }
            if (file == null) {
                _message.emit("导出失败")
            } else {
                CsvExport.share(ctx, file)
            }
        }
    }

    /**
     * 打开应用详情。
     *
     * date 必须显式给定：从时间线进入时沿用当前选中日期（用户正在看那一天的上下文），
     * 从统计页进入时必须传今天——统计页按「近 7 / 30 天」聚合，不存在某一天的上下文，
     * 若沿用时间线停留的旧日期，会出现「点的是 30 天排行，进去却是三周前那天」的错位。
     */
    fun openDetail(pkg: String, date: LocalDate = selectedDate.value) {
        viewModelScope.launch { loadDetail(pkg, date) }
    }

    /**
     * 在详情页内切换日期（−1 / +1 天）。
     *
     * 刻意不同步 selectedDate：详情页是「钻进某个应用」的局部视图，
     * 在这里翻日期不应该悄悄改动你返回后看到的时间线。返回仍然回到进入时的位置。
     * 未来日期不开放——那一段必然没有数据，翻过去只会看到空白。
     */
    fun shiftDetailDate(delta: Int) {
        val cur = detail.value ?: return
        val next = cur.date.plusDays(delta.toLong())
        if (next.isAfter(LocalDate.now())) return
        viewModelScope.launch { loadDetail(cur.pkg, next) }
    }

    /** 详情页内直接选日期（日期选择器）。 */
    fun selectDetailDate(date: LocalDate) {
        val cur = detail.value ?: return
        if (date.isAfter(LocalDate.now())) return
        if (date == cur.date) return
        viewModelScope.launch { loadDetail(cur.pkg, date) }
    }

    fun closeDetail() {
        // 让在途请求作废：否则点了应用又立刻返回时，查询结果晚到会把详情页「弹回来」
        detailSeq.incrementAndGet()
        detail.value = null
    }

    fun notify(msg: String) {
        viewModelScope.launch { _message.emit(msg) }
    }

    // ------------------------------------------------------------------ 时间线

    private suspend fun loadTimeline(date: LocalDate) = withContext(Dispatchers.IO) {
        val dayStart = Fmt.startOfDay(date)
        val dayEnd = Fmt.endOfDay(date)

        val labels = repo.appLabels()
        val screens = repo.screenSessions(dayStart, dayEnd)
        val apps = repo.appSessions(dayStart, dayEnd)
        val (minEvent, maxEvent) = repo.eventSpanIn(dayStart, dayEnd)

        val screenOnMs = screens.sumOf { overlap(it.start, it.end, dayStart, dayEnd) }
        val unlockCount = screens.count { it.start in dayStart until dayEnd }
        val firstOn = screens.firstOrNull { it.start in dayStart until dayEnd }?.start
        val lastOff = screens.lastOrNull { it.end in dayStart..dayEnd }?.end

        val appRows = apps.mapNotNull { s ->
            val span = clip(s.start, s.end, dayStart, dayEnd) ?: return@mapNotNull null
            TimelineRow.App(
                AppSessionUi(
                    id = s.id,
                    pkg = s.pkg,
                    label = AppInfo.label(s.pkg, labels[s.pkg]),
                    start = span.first,
                    end = span.second,
                    duration = span.second - span.first,
                    ongoing = s.ongoing,
                    endReason = s.endReason,
                    noise = span.second - span.first < EventRepository.MIN_SESSION_MS
                )
            )
        }

        val gapRows = buildGapRows(screens, dayStart, dayEnd, minEvent, maxEvent)

        val rows = (appRows + gapRows).sortedByDescending { it.start }

        val hourOn = LongArray(24)
        val hourOff = LongArray(24)
        for (s in screens) addHourSlices(hourOn, s.start, s.end, dayStart, dayEnd)
        // 「息屏活动」只算活跃期内的短暂熄屏：相邻两次点亮之间的空隙短于 IDLE_GAP 才算。
        // 整夜那种长熄屏是人离开手机，不属于「活动」，画进柱子里会把夜间填满，反而看不出作息。
        for (i in 0 until screens.size - 1) {
            val from = screens[i].end
            val to = screens[i + 1].start
            if (to - from in 1..IDLE_GAP_MS) addHourSlices(hourOff, from, to, dayStart, dayEnd)
        }

        val ui = TimelineUi(
            date = date,
            loading = false,
            hasData = minEvent != 0L || rows.isNotEmpty(),
            header = DayHeaderUi(
                screenOnMs = screenOnMs,
                appTotalMs = appRows.filter { !it.ui.noise }.sumOf { it.ui.duration },
                unlockCount = unlockCount,
                firstOn = firstOn,
                lastOff = lastOff,
                hourOn = hourOn.toList(),
                hourOff = hourOff.toList()
            ),
            rows = rows
        )

        // 连续快滑会同时存在多个查询，先发的可能后回；只接受当前选中日期的那次结果
        withContext(Dispatchers.Main) {
            if (selectedDate.value == date) timeline.value = ui
        }
    }

    /**
     * 把「没有被任何屏幕点亮会话覆盖」的时间段，拆成「确认熄屏」与「无采集记录」两类。
     * 这个区分很重要：前者是真实行为，后者是数据质量问题，混在一起会得出错误结论。
     */
    private fun buildGapRows(
        screens: List<ScreenSession>,
        dayStart: Long,
        dayEnd: Long,
        minEvent: Long,
        maxEvent: Long
    ): List<TimelineRow> {
        val out = ArrayList<TimelineRow>()
        var cursor = dayStart

        for (s in screens) {
            val gapStart = cursor
            val gapEnd = minOf(maxOf(s.start, dayStart), dayEnd)
            if (gapEnd - gapStart >= GAP_MIN_MS) {
                out += classifyGap(gapStart, gapEnd, minEvent, maxEvent)
            }
            cursor = maxOf(cursor, minOf(s.end, dayEnd))
            if (cursor >= dayEnd) break
        }
        if (dayEnd - cursor >= GAP_MIN_MS) {
            out += classifyGap(cursor, dayEnd, minEvent, maxEvent)
        }
        return out
    }

    private fun classifyGap(
        from: Long,
        to: Long,
        minEvent: Long,
        maxEvent: Long
    ): TimelineRow = if (minEvent == 0L || from < minEvent || to > maxEvent) {
        TimelineRow.Unknown(from, to)
    } else {
        TimelineRow.Off(from, to)
    }

    // ------------------------------------------------------------------ 统计

    private suspend fun loadStats(days: Int) = withContext(Dispatchers.IO) {
        val today = LocalDate.now()
        val from = Fmt.startOfDay(today.minusDays((days - 1).toLong()))
        val to = minOf(Fmt.endOfDay(today), System.currentTimeMillis())

        val screenOnMs = repo.screenOnMs(from, to)
        val unlockCount = repo.screenOnCount(from, to)
        val topApps = repo.appTotals(from, to)
        val totalApp = topApps.sumOf { it.durationMs }

        val daily = (0 until days).map { i ->
            val d = today.minusDays((days - 1 - i).toLong())
            DailyPoint(d, repo.screenOnMs(Fmt.startOfDay(d), Fmt.endOfDay(d)))
        }

        val hourly = LongArray(24)
        for (s in repo.screenSessions(from, to)) {
            var t = maxOf(s.start, from)
            val end = minOf(s.end, to)
            var guard = 0
            while (t < end && guard < 64) {
                guard++
                val zdt = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault())
                val hour = zdt.hour
                val nextHour = zdt.truncatedTo(ChronoUnit.HOURS).plusHours(1).toInstant().toEpochMilli()
                val segEnd = minOf(end, nextHour)
                if (segEnd <= t) break
                hourly[hour] += segEnd - t
                t = segEnd
            }
        }
        val hourlyAvg = hourly.map { it / days }

        val ui = StatsUi(
            rangeDays = days,
            from = from,
            to = to,
            screenOnMs = screenOnMs,
            unlockCount = unlockCount,
            totalAppMs = totalApp,
            topApps = topApps,
            dailyScreen = daily,
            hourlyAvg = hourlyAvg
        )
        withContext(Dispatchers.Main) { stats.value = ui }
    }

    // ------------------------------------------------------------------ 应用详情

    private suspend fun loadDetail(pkg: String, date: LocalDate) = withContext(Dispatchers.IO) {
        val seq = detailSeq.incrementAndGet()
        val dayStart = Fmt.startOfDay(date)
        val dayEnd = Fmt.endOfDay(date)
        val labels = repo.appLabels()

        val sessions = repo.appSessions(dayStart, dayEnd, pkg).mapNotNull { s ->
            val span = clip(s.start, s.end, dayStart, dayEnd) ?: return@mapNotNull null
            AppSessionUi(
                id = s.id,
                pkg = s.pkg,
                label = AppInfo.label(pkg, labels[pkg]),
                start = span.first,
                end = span.second,
                duration = span.second - span.first,
                ongoing = s.ongoing,
                endReason = s.endReason,
                noise = span.second - span.first < EventRepository.MIN_SESSION_MS
            )
        }.sortedByDescending { it.start }

        // 趋势以「正在查看的这一天」为终点，而不是永远以今天为终点：
        // 否则回溯到上个月的某天时，卡片写的是那天，右侧趋势图画的是本周，两边对不上。
        val weekTrend = (0 until 7).map { i ->
            val d = date.minusDays((6 - i).toLong())
            val a = Fmt.startOfDay(d)
            val b = Fmt.endOfDay(d)
            val sum = repo.appSessions(a, b, pkg).sumOf { overlap(it.start, it.end, a, b) }
            DailyPoint(d, sum)
        }

        val ui = AppDetailUi(
            pkg = pkg,
            label = AppInfo.label(pkg, labels[pkg]),
            date = date,
            dayTotalMs = sessions.filter { !it.noise }.sumOf { it.duration },
            daySessionCount = sessions.count { !it.noise },
            sessions = sessions,
            weekTrend = weekTrend,
            weekTotalMs = weekTrend.sumOf { it.value }
        )
        // 已有更新的一次请求发出，本次结果作废，避免快速翻页时旧数据覆盖新数据
        if (seq != detailSeq.get()) return@withContext
        withContext(Dispatchers.Main) { detail.value = ui }
    }

    // ------------------------------------------------------------------ 设置

    private suspend fun loadSettings() = withContext(Dispatchers.IO) {
        val ui = SettingsUi(
            collecting = prefs.collectingEnabled,
            retentionDays = prefs.retentionDays,
            eventCount = repo.eventCount(),
            sessionCount = repo.sessionCount(),
            lastIngestAt = prefs.lastIngestAt,
            lastInserted = prefs.lastIngestInserted,
            lastError = prefs.lastIngestError
        )
        withContext(Dispatchers.Main) { settings.value = ui }
    }

    // ------------------------------------------------------------------ 工具

    private fun clip(start: Long, end: Long, lo: Long, hi: Long): Pair<Long, Long>? {
        val s = maxOf(start, lo)
        val e = minOf(end, hi)
        return if (e > s) s to e else null
    }

    private fun overlap(start: Long, end: Long, lo: Long, hi: Long): Long {
        val s = maxOf(start, lo)
        val e = minOf(end, hi)
        return (e - s).coerceAtLeast(0L)
    }

    /** 把 [start, end) 按自然小时切片累加到 out[0..23]，只保留与 [lo, hi) 相交的部分。 */
    private fun addHourSlices(out: LongArray, start: Long, end: Long, lo: Long, hi: Long) {
        var t = maxOf(start, lo)
        val limit = minOf(end, hi)
        var guard = 0
        while (t < limit && guard < 96) {
            guard++
            val zdt = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault())
            val nextHour = zdt.truncatedTo(ChronoUnit.HOURS).plusHours(1).toInstant().toEpochMilli()
            val segEnd = minOf(limit, nextHour)
            if (segEnd <= t) break
            out[zdt.hour] += segEnd - t
            t = segEnd
        }
    }

    companion object {
        /** 小于 1 分钟的间隙不单独成行，避免列表被碎片撑爆 */
        private const val GAP_MIN_MS = 60_000L

        /** 超过这个长度的连续熄屏视为「离开手机」，不计入息屏活动时长 */
        private const val IDLE_GAP_MS = 30 * 60_000L

        fun factory(app: Application) = viewModelFactory {
            initializer { AppViewModel(app) }
        }
    }
}
