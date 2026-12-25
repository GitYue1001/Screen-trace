package com.screentrace.domain

/** 决定时间线上一个熄屏间隙是否值得单独成行。 */
object TimelineGap {

    const val MIN_VISIBLE_MS = 60_000L

    fun shouldShow(durationMs: Long, batteryChange: Int?): Boolean =
        durationMs >= MIN_VISIBLE_MS ||
            (durationMs > 0L && batteryChange != null && batteryChange != 0)
}
