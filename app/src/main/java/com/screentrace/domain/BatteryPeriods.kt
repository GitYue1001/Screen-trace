package com.screentrace.domain

import com.screentrace.data.BatteryDelta
import com.screentrace.data.BatterySample
import kotlin.math.abs

/** 电量快照与亮灭屏边界配对，并计算一段期间的净变化。 */
object BatteryPeriods {

    /** 广播与 UsageEvents 的时间戳可能差几秒，超过这个窗口就不认。 */
    const val MATCH_WINDOW_MS = 2 * 60_000L

    fun match(
        samples: List<BatterySample>,
        targetTs: Long,
        kind: Int,
        windowMs: Long = MATCH_WINDOW_MS
    ): BatterySample? =
        samples.asSequence()
            .filter { it.kind == kind && abs(it.ts - targetTs) <= windowMs }
            .minWithOrNull(
                compareBy<BatterySample> { abs(it.ts - targetTs) }.thenBy { it.ts }
            )

    fun delta(startLevel: Int?, endLevel: Int?): BatteryDelta? =
        if (startLevel == null || endLevel == null) null
        else BatteryDelta(startLevel, endLevel)
}
