package com.screentrace.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.screentrace.collect.BatteryRecorder
import com.screentrace.collect.CollectWorker
import com.screentrace.collect.CollectorService
import com.screentrace.collect.Permissions
import com.screentrace.collect.RestOverlay
import com.screentrace.collect.UsageCollector
import com.screentrace.data.EventRepository
import com.screentrace.data.IngestResult
import com.screentrace.data.Prefs
import com.screentrace.data.ScreenSession
import com.screentrace.domain.BatteryTimeline
import com.screentrace.domain.RestAccumulator
import com.screentrace.util.AppInfo
import com.screentrace.util.CsvExport
import com.screentrace.util.Fmt
import com.screentrace.util.Hourly
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx = app.applicationContext
    private val repo = EventRepository(ctx)
    private val prefs = Prefs(ctx)
    private val collector = UsageCollector(ctx)

    val perms = MutableStateFlow(PermUi(false, false, false))
    val selectedDate = MutableStateFlow(LocalDate.now())
    val timeline = MutableStateFlow(TimelineUi.empty(LocalDate.now(), loading = true))

    /**
     * 按日期缓存的时间线，供左右滑动时相邻页直接渲染。
     *
     * 横滑预览要求邻页在手指还没松开时就已经有内容，而 [timeline] 只存当前这一天。
     * 只保留选中日前后 [CACHE_DAYS] 天：更早的页面滑回来时重查一次库即可，
     * 不值得为了十几天前的数据常驻内存。
     */
    val dayCache = MutableStateFlow<Map<LocalDate, TimelineUi>>(emptyMap())

    /** 正在异步加载的日期。滑动过程中同一页会被反复要求「确保有数据」，避免重复查库。 */
    private val loadingDays: MutableSet<LocalDate> = ConcurrentHashMap.newKeySet()
    /**
     * 「近 7 天」聚合结果。null 表示还没算过，界面显示「正在读取…」。
     *
     * 单独一份而不是和单日共用 [stats]：单日页不看它，它也不会被滑回单日时顺手重查的结果覆盖，
     * 否则在看 7 天页时会被改回单日数据、卡在「正在读取」。
     */
    val statsRange7 = MutableStateFlow<StatsUi?>(null)
    private val loadingRange7 = java.util.concurrent.atomic.AtomicBoolean(false)
    val settings = MutableStateFlow(SettingsUi())
    val detail = MutableStateFlow<AppDetailUi?>(null)

    /**
     * 按「应用 + 日期」缓存的详情页数据，供左右滑动时相邻页直接渲染。
     *
     * 键带上包名：详情页同一时刻只看一个应用，切换应用时旧应用的条目会在下次写入时被清掉，
     * 不会随着看过的应用越来越多无限增长。
     */
    val detailCache = MutableStateFlow<Map<Pair<String, LocalDate>, AppDetailUi>>(emptyMap())

    /** 详情页正在异步加载的「应用 + 日期」，避免滑动中同一页被反复查库。 */
    private val loadingDetailDays: MutableSet<Pair<String, LocalDate>> = ConcurrentHashMap.newKeySet()


    /**
     * 详情页当前「应当展示」的应用 + 日期。
     *
     * 只有用户主动打开或切换日期时才更新它；邻页预取（[ensureDetail]）不参与。
     * 以前这里用全局请求序号判断写回权，但预取也会递增序号，结果预取昨天的查询
     * 把今天的结果作废甚至反过来覆盖 [detail]，点开详情却显示了另一天的数据。
     */
    @Volatile
    private var detailTarget: Pair<String, LocalDate>? = null
    val statsRange = MutableStateFlow(prefs.statsDefaultRangeDays)

    /**
     * 按日期缓存的「单日」统计，供统计页左右滑动时相邻页直接渲染。
     * 只保留当前写入日前后 [CACHE_DAYS] 天，滑回来时重查一次库即可。
     */
    val statsDayCache = MutableStateFlow<Map<LocalDate, StatsUi>>(emptyMap())
    private val loadingStatDays: MutableSet<LocalDate> = ConcurrentHashMap.newKeySet()

    val ingesting = MutableStateFlow(false)

    /** 设置页「预览遮罩」用的临时窗口，离开界面/进程结束前撤掉 */
    private var previewOverlay: RestOverlay? = null

    private val _message = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val message = _message.asSharedFlow()

    init {
        refreshAll()
    }

    // ------------------------------------------------------------------ 刷新

    /**
     * 界面回到前台。
     *
     * 以前这里只有 [refreshAll]（纯读库），于是「刚打开屏迹」看到的永远是上一次采集
     * 那一刻的快照：库里最后一条往往还是你切回桌面时的 RESUMED，列表就理直气壮地写着
     * 「系统桌面 · 进行中」，而此刻真正在前台的屏迹根本还没入库。
     *
     * 所以回到前台必须补采。而且要补两次：系统把本应用自己的 `ACTIVITY_RESUMED`
     * 写进 UsageEvents 有几百毫秒延迟，只抓一次很容易刚好漏掉它——这正是那个
     * 「打开屏迹却显示桌面在进行中」的直接成因。
     *
     * 补采是静默的：不弹提示、不改采集状态，失败也不打扰用户（真正的错误由设置页展示）。
     */
    fun onForeground() {
        refreshAll()
        viewModelScope.launch {
            silentIngest()
            delay(INGEST_SETTLE_MS)
            silentIngest()
            // 不依赖 IngestBus 的通知：冷启动首帧时它的订阅可能还没建立，
            // 那一次「有新事件」的信号会被直接丢掉，界面就停在旧快照上了。
            refreshAll()
        }
    }

    private suspend fun silentIngest() = withContext(Dispatchers.IO) {
        runCatching { collector.ingest() }
        Unit
    }

    fun refreshAll() {
        viewModelScope.launch {
            refreshPermissions()
            loadTimeline(selectedDate.value)
            refreshStatsToday()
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
                batteryWhitelist = Permissions.isIgnoringBatteryOptimizations(ctx),
                overlay = Permissions.hasOverlayPermission(ctx)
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

    /** 设置页改的是默认值；统计页内切换范围不回写这里。 */
    fun setStatsDefaultRange(days: Int) {
        prefs.statsDefaultRangeDays = days
        settings.value = settings.value.copy(statsDefaultRangeDays = days)
    }

    /** 精简时间线开关：只影响展示，不改采集与统计口径 */
    fun setTimelineCompact(enabled: Boolean) {
        prefs.timelineCompact = enabled
        settings.value = settings.value.copy(compactTimeline = enabled)
    }

    /**
     * 每次点底部「统计」都套用保存的默认范围（决定 pager 初始停在哪一页），
     * 同时立刻开始预取近 7 天聚合：单日默认页停在今天，它紧邻近 7 天页，
     * 这样手指左滑过去时数据已经在缓存里，不会先看到「正在读取」。
     */
    fun enterStats() {
        statsRange.value = prefs.statsDefaultRangeDays
        ensureRangeStats7()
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

    // ------------------------------------------------------------------ 连续用眼提醒

    /** 打开时把累计起点挪到现在：不追溯开启之前的用眼，避免一开就弹。 */
    fun setRestEnabled(enabled: Boolean) {
        prefs.restEnabled = enabled
        if (enabled) prefs.restResetAt = System.currentTimeMillis()
        settings.value = settings.value.copy(restEnabled = enabled, continuousUseMs = 0L)
        refreshAll()
    }

    fun setRestThreshold(minutes: Int) {
        val v = minutes.coerceIn(MIN_REST_THRESHOLD_MIN, MAX_REST_THRESHOLD_MIN)
        prefs.restThresholdMinutes = v
        settings.value = settings.value.copy(restThresholdMinutes = v)
    }

    fun setRestRestSeconds(seconds: Int) {
        val v = seconds.coerceIn(MIN_REST_SECONDS, MAX_REST_SECONDS)
        prefs.restRestSeconds = v
        settings.value = settings.value.copy(restRestSeconds = v)
    }

    /**
     * 预览遮罩：只演示样子，不计次数、不动累计锚点。
     * 遮罩由应用进程直接挂到 WindowManager，不经过采集服务，所以设置页就能看到效果。
     */
    fun previewRestOverlay() {
        if (!Permissions.hasOverlayPermission(ctx)) {
            notify("请先开启悬浮窗权限")
            return
        }
        previewOverlay?.hide()
        previewOverlay = RestOverlay(ctx).also { overlay ->
            overlay.show(
                prefs.restRestSeconds * 1_000L,
                prefs.restCountToday,
                prefs.restSkipToday
            ) {
                previewOverlay = null
            }
        }
    }

    fun clearAllData() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.clearAll() }
            // 日缓存必须跟着清：否则滑回邻页还会把刚删掉的记录画出来。
            // 必须在 refreshAll 之前清，让它把当前这天重新查一遍。
            dayCache.value = emptyMap()
            detailCache.value = emptyMap()
            statsDayCache.value = emptyMap()
            statsRange7.value = null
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
     * date 必须显式给定：从时间线进入时沿用当前选中日期（用户正在看那一天的上下文）；
     * 从统计页进入时，「单日」用那一页显示的日期，「近 7 天」用今天——聚合视图不存在
     * 某一天的上下文，若沿用旧日期会出现「点的是 7 天排行，进去却是三周前那天」的错位。
     */
    fun openDetail(pkg: String, date: LocalDate = selectedDate.value) {
        detailTarget = pkg to date
        // 命中缓存先摆上，再后台刷新一次：隔壁那天刚看过，不该为了看一眼再等一次查询
        detailCache.value[pkg to date]?.let { detail.value = it }
        viewModelScope.launch { loadDetail(pkg, date) }
    }

    /**
     * 详情页内直接选日期（日期选择器、左右箭头、横滑停稳）。
     *
     * 命中缓存立即换页：箭头翻一天不该先闪一个「正在读取」。
     * 未命中才查库；查询结果由 [detailTarget] 保证只写回用户当前要看的这一天。
     */
    fun selectDetailDate(date: LocalDate) {
        val cur = detail.value ?: return
        if (date.isAfter(LocalDate.now())) return
        if (date == cur.date) return
        detailTarget = cur.pkg to date
        detailCache.value[cur.pkg to date]?.let {
            detail.value = it
            return
        }
        viewModelScope.launch { loadDetail(cur.pkg, date) }
    }

    /** 保证这一天的详情已在缓存里，供横滑预览的邻页直接渲染。命中缓存必须立刻返回。 */
    fun ensureDetail(pkg: String, date: LocalDate) {
        if (date.isAfter(LocalDate.now())) return
        val key = pkg to date
        if (detailCache.value.containsKey(key)) return
        if (!loadingDetailDays.add(key)) return
        viewModelScope.launch {
            try {
                loadDetail(pkg, date)
            } finally {
                loadingDetailDays.remove(key)
            }
        }
    }

    /** 预取详情页前后一天，让手指滑到邻页时内容已经在了。 */
    fun prefetchDetailAround(pkg: String, date: LocalDate) {
        ensureDetail(pkg, date.minusDays(1))
        ensureDetail(pkg, date.plusDays(1))
    }

    fun closeDetail() {
        // 让在途请求作废：否则点了应用又立刻返回时，查询结果晚到会把详情页「弹回来」
        detailTarget = null
        detail.value = null
    }

    fun notify(msg: String) {
        viewModelScope.launch { _message.emit(msg) }
    }

    override fun onCleared() {
        previewOverlay?.hide()
        previewOverlay = null
        super.onCleared()
    }

    // ------------------------------------------------------------------ 时间线

    private suspend fun loadTimeline(date: LocalDate) = withContext(Dispatchers.IO) {
        val dayStart = Fmt.startOfDay(date)
        val dayEnd = Fmt.endOfDay(date)

        val labels = repo.appLabels()
        val screens = repo.screenSessions(dayStart, dayEnd)
        val apps = repo.appSessions(dayStart, dayEnd)
        val (minEvent, maxEvent) = repo.eventSpanIn(dayStart, dayEnd)
        // 「进行中」的真假只在查询这一刻判断：采集器亮屏时 20 秒一轮，
        // 超过 [ONGOING_STALE_MS] 没有新数据，说明它被冻结或停了，
        // 库里那条未闭合会话的 end 只是上次采集的时刻，不能再写成「至现在」。
        val nowMs = System.currentTimeMillis()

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
                    noise = span.second - span.first < EventRepository.MIN_SESSION_MS,
                    stale = s.ongoing && nowMs - span.second > ONGOING_STALE_MS
                )
            )
        }

        val gapRows = buildGapRows(screens, dayStart, dayEnd, minEvent, maxEvent)
        val battery = buildTimelineBattery(date, screens, appRows, dayStart, dayEnd, nowMs)
        // 把解锁/熄屏/当前电量贴到对应边界应用行上
        val appRowsWithBattery = appRows.map { row ->
            battery.appBattery[row.ui.id]?.let { row.copy(battery = it) } ?: row
        }

        // 起点相同时：应用行在山顶（同刻解锁的首个应用），熄屏行在锁屏电量行上方
        val rows = (appRowsWithBattery + gapRows + battery.rows).sortedWith(
            compareByDescending<TimelineRow> { it.start }.thenByDescending { rowRank(it) }
        )
        // 精简模式按亮屏段分组，跨天裁切后的区间与 rows 里的应用时间口径一致
        val screenSpans = screens.mapNotNull { s ->
            val span = clip(s.start, s.end, dayStart, dayEnd) ?: return@mapNotNull null
            ScreenSpan(key = s.start, from = span.first, to = span.second)
        }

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
            screenSpans = screenSpans,
            usageDeltas = battery.usageDeltas,
            rows = rows
        )

        withContext(Dispatchers.Main) {
            val lo = date.minusDays(CACHE_DAYS)
            val hi = date.plusDays(CACHE_DAYS)
            dayCache.update { cache ->
                cache.filterKeys { !it.isBefore(lo) && !it.isAfter(hi) } + (date to ui)
            }
            // 连续快滑会同时存在多个查询，先发的可能后回；只有当前选中日期能改 [timeline]
            if (selectedDate.value == date) timeline.value = ui
        }
    }

    /**
     * 保证这一天的数据在缓存里，供横滑预览的邻页直接渲染。
     *
     * 命中缓存必须立刻返回：邻页每次组合都会调用，逐帧查库会把首帧拖成空白。
     * 未来日期不加载——pager 最后一页就是今天，正常滑不到，这里只是防御。
     */
    fun ensureDay(date: LocalDate) {
        if (date.isAfter(LocalDate.now())) return
        if (dayCache.value.containsKey(date)) return
        if (!loadingDays.add(date)) return
        viewModelScope.launch {
            try {
                loadTimeline(date)
            } finally {
                loadingDays.remove(date)
            }
        }
    }

    /** 预取前后一天，让手指滑到邻页时内容已经在了，而不是停下后才弹出来。 */
    fun prefetchAround(date: LocalDate) {
        ensureDay(date.minusDays(1))
        ensureDay(date.plusDays(1))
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

    /**
     * 电量信息一次算齐：
     * - [rows]：锁屏段电量行 + 每个亮屏段的独立电量行（没有折叠行时显示；有折叠行时由 UI 层隐藏）；
     * - [usageDeltas]：亮屏段键 → 净电量变化，供精简模式折叠行显示耗电/充电；
     * - [appBattery]：应用会话 id → 贴在应用行上的解锁/熄屏/当前电量。
     *
     * 采样查询范围向当天前后各扩 [BATTERY_LOOKBACK_MS]，这样跨夜锁屏、跨午夜会话
     * 都能在解锁当天找到两端电量；无任何样本的旧日期不会生成任何电量行，界面保持原样。
     */
    private fun buildTimelineBattery(
        date: LocalDate,
        screens: List<ScreenSession>,
        appRows: List<TimelineRow.App>,
        dayStart: Long,
        dayEnd: Long,
        nowMs: Long
    ): TimelineBattery {
        val samples = repo.batterySamples(dayStart - BATTERY_LOOKBACK_MS, dayEnd + BATTERY_LOOKBACK_MS)
        val hasOngoingInDay = screens.any { it.ongoing && it.start in dayStart until dayEnd }
        // 「当前电量」用此刻系统电量（与状态栏同源）；取不到时退回最近一个采样点
        val liveLevel = if (hasOngoingInDay) {
            runCatching { BatteryRecorder(ctx).snapshot(nowMs)?.level }.getOrNull()
                ?: samples.lastOrNull { it.ts >= dayStart }?.level
        } else {
            null
        }

        val zone = ZoneId.systemDefault()
        fun dateOf(ts: Long): LocalDate = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()

        val out = ArrayList<TimelineRow.Battery>()
        val usageDeltas = HashMap<Long, Int>()
        val appBattery = HashMap<Long, AppBatteryUi>()

        fun addBadge(id: Long, unlock: Int? = null, lock: Int? = null, current: Int? = null) {
            if (unlock == null && lock == null && current == null) return
            val old = appBattery[id] ?: AppBatteryUi()
            appBattery[id] = AppBatteryUi(
                unlock = old.unlock ?: unlock,
                lock = old.lock ?: lock,
                current = old.current ?: current
            )
        }

        // 当天首个亮屏之前的最后一次熄屏：跨夜锁屏段的锁屏边界；限制回溯范围，避免把几天前的锁屏算成一夜
        val prevEndBeforeDay = repo.lastScreenEndBefore(dayStart)
            .takeIf { it > 0L && dayStart - it <= BATTERY_LOOKBACK_MS }

        for (i in screens.indices) {
            val s = screens[i]
            // 跨午夜在前一天开始的会话：解锁发生在昨天，小结归昨天那页，避免两天重复
            if (s.start !in dayStart until dayEnd) continue

            val usage = BatteryTimeline.usageSegment(
                start = s.start,
                end = s.end,
                ongoing = s.ongoing,
                samples = samples
            )
            usage.delta?.let { usageDeltas[s.start] = it }
            if (usage.hasData) {
                out += TimelineRow.Battery(
                    key = "u-${s.start}",
                    start = s.start,
                    end = s.end,
                    lockPeriod = false,
                    segment = usage,
                    segmentKey = s.start
                )
            }

            // 解锁后第一个应用显示解锁电量；锁屏前最后应用显示熄屏电量（进行中显示当前电量）
            val members = appRows.filter { it.ui.start >= s.start && it.ui.start < s.end }
            if (members.isNotEmpty()) {
                val first = members.minWithOrNull(compareBy<TimelineRow.App>({ it.ui.start }, { it.ui.id }))
                val last = members.maxWithOrNull(compareBy<TimelineRow.App>({ it.ui.start }, { it.ui.id }))
                first?.let { addBadge(it.ui.id, unlock = usage.startLevel) }
                last?.let {
                    addBadge(
                        it.ui.id,
                        lock = if (s.ongoing) null else usage.endLevel,
                        current = if (s.ongoing) liveLevel else null
                    )
                }
            }

            val prevLock = if (i > 0) screens[i - 1].end else prevEndBeforeDay ?: continue
            if (prevLock < s.start) {
                val lock = BatteryTimeline.lockSegment(prevLock, s.start, samples)
                if (lock.hasData) {
                    out += TimelineRow.Battery(
                        key = "l-$prevLock-${s.start}",
                        start = prevLock,
                        end = s.start,
                        lockPeriod = true,
                        segment = lock,
                        crossDay = dateOf(prevLock) != dateOf(s.start)
                    )
                }
            }
        }

        // 今天当前正锁屏（最后一段已熄屏且没有进行中的亮屏）：只显示锁屏电量，待下次解锁结算
        if (date == LocalDate.now()) {
            val last = screens.lastOrNull()
            if (last != null && !last.ongoing && screens.none { it.ongoing }) {
                val pending = BatteryTimeline.lockSegment(last.end, null, samples)
                if (pending.startLevel != null) {
                    out += TimelineRow.Battery(
                        key = "p-${last.end}",
                        start = last.end,
                        end = maxOf(last.end, nowMs),
                        lockPeriod = true,
                        segment = pending
                    )
                }
            }
        }
        return TimelineBattery(out, usageDeltas, appBattery)
    }

    private data class TimelineBattery(
        val rows: List<TimelineRow.Battery>,
        val usageDeltas: Map<Long, Int>,
        val appBattery: Map<Long, AppBatteryUi>
    )

    /** 同一时间戳的排序权重：应用行 > 熄屏/无采集行 > 亮屏电量行 > 锁屏电量行 */
    private fun rowRank(row: TimelineRow): Int = when (row) {
        is TimelineRow.App -> 4
        is TimelineRow.Off, is TimelineRow.Unknown -> 3
        is TimelineRow.Details -> 2
        is TimelineRow.Battery -> if (row.lockPeriod) 1 else 2
    }

    // ------------------------------------------------------------------ 统计

    /**
     * 刷新统计页数据：今天那页重算一次（单日页和近 7 天都含今天）；
     * 近 7 天已经在缓存里时顺带后台更新，保留旧值直到新结果回来。
     */
    private suspend fun refreshStatsToday() {
        val today = LocalDate.now()
        val ui = withContext(Dispatchers.IO) { computeDayStats(today) }
        putStatsDay(today, ui)
        if (statsRange7.value != null) ensureRangeStats7(force = true)
    }

    /**
     * 近 7 天聚合结果。第一次调用才查库，算完前界面是「正在读取…」；
     * 之后命中缓存立即返回。[force] 用于刷新今天新增的用量，期间不清空旧值。
     */
    fun ensureRangeStats7(force: Boolean = false) {
        if (!force && statsRange7.value != null) return
        if (!loadingRange7.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val ui = withContext(Dispatchers.IO) { computeRangeStats(7) }
                statsRange7.value = ui
            } finally {
                loadingRange7.set(false)
            }
        }
    }

    /** 近 N 天（当前只有 7 天）的聚合统计。与 [computeDayStats] 一样在 IO 上下文里调用。 */
    private suspend fun computeRangeStats(days: Int): StatsUi {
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

        val hourlyAvg = hourlyBuckets(from, to).map { it / days }

        return StatsUi(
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
    }

    /** 某一天（自然日）的单日统计。与 [computeRangeStats] 一样在 IO 上下文里调用。 */
    private suspend fun computeDayStats(date: LocalDate): StatsUi {
        val from = Fmt.startOfDay(date)
        val to = minOf(Fmt.endOfDay(date), System.currentTimeMillis())
        val screenOnMs = repo.screenOnMs(from, to)
        val unlockCount = repo.screenOnCount(from, to)
        val topApps = repo.appTotals(from, to)
        return StatsUi(
            rangeDays = 1,
            from = from,
            to = to,
            screenOnMs = screenOnMs,
            unlockCount = unlockCount,
            totalAppMs = topApps.sumOf { it.durationMs },
            topApps = topApps,
            dailyScreen = listOf(DailyPoint(date, screenOnMs)),
            hourlyAvg = hourlyBuckets(from, to).toList()
        )
    }

    /** 把 [from, to) 内的亮屏会话按自然小时切片累加。 */
    private suspend fun hourlyBuckets(from: Long, to: Long): LongArray {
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
        return hourly
    }

    private fun putStatsDay(date: LocalDate, ui: StatsUi) {
        val lo = date.minusDays(CACHE_DAYS)
        val hi = date.plusDays(CACHE_DAYS)
        statsDayCache.update { cache ->
            cache.filterKeys { !it.isBefore(lo) && !it.isAfter(hi) } + (date to ui)
        }
    }

    /** 保证这一天的单日统计在缓存里，供统计页横滑的邻页直接渲染。命中缓存立刻返回。 */
    fun ensureStatsDay(date: LocalDate) {
        if (date.isAfter(LocalDate.now())) return
        if (statsDayCache.value.containsKey(date)) return
        if (!loadingStatDays.add(date)) return
        viewModelScope.launch {
            try {
                val ui = withContext(Dispatchers.IO) { computeDayStats(date) }
                putStatsDay(date, ui)
            } finally {
                loadingStatDays.remove(date)
            }
        }
    }

    /** 预取单日统计的前后一天，让手指滑到邻页时内容已经在了。 */
    fun prefetchStatsAround(date: LocalDate) {
        ensureStatsDay(date.minusDays(1))
        ensureStatsDay(date.plusDays(1))
    }

    // ------------------------------------------------------------------ 应用详情

    private suspend fun loadDetail(pkg: String, date: LocalDate) = withContext(Dispatchers.IO) {
        val dayStart = Fmt.startOfDay(date)
        val dayEnd = Fmt.endOfDay(date)
        val labels = repo.appLabels()
        val nowMs = System.currentTimeMillis()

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
                noise = span.second - span.first < EventRepository.MIN_SESSION_MS,
                stale = s.ongoing && nowMs - span.second > ONGOING_STALE_MS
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
        withContext(Dispatchers.Main) {
            // 缓存不受目标约束：这些数据本身有效，邻页预取正是靠它拿到内容。
            // 只有「用户当前要看的 应用+日期」才允许写回 detail；邻页预取永远不覆盖。
            val lo = date.minusDays(CACHE_DAYS)
            val hi = date.plusDays(CACHE_DAYS)
            detailCache.update { c ->
                c.filterKeys { it.first == pkg && !it.second.isBefore(lo) && !it.second.isAfter(hi) } +
                    ((pkg to date) to ui)
            }
            if (detailTarget == (pkg to date)) detail.value = ui
        }
    }

    // ------------------------------------------------------------------ 设置

    private suspend fun loadSettings() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val restEnabled = prefs.restEnabled
        // 只在开启时才算：关闭时锚点不维护，算出来会是一个没有意义的历史累计
        val useMs = if (restEnabled) {
            val resetAt = prefs.restResetAt
            RestAccumulator.accumulate(
                sessions = if (resetAt in 1..now) {
                    repo.screenSessions(resetAt - RestAccumulator.SESSION_LOOKBACK_MS, now + 1)
                } else {
                    emptyList()
                },
                now = now,
                restMs = prefs.restRestSeconds * 1_000L,
                resetAt = if (resetAt in 1..now) resetAt else now
            )
        } else {
            0L
        }
        val ui = SettingsUi(
            collecting = prefs.collectingEnabled,
            retentionDays = prefs.retentionDays,
            statsDefaultRangeDays = prefs.statsDefaultRangeDays,
            compactTimeline = prefs.timelineCompact,
            restEnabled = restEnabled,
            restThresholdMinutes = prefs.restThresholdMinutes,
            restRestSeconds = prefs.restRestSeconds,
            continuousUseMs = useMs,
            restCountToday = prefs.restCountToday,
            restSkipToday = prefs.restSkipToday,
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
    private fun addHourSlices(out: LongArray, start: Long, end: Long, lo: Long, hi: Long) =
        Hourly.bucket(out, start, end, lo, hi)

    companion object {
        /** 连续用眼提醒的设置边界：超出范围的输入一律夹到边界，不让 0 分钟/0 秒进来 */
        const val MIN_REST_THRESHOLD_MIN = 1
        const val MAX_REST_THRESHOLD_MIN = 180
        const val MIN_REST_SECONDS = 5
        const val MAX_REST_SECONDS = 300

        /** 小于 1 分钟的间隙不单独成行，避免列表被碎片撑爆 */
        private const val GAP_MIN_MS = 60_000L

        /** 超过这个长度的连续熄屏视为「离开手机」，不计入息屏活动时长 */
        private const val IDLE_GAP_MS = 30 * 60_000L

        /**
         * 未闭合会话多久没被更新，就不再算「进行中」。
         *
         * 亮屏时采集器 20 秒一轮，60 秒还没新数据基本可以判定它被系统冻结或已经停了。
         * 阈值取 90 秒（约 4 个轮询周期），既能容忍偶发的采集抖动，
         * 又不会让一条十几分钟前的旧快照继续冒充「至现在」。
         */
        private const val ONGOING_STALE_MS = 90_000L

        /**
         * 回到前台后第二次补采前的等待时间。
         *
         * 系统把本应用自己的 `ACTIVITY_RESUMED` 写进 UsageEvents 有几百毫秒延迟，
         * 立刻抓一次通常拿不到它；等 1.5 秒再抓，这条会话才会出现在时间线里。
         */
        private const val INGEST_SETTLE_MS = 1_500L

        /** 日缓存保留范围（前后各多少天）。滑出这个范围后重新查库，代价只有一次查询。 */
        private const val CACHE_DAYS = 7L

        /** 电量采样与跨夜锁屏边界的回溯窗口：覆盖前一天锁屏到次日解锁 */
        private const val BATTERY_LOOKBACK_MS = 24 * 60 * 60_000L

        fun factory(app: Application) = viewModelFactory {
            initializer { AppViewModel(app) }
        }
    }
}
