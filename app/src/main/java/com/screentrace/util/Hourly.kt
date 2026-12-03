package com.screentrace.util

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * 把一段时间按**自然小时**切片累加到 24 格数组里。
 *
 * 时间线首页的柱图和桌面小组件的柱图共用这一份实现——两边各写一遍迟早会走偏，
 * 而它们的语义必须完全一致：横轴是本地时区的自然小时，不是「相对于当晚 0 点的偏移」。
 */
object Hourly {

    /**
     * @param out 24 格累加器，索引即小时
     * @param start 片段起点
     * @param end 片段终点
     * @param lo 统计区间起点（超出部分丢弃）
     * @param hi 统计区间终点（超出部分丢弃）
     */
    fun bucket(out: LongArray, start: Long, end: Long, lo: Long, hi: Long) {
        var t = maxOf(start, lo)
        val limit = minOf(end, hi)
        var guard = 0
        // 一条会话最长也只可能跨 24 小时。
        // 旧版本把上限写成 96 次迭代，是给「时间戳异常」留的余地：真遇到畸形数据也不会死循环。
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
}
