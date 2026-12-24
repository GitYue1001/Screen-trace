package com.screentrace.ui

import com.screentrace.data.AppUsageTotal
import com.screentrace.domain.BatterySegment
import java.time.LocalDate

data class PermUi(
    val usageAccess: Boolean,
    val notifications: Boolean,
    val batteryWhitelist: Boolean,
    /** 悬浮窗权限：连续用眼提醒的全屏遮罩依赖它 */
    val overlay: Boolean = false
) {
    /** 是否有能力采集。通知权限缺失只影响前台服务通知的可见性，不阻断采集。 */
    val canCollect: Boolean get() = usageAccess

    /** 是否所有推荐项都已就绪 */
    val allReady: Boolean get() = usageAccess && notifications && batteryWhitelist
}

data class AppSessionUi(
    val id: Long,
    val pkg: String,
    val label: String,
    val start: Long,
    val end: Long,
    val duration: Long,
    val ongoing: Boolean,
    val endReason: Int,
    /** 低于 1 秒的微会话：时间线上显示，但不计入统计 */
    val noise: Boolean,
    /**
     * 未闭合但已经不新鲜：会话的 end（上次采集时刻）距当前超过阈值。
     *
     * 这种情况下「进行中 / 至现在」是假的——采集器可能被冻结或已经停了，
     * 界面必须改口成「数据止于 xx:xx」，而不是拿一个旧快照冒充实时状态。
     */
    val stale: Boolean = false
)

/** 贴在应用行上的边界电量：解锁后第一应用带 [unlock]，锁屏前最后应用带 [lock]，进行中应用带 [current] */
data class AppBatteryUi(
    val unlock: Int? = null,
    val lock: Int? = null,
    val current: Int? = null
) {
    val hasAny: Boolean get() = unlock != null || lock != null || current != null
}

sealed interface TimelineRow {
    val start: Long

    data class App(
        val ui: AppSessionUi,
        /** 该应用在所属亮屏段/锁屏段中承担边界角色时显示的电量 */
        val battery: AppBatteryUi = AppBatteryUi()
    ) : TimelineRow {
        override val start: Long get() = ui.start
    }

    /** 确认熄屏的时间段 */
    data class Off(val from: Long, val to: Long) : TimelineRow {
        override val start: Long get() = from
    }

    /** 无采集记录的时间段（服务被停、系统未记录、安装前） */
    data class Unknown(val from: Long, val to: Long) : TimelineRow {
        override val start: Long get() = from
    }

    /**
     * 精简模式下的「查看详情 / 收起」占位行，点击按 [segmentKey] 切换整段展开。
     * [batteryDelta] 为该亮屏段的净电量变化（负耗电、正充电），并到这一行显示。
     */
    data class Details(
        val segmentKey: Long,
        val hiddenCount: Int,
        val expanded: Boolean,
        override val start: Long,
        val batteryDelta: Int? = null
    ) : TimelineRow

    /** 亮屏段 / 锁屏段的电量小结行；[start] 取段起点（亮屏段=解锁时刻，锁屏段=锁屏时刻） */
    data class Battery(
        val key: String,
        override val start: Long,
        /** 仅用于小时筛选的区间终点 */
        val end: Long,
        /** true = 锁屏段（锁屏 → 解锁），false = 亮屏段（解锁 → 锁屏） */
        val lockPeriod: Boolean,
        val segment: BatterySegment,
        /** 锁屏段跨越自然日（跨夜） */
        val crossDay: Boolean = false,
        /** 亮屏段电量行对应的亮屏段键（会话起点）；有折叠行时据此让位给折叠行 */
        val segmentKey: Long? = null
    ) : TimelineRow
}

/** 一个亮屏段，[key] 取原始点亮时刻，跨天裁切后仍可稳定标识这一段 */
data class ScreenSpan(val key: Long, val from: Long, val to: Long)

data class DayHeaderUi(
    val screenOnMs: Long,
    val appTotalMs: Long,
    val unlockCount: Int,
    val firstOn: Long?,
    val lastOff: Long?,
    /** 逐小时亮屏毫秒，下标 0..23 */
    val hourOn: List<Long> = List(24) { 0L },
    /** 逐小时短熄屏毫秒（长于 IDLE_GAP 的连续熄屏不计入，见 AppViewModel） */
    val hourOff: List<Long> = List(24) { 0L }
) {
    /** 息屏活动总时长 */
    val offTotalMs: Long get() = hourOff.sum()
}

data class TimelineUi(
    val date: LocalDate,
    val loading: Boolean,
    val hasData: Boolean,
    val header: DayHeaderUi,
    val screenSpans: List<ScreenSpan> = emptyList(),
    /** 亮屏段键 → 该段净电量变化，供精简模式折叠行显示耗电/充电 */
    val usageDeltas: Map<Long, Int> = emptyMap(),
    val rows: List<TimelineRow>
) {
    companion object {
        fun empty(date: LocalDate, loading: Boolean = false) = TimelineUi(
            date = date,
            loading = loading,
            hasData = false,
            header = DayHeaderUi(0, 0, 0, null, null),
            screenSpans = emptyList(),
            usageDeltas = emptyMap(),
            rows = emptyList()
        )
    }
}

data class DailyPoint(val date: LocalDate, val value: Long)

data class StatsUi(
    val rangeDays: Int,
    val from: Long,
    val to: Long,
    val screenOnMs: Long,
    val unlockCount: Int,
    val totalAppMs: Long,
    val topApps: List<AppUsageTotal>,
    val dailyScreen: List<DailyPoint>,
    /** 24 个小时的平均点亮时长（毫秒） */
    val hourlyAvg: List<Long>
) {
    val dailyAvgScreenMs: Long
        get() = if (rangeDays <= 0) 0 else screenOnMs / rangeDays

    val hasData: Boolean get() = screenOnMs > 0 || topApps.isNotEmpty()

    companion object {
        fun empty(days: Int) = StatsUi(
            rangeDays = days, from = 0, to = 0,
            screenOnMs = 0, unlockCount = 0, totalAppMs = 0,
            topApps = emptyList(), dailyScreen = emptyList(),
            hourlyAvg = List(24) { 0L }
        )
    }
}

data class AppDetailUi(
    val pkg: String,
    val label: String,
    val date: LocalDate,
    val dayTotalMs: Long,
    val daySessionCount: Int,
    val sessions: List<AppSessionUi>,
    val weekTrend: List<DailyPoint>,
    val weekTotalMs: Long,
    /** 横滑到还没取到数据的邻页：显示读取中，而不是先摆一个「0 秒」再被顶掉 */
    val loading: Boolean = false
)

data class SettingsUi(
    val collecting: Boolean = true,
    val retentionDays: Int = 90,
    val statsDefaultRangeDays: Int = 7,
    val compactTimeline: Boolean = false,
    val restEnabled: Boolean = false,
    val restThresholdMinutes: Int = 30,
    val restRestSeconds: Int = 20,
    /** 本轮已连续用眼时长，开启提醒时才有意义 */
    val continuousUseMs: Long = 0L,
    val restCountToday: Int = 0,
    /** 今天已跳过的次数，与完成次数共用同一个自然日 */
    val restSkipToday: Int = 0,
    val eventCount: Int = 0,
    val sessionCount: Int = 0,
    val lastIngestAt: Long = 0L,
    val lastInserted: Int = 0,
    val lastError: String? = null
)
