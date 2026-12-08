package com.screentrace.data

import android.content.Context
import androidx.core.content.edit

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

    /** 点底部「统计」时打开的范围：1 / 7 / 30 天 */
    var statsDefaultRangeDays: Int
        get() = sp.getInt(KEY_STATS_RANGE, 7).let {
            if (it == 1 || it == 7 || it == 30) it else 7
        }
        set(value) = sp.edit { putInt(KEY_STATS_RANGE, value) }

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

    private companion object {
        const val KEY_ENABLED = "collecting_enabled"
        const val KEY_RETENTION = "retention_days"
        const val KEY_STATS_RANGE = "stats_default_range_days"
        const val KEY_ONBOARDED = "onboarded"
        const val KEY_LAST_INGEST_AT = "last_ingest_at"
        const val KEY_LAST_INSERTED = "last_ingest_inserted"
        const val KEY_LAST_ERROR = "last_ingest_error"
    }
}
