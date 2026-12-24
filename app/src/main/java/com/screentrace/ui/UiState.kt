package com.screentrace.ui

import com.screentrace.data.AppUsageTotal
import com.screentrace.data.BatteryDelta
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

sealed interface TimelineRow {
    val start: Long

    data class App(
        val ui: AppSessionUi,
        val unlockLevel: Int? = null,
        val lockLevel: Int? = null,
        val currentLevel: Int? = null,
        /** 仅用于把本段净变化传给精简模式的折叠行 */
        val sessionDelta: BatteryDelta? = null
    ) : TimelineRow {
        override val start: Long get() = ui.start
    }

    /** 确认熄屏的时间段 */
    data class Off(
        val from: Long,
        val to: Long,
        val battery: BatteryDelta? = null
    ) : TimelineRow {
        override val start: Long get() = from
    }

    /** 无采集记录的时间段（服务被停、系统未记录、安装前） */
    data class Unknown(
        val from: Long,
        val to: Long,
        val battery: BatteryDelta? = null
    ) : TimelineRow {
        override val start: Long get() = from
    }

    /** 普通模式或精简模式没有折叠行时，放在该段结束位置（时间线上靠上）的纯文字 */
    data class SessionDelta(
        val from: Long,
        val to: Long,
        val delta: BatteryDelta,
        /** 精简模式已有「查看详情 / 收起详情」承载净变化，此时隐藏独立兜底行 */
        val foldable: Boolean = false
    ) : TimelineRow {
        /** 按亮屏段结束时刻排序，普通模式下显示在该段最上方 */
        override val start: Long get() = to
    }

    /** 精简模式下夹在某次亮屏首尾应用之间的展开入口；anchor 为该次亮屏第一个应用的开始时间 */
    data class MoreApps(
        val anchor: Long,
        val hiddenCount: Int,
        val delta: BatteryDelta? = null
    ) : TimelineRow {
        override val start: Long get() = anchor
    }
}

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
    val rows: List<TimelineRow>
) {
    companion object {
        fun empty(date: LocalDate, loading: Boolean = false) = TimelineUi(
            date = date,
            loading = loading,
            hasData = false,
            header = DayHeaderUi(0, 0, 0, null, null),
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
    val timelineCompact: Boolean = false,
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
