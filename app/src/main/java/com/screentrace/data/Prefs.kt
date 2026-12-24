package com.screentrace.data

import android.content.Context
import androidx.core.content.edit
import java.time.LocalDate

/** 轻量设置与运行状态。全部落在本机 SharedPreferences，无云端。 */
class Prefs(context: Context) {

    private val sp = context.applicationContext.getSharedPreferences("screentrace", Context.MODE_PRIVATE)

    /** 用户是否打开了「持续采集」总开关 */
    var collectingEnabled: Boolean
        get() = sp.getBoolean(KEY_ENABLED, true)
        set(value) = sp.edit { putBoolean(KEY_ENABLED, value) }

    /** 数据保留天数，0 表示永久保留 */
    var retentionDays: Int
        get() = sp.getInt(KEY_RETENTION, 90)
        set(value) = sp.edit { putInt(KEY_RETENTION, value) }

    /** 点底部「统计」时打开的范围：1（单日，可左右滑动换日期）/ 7 天。旧的 30 天记录回落到 7 天。 */
    var statsDefaultRangeDays: Int
        get() = sp.getInt(KEY_STATS_RANGE, 7).let {
            if (it == 1 || it == 7) it else 7
        }
        set(value) = sp.edit { putInt(KEY_STATS_RANGE, value) }

    /** 精简时间线：每个亮屏段只显示首尾应用，中间折叠（默认关闭） */
    var timelineCompact: Boolean
        get() = sp.getBoolean(KEY_TIMELINE_COMPACT, false)
        set(value) = sp.edit { putBoolean(KEY_TIMELINE_COMPACT, value) }

    /** 连续用眼提醒总开关（默认关闭） */
    var restEnabled: Boolean
        get() = sp.getBoolean(KEY_REST_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_REST_ENABLED, value) }

    /** 触发阈值（分钟），夹在 1–180 */
    var restThresholdMinutes: Int
        get() = sp.getInt(KEY_REST_THRESHOLD, 30).coerceIn(1, 180)
        set(value) = sp.edit { putInt(KEY_REST_THRESHOLD, value.coerceIn(1, 180)) }

    /** 休息时长（秒），夹在 5–300；同时作为「短息屏 / 长息屏」的分界 */
    var restRestSeconds: Int
        get() = sp.getInt(KEY_REST_SECONDS, 20).coerceIn(5, 300)
        set(value) = sp.edit { putInt(KEY_REST_SECONDS, value.coerceIn(5, 300)) }

    /** 连续用眼的累计起点：上次休息结束（或刚打开开关）的时刻 */
    var restResetAt: Long
        get() = sp.getLong(KEY_REST_RESET_AT, 0L)
        set(value) = sp.edit { putLong(KEY_REST_RESET_AT, value) }

    /** 今天已完成的休息次数。跳过不计入，跨天自动归零。 */
    val restCountToday: Int
        get() = todayInt(KEY_REST_COUNT)

    /** 今天已跳过的次数。与完成次数共用同一天标记，跨天一起归零。 */
    val restSkipToday: Int
        get() = todayInt(KEY_REST_SKIP)

    /** 记一次完成的休息，返回记完后的今日次数。 */
    fun bumpRestCount(): Int = bumpToday(KEY_REST_COUNT, KEY_REST_SKIP)

    /** 记一次跳过，返回记完后的今日跳过次数。 */
    fun bumpRestSkip(): Int = bumpToday(KEY_REST_SKIP, KEY_REST_COUNT)

    private fun todayInt(key: String): Int =
        if (sp.getLong(KEY_REST_DAY, 0L) == LocalDate.now().toEpochDay()) sp.getInt(key, 0) else 0

    /**
     * 当天计数 +1。完成与跳过共用 [KEY_REST_DAY] 作为「今天」的标记，
     * 所以跨天时两个计数必须一起归零——只归一的话，第二天先点跳过会把
     * 前一天的完成数当成今天的带过来。
     */
    private fun bumpToday(incKey: String, resetKey: String): Int {
        val today = LocalDate.now().toEpochDay()
        val sameDay = sp.getLong(KEY_REST_DAY, 0L) == today
        val next = (if (sameDay) sp.getInt(incKey, 0) else 0) + 1
        sp.edit {
            putLong(KEY_REST_DAY, today)
            putInt(resetKey, if (sameDay) sp.getInt(resetKey, 0) else 0)
            putInt(incKey, next)
        }
        return next
    }

    /** 是否已完成首次引导 */
    var onboarded: Boolean
        get() = sp.getBoolean(KEY_ONBOARDED, false)
        set(value) = sp.edit { putBoolean(KEY_ONBOARDED, value) }

    var lastIngestAt: Long
        get() = sp.getLong(KEY_LAST_INGEST_AT, 0L)
        set(value) = sp.edit { putLong(KEY_LAST_INGEST_AT, value) }

    var lastIngestInserted: Int
        get() = sp.getInt(KEY_LAST_INSERTED, 0)
        set(value) = sp.edit { putInt(KEY_LAST_INSERTED, value) }

    var lastIngestError: String?
        get() = sp.getString(KEY_LAST_ERROR, null)
        set(value) = sp.edit { putString(KEY_LAST_ERROR, value) }

    /** 上次电量采样时刻：用于采集补点的 5 分钟节流，避免每次 ingest 都写库 */
    var lastBatterySampleAt: Long
        get() = sp.getLong(KEY_LAST_BATTERY_AT, 0L)
        set(value) = sp.edit { putLong(KEY_LAST_BATTERY_AT, value) }

    private companion object {
        const val KEY_ENABLED = "collecting_enabled"
        const val KEY_RETENTION = "retention_days"
        const val KEY_STATS_RANGE = "stats_default_range_days"
        const val KEY_TIMELINE_COMPACT = "timeline_compact"
        const val KEY_REST_ENABLED = "rest_enabled"
        const val KEY_REST_THRESHOLD = "rest_threshold_minutes"
        const val KEY_REST_SECONDS = "rest_rest_seconds"
        const val KEY_REST_RESET_AT = "rest_reset_at"
        const val KEY_REST_DAY = "rest_count_day"
        const val KEY_REST_COUNT = "rest_count"
        const val KEY_REST_SKIP = "rest_skip"
        const val KEY_ONBOARDED = "onboarded"
        const val KEY_LAST_INGEST_AT = "last_ingest_at"
        const val KEY_LAST_INSERTED = "last_ingest_inserted"
        const val KEY_LAST_ERROR = "last_ingest_error"
        const val KEY_LAST_BATTERY_AT = "last_battery_sample_at"
    }
}
