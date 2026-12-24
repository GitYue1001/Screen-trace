package com.screentrace.domain

import com.screentrace.data.BatterySample
import kotlin.math.abs

/**
 * 一段时间（亮屏段或锁屏段）的电量结算结果。
 *
 * [startLevel] / [endLevel] 是按边界时刻就近匹配到的采样电量；
 * [delta] = 终点电量 - 起点电量，负数为耗电、正数为充电，任一端缺失或尚未结束为 null。
 */
data class BatterySegment(
    val start: Long,
    val end: Long?,
    val startLevel: Int?,
    val endLevel: Int?,
    val delta: Int?,
    val ongoing: Boolean
) {
    val hasData: Boolean get() = startLevel != null || endLevel != null
}

/**
 * 时间线电量推导（纯函数）。
 *
 * 亮屏段 = 解锁（SCREEN_ON）→ 锁屏（SCREEN_OFF）；
 * 锁屏段 = 本次锁屏 → 下次解锁（尚未解锁时 [lockSegment] 的 unlockTs 传 null，标记待结算）。
 */
object BatteryTimeline {

    /**
     * 边界时刻与采样点的最大允许偏差。
     *
     * 亮灭屏广播会即时采样，正常只差几百毫秒；广播被拦截时靠 5 分钟节流的补点兜底，
     * 但把 4 分钟外的样本说成「解锁时电量」就是误导，超出容差宁可显示缺失。
     */
    const val MATCH_TOLERANCE_MS = 2 * 60_000L

    /** 取距离 [ts] 最近且在容差内的样本；距离相同时取更早的那个 */
    fun sampleAt(
        samples: List<BatterySample>,
        ts: Long,
        toleranceMs: Long = MATCH_TOLERANCE_MS
    ): BatterySample? {
        var best: BatterySample? = null
        var bestDist = Long.MAX_VALUE
        for (s in samples) {
            val d = abs(s.ts - ts)
            if (d > toleranceMs) continue
            if (d < bestDist || (d == bestDist && best != null && s.ts < best.ts)) {
                best = s
                bestDist = d
            }
        }
        return best
    }

    fun usageSegment(
        start: Long,
        end: Long,
        ongoing: Boolean,
        samples: List<BatterySample>,
        toleranceMs: Long = MATCH_TOLERANCE_MS
    ): BatterySegment {
        val a = sampleAt(samples, start, toleranceMs)
        var b = if (ongoing) null else sampleAt(samples, end, toleranceMs)
        if (a != null && b != null && a.ts == b.ts && start != end) {
            // 同一个点同时落在段两端容差里（段很短且边界样本缺失）：不能拿它冒充两端，
            // 否则会得出虚假的「电量不变」。
            b = null
        }
        val delta = if (a != null && b != null) b.level - a.level else null
        return BatterySegment(
            start = start,
            end = if (ongoing) null else end,
            startLevel = a?.level,
            endLevel = b?.level,
            delta = delta,
            ongoing = ongoing
        )
    }

    fun lockSegment(
        lockTs: Long,
        unlockTs: Long?,
        samples: List<BatterySample>,
        toleranceMs: Long = MATCH_TOLERANCE_MS
    ): BatterySegment {
        val a = sampleAt(samples, lockTs, toleranceMs)
        var b = unlockTs?.let { sampleAt(samples, it, toleranceMs) }
        if (unlockTs != null && a != null && b != null && a.ts == b.ts && lockTs != unlockTs) {
            b = null
        }
        val delta = if (a != null && b != null) b.level - a.level else null
        return BatterySegment(
            start = lockTs,
            end = unlockTs,
            startLevel = a?.level,
            endLevel = b?.level,
            delta = delta,
            ongoing = unlockTs == null
        )
    }

    /** 净变化文案：负数为耗电、正数为充电、0 为不变 */
    fun deltaText(delta: Int): String = when {
        delta < 0 -> "耗电 ${-delta}%"
        delta > 0 -> "充电 +$delta%"
        else -> "电量不变"
    }
}
