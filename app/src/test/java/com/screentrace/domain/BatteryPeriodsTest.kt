package com.screentrace.domain

import com.screentrace.data.BatteryKind
import com.screentrace.data.BatterySample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryPeriodsTest {

    @Test
    fun `匹配最近的同类型快照且不越出窗口`() {
        val samples = listOf(
            BatterySample(100L, 80, BatteryKind.SCREEN_ON),
            BatterySample(110L, 79, BatteryKind.SCREEN_ON),
            BatterySample(122L, 70, BatteryKind.SCREEN_OFF),
            BatterySample(200L, 60, BatteryKind.SCREEN_ON)
        )
        assertEquals(80, BatteryPeriods.match(samples, 104L, BatteryKind.SCREEN_ON)?.level)
        assertEquals(79, BatteryPeriods.match(samples, 109L, BatteryKind.SCREEN_ON)?.level)
        assertEquals(70, BatteryPeriods.match(samples, 110L, BatteryKind.SCREEN_OFF)?.level)
        assertNull(BatteryPeriods.match(samples, 10_000L, BatteryKind.SCREEN_ON, 1_000L))
    }

    @Test
    fun `差值区分充电 耗电 持平与缺失`() {
        assertEquals(15, BatteryPeriods.delta(60, 75)!!.change)
        assertEquals(-12, BatteryPeriods.delta(80, 68)!!.change)
        assertEquals(0, BatteryPeriods.delta(70, 70)!!.change)
        assertNull(BatteryPeriods.delta(null, 70))
        assertNull(BatteryPeriods.delta(70, null))
    }
}
