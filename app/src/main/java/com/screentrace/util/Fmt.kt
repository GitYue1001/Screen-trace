package com.screentrace.util

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 时间与时长格式化。全应用统一走这里，避免各处出现「1小时3分」和「1h03m」混排。 */
object Fmt {

    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val timeHm = DateTimeFormatter.ofPattern("HH:mm")
    private val timeHms = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val monthDay = DateTimeFormatter.ofPattern("M月d日")
    private val fullDate = DateTimeFormatter.ofPattern("yyyy年M月d日")

    fun startOfDay(date: LocalDate): Long =
        date.atStartOfDay(zone).toInstant().toEpochMilli()

    fun endOfDay(date: LocalDate): Long =
        date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

    fun dateOf(ts: Long): LocalDate =
        Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()

    /**
     * Material3 DatePicker 使用「UTC 零点的毫秒数」表示日期。
     * 如果直接用本地时区换算，在 UTC+X 的时区会整体错一天——这是 Compose 日期选择器最常见的坑。
     * 这两个方法专门处理该场景。
     */
    fun utcMillisOf(date: LocalDate): Long =
        date.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()

    fun dateOfUtc(millis: Long): LocalDate =
        Instant.ofEpochMilli(millis).atZone(java.time.ZoneOffset.UTC).toLocalDate()

    fun hm(ts: Long): String =
        Instant.ofEpochMilli(ts).atZone(zone).format(timeHm)

    fun hms(ts: Long): String =
        Instant.ofEpochMilli(ts).atZone(zone).format(timeHms)

    fun hourLabel(ts: Long): String =
        Instant.ofEpochMilli(ts).atZone(zone).format(DateTimeFormatter.ofPattern("H"))

    fun md(date: LocalDate): String = date.format(monthDay)

    fun full(date: LocalDate): String = date.format(fullDate)

    fun isoTime(ts: Long): String =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(ts), zone)
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))

    /**
     * 「今天 / 昨天 / 11月29日 周六」
     *
     * 前天起直接给日期，不再说「前天」——三天前的相对说法需要心算，
     * 具体日期反而更快。跨年时补上年份：保留期可以设到 1 年或永久，
     * 只写「11月30日」在 1 月会指代不明。
     */
    fun dayLabel(date: LocalDate, today: LocalDate = LocalDate.now()): String {
        if (date == today) return "今天"
        if (date == today.minusDays(1)) return "昨天"
        if (date == today.plusDays(1)) return "明天"
        val body = "${md(date)} ${weekday(date)}"
        return if (date.year == today.year) body else "${date.year}年$body"
    }

    fun weekday(date: LocalDate): String = when (date.dayOfWeek.value) {
        1 -> "周一"
        2 -> "周二"
        3 -> "周三"
        4 -> "周四"
        5 -> "周五"
        6 -> "周六"
        else -> "周日"
    }

    /** 「1 小时 23 分」 */
    fun duration(ms: Long): String {
        if (ms <= 0L) return "0 秒"
        val totalSec = ms / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return when {
            h > 0 && m > 0 -> "$h 小时 $m 分"
            h > 0 -> "$h 小时"
            m > 0 -> "$m 分"
            else -> "$s 秒"
        }
    }

    /** 「1h23m」「23m」「45s」——用于密集列表和图表轴 */
    fun durationCompact(ms: Long): String {
        val totalMin = ms / 60_000
        return when {
            totalMin >= 60 -> "${totalMin / 60}h${(totalMin % 60).toString().padStart(2, '0')}m"
            totalMin >= 1 -> "${totalMin}m"
            else -> "${ms / 1000}s"
        }
    }

    /** 「12:34」——倒计时/进度读数用，分不封顶（90 分钟显示 90:00） */
    fun mmss(ms: Long): String {
        val total = ms.coerceAtLeast(0L) / 1000
        return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
    }

    /** 百分比文案 */
    fun percent(part: Long, total: Long): String {
        if (total <= 0L) return "0%"
        val p = (part * 100.0 / total).let { if (it < 1 && part > 0) 1.0 else it }
        return "${p.toInt()}%"
    }

    /** 相对时间，用于「上次同步」 */
    fun relative(ts: Long, now: Long = System.currentTimeMillis()): String {
        if (ts <= 0L) return "从未"
        val diff = now - ts
        return when {
            diff < 60_000 -> "刚刚"
            diff < 3_600_000 -> "${diff / 60_000} 分钟前"
            diff < 86_400_000 -> "${diff / 3_600_000} 小时前"
            else -> "${diff / 86_400_000} 天前"
        }
    }
}
