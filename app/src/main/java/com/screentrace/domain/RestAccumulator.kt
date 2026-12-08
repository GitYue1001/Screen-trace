package com.screentrace.domain

import com.screentrace.data.ScreenSession

/**
 * 连续用眼累计。
 *
 * 阈值不能直接拿「单次亮屏时长」比对：真实使用是「用 10 分钟 → 回条消息 → 再接着用」，
 * 一次连续用眼会被切成十几段亮屏会话，单段永远到不了 30 分钟。
 *
 * 所以这里按亮屏会话表折叠出一段「有效连续用眼」：
 *
 * | 条件 | 处理 |
 * | --- | --- |
 * | 与上一段之间的息屏 ≥ 休息时长 | `A = max(0, A − 息屏时长)`，再累加本段 |
 * | 息屏 < 休息时长，上一段 < 20 分钟 | 保留 `A`，与上一段合并累计 |
 * | 息屏 < 休息时长，上一段 ≥ 20 分钟 | `A = 0`，重新开始 |
 *
 * 三条规则对应三种真实情形：真的离开了一会儿（扣掉休息）、只是在应用间切换（合并）、
 * 已经认真用了一整轮之后短暂离开（重新计数，否则一天下来永远停在同一轮里）。
 *
 * 纯函数，不碰数据库与时钟，可直接在 JVM 上跑。
 */
object RestAccumulator {

    /** 单段亮屏达到这个长度，短暂息屏后不再并入下一轮 */
    const val SINGLE_USE_MS = 20 * 60_000L

    /**
     * 查询会话时向前多看这么久。
     *
     * 会话表只在**采到新事件**时重算，所以「一直停在同一个界面」时，进行中那条会话的
     * `end_ts` 会停在上次入库的时刻，可能早于累计起点。此时按 `[起点, 现在]` 去查会
     * 把整条会话漏掉——表现就是「看了一小时视频也不提醒」。往前多看一段，让这条
     * 会话被查出来，再由 [accumulate] 按起点裁掉多余部分。
     */
    const val SESSION_LOOKBACK_MS = 6 * 3_600_000L

    /**
     * @param sessions 按开始时间升序的亮屏会话，允许包含 [resetAt] 之前的段（会被裁掉）
     * @param now 当前时刻，进行中的会话按它裁剪
     * @param restMs 休息时长，同时是「短息屏 / 长息屏」的分界
     * @param resetAt 累计起点：上一次休息结束的时刻
     */
    fun accumulate(
        sessions: List<ScreenSession>,
        now: Long,
        restMs: Long,
        resetAt: Long
    ): Long {
        val rest = restMs.coerceAtLeast(1L)
        val cutoff = resetAt.coerceAtMost(now)
        var acc = 0L
        var prevStart = -1L
        var prevEnd = -1L

        for (s in sessions) {
            // 进行中的会话：库里记的是「上次采集时刻」，真实终点是现在，
            // 否则累计会永远停在 20 秒前的快照上，阈值永远差一口气。
            val rawEnd = if (s.ongoing) maxOf(s.end, now) else s.end
            val start = maxOf(s.start, cutoff)
            val end = minOf(rawEnd, now)
            if (end <= start) continue

            if (prevEnd >= 0L) {
                val gap = (start - prevEnd).coerceAtLeast(0L)
                acc = when {
                    gap >= rest -> (acc - gap).coerceAtLeast(0L)
                    prevEnd - prevStart < SINGLE_USE_MS -> acc
                    else -> 0L
                }
            }
            acc += end - start
            prevStart = start
            prevEnd = end
        }
        return acc
    }
}
