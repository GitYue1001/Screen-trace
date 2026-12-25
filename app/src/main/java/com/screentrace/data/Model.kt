package com.screentrace.data

/**
 * 归一化后的事件类型。
 *
 * 注意：这里刻意不复用 [android.app.usage.UsageEvents.Event] 的常量，而是做一层映射。
 * 原因有两个：
 * 1. UsageEvents 的 ACTIVITY_RESUMED / MOVED_TO_FOREGROUND 在不同 API 级别的常量名不同但整型值一致（1/2），
 *    统一成自己的枚举可以避免到处写 Build.VERSION 判断。
 * 2. 数据库里存的是我们的语义，不是系统 API 的快照。将来如果多接一个数据源（例如无障碍服务），
 *    不需要迁移历史数据。
 */
object EventKind {
    /** 屏幕点亮（系统事件 SCREEN_INTERACTIVE = 15） */
    const val SCREEN_ON = 1

    /** 屏幕熄灭（系统事件 SCREEN_NON_INTERACTIVE = 16） */
    const val SCREEN_OFF = 2

    /** 应用进入前台（ACTIVITY_RESUMED = 1） */
    const val APP_RESUME = 3

    /** 应用退到后台（ACTIVITY_PAUSED = 2） */
    const val APP_PAUSE = 4

    /** Activity 已销毁（ACTIVITY_STOPPED = 23，API 29+） */
    const val APP_STOP = 5

    /** 设备关机（DEVICE_SHUTDOWN = 26） */
    const val DEVICE_SHUTDOWN = 6

    /** 设备开机（DEVICE_STARTUP = 27） */
    const val DEVICE_STARTUP = 7
}

/**
 * 会话结束原因。用于在时间线上解释「这段为什么结束了」，也是排查采集缺口的关键信息。
 */
object EndReason {
    /** 未知（例如上一条屏幕会话被新的点亮事件截断） */
    const val UNKNOWN = 0

    /** 用户主动离开该应用 */
    const val LEFT_APP = 1

    /** 切换到另一个应用 */
    const val SWITCHED = 2

    /** 因屏幕熄灭而结束 */
    const val SCREEN_OFF = 3

    /** 因关机而结束 */
    const val SHUTDOWN = 4

    /** 仍在进行中 */
    const val ONGOING = 5
}

/** 事件来源，用于区分数据可信度与排查问题。 */
object Source {
    const val USAGE_STATS = 1
    const val DERIVED = 2
}

/** 电量快照对应的亮灭屏动作。 */
object BatteryKind {
    const val SCREEN_ON = 1
    const val SCREEN_OFF = 2
}

/** 亮屏或熄屏瞬间的电量百分比快照。 */
data class BatterySample(
    val ts: Long,
    val level: Int,
    val kind: Int
)

/** 一段期间的起止电量；change 为负表示耗电、为正表示充电。 */
data class BatteryDelta(
    val startLevel: Int,
    val endLevel: Int
) {
    val change: Int get() = endLevel - startLevel
}

/** 从 UsageStatsManager 读出的原始事件，归一化后落库。 */
data class RawEvent(
    val kind: Int,
    val ts: Long,
    val pkg: String = "",
    val cls: String = ""
)

/** 应用前台会话（已合成，落库到 sessions 表）。 */
data class AppSession(
    val id: Long = 0,
    val pkg: String,
    val cls: String,
    val start: Long,
    val end: Long,
    val endReason: Int,
    val ongoing: Boolean
) {
    val duration: Long get() = (end - start).coerceAtLeast(0L)
}

/** 屏幕点亮会话（已合成，落库到 screen_sessions 表）。 */
data class ScreenSession(
    val id: Long = 0,
    val start: Long,
    val end: Long,
    val endReason: Int,
    val ongoing: Boolean
) {
    val duration: Long get() = (end - start).coerceAtLeast(0L)
}

/** 按应用聚合的结果行。 */
data class AppUsageTotal(
    val pkg: String,
    val durationMs: Long,
    val sessionCount: Int
)

/** 单日概览。 */
data class DaySummary(
    val date: Long,
    val screenOnMs: Long,
    val unlockCount: Int,
    val appForegroundMs: Long,
    val topApps: List<AppUsageTotal>
)

/** 一次采集的结果，用于在 UI 上回显采集健康度。 */
data class IngestResult(
    val ok: Boolean,
    val reason: String,
    val insertedEvents: Int,
    val fromTs: Long,
    val toTs: Long,
    val elapsedMs: Long
) {
    companion object {
        fun fail(reason: String) = IngestResult(false, reason, 0, 0L, 0L, 0L)
    }
}
