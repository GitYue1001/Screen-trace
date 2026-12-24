package com.screentrace.domain

import com.screentrace.data.BatterySample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryTimelineTest {

    private val min = 60_000L
    private fun s(ts: Long, level: Int, charging: Boolean = false) = BatterySample(ts, level, charging)

    @Test
    fun `边界取点取容差内最近的样本`() {
        val samples = listOf(s(100 * min, 80), s(103 * min, 79))
        assertEquals(80, BatteryTimeline.sampleAt(samples, 101 * min)?.level)
        assertEquals(79, BatteryTimeline.sampleAt(samples, 104 * min)?.level)
    }

    @Test
    fun `超出容差视为缺失`() {
        val samples = listOf(s(100 * min, 80))
        assertEquals(80, BatteryTimeline.sampleAt(samples, 102 * min)?.level)
        assertNull(BatteryTimeline.sampleAt(samples, 102 * min + 1))
    }

    @Test
    fun `距离相同时取更早的样本`() {
        val samples = listOf(s(100 * min, 80), s(102 * min, 77))
        assertEquals(80, BatteryTimeline.sampleAt(samples, 101 * min)?.level)
    }

    @Test
    fun `亮屏段耗电`() {
        val samples = listOf(s(100 * min, 82), s(130 * min, 75))
        val seg = BatteryTimeline.usageSegment(100 * min, 130 * min, ongoing = false, samples = samples)
        assertEquals(82, seg.startLevel)
        assertEquals(75, seg.endLevel)
        assertEquals(-7, seg.delta)
        assertEquals("耗电 7%", BatteryTimeline.deltaText(seg.delta!!))
        assertFalse(seg.ongoing)
        assertTrue(seg.hasData)
    }

    @Test
    fun `亮屏段充电与不变`() {
        val charged = BatteryTimeline.usageSegment(
            100 * min, 120 * min, ongoing = false,
            samples = listOf(s(100 * min, 60), s(120 * min, 68))
        )
        assertEquals(8, charged.delta)
        assertEquals("充电 +8%", BatteryTimeline.deltaText(charged.delta!!))

        val same = BatteryTimeline.usageSegment(
            100 * min, 120 * min, ongoing = false,
            samples = listOf(s(100 * min, 60), s(120 * min, 60))
        )
        assertEquals(0, same.delta)
        assertEquals("电量不变", BatteryTimeline.deltaText(same.delta!!))
    }

    @Test
    fun `进行中的亮屏段不结算终点`() {
        val samples = listOf(s(100 * min, 82), s(110 * min, 70))
        val seg = BatteryTimeline.usageSegment(
            100 * min, 110 * min, ongoing = true, samples = samples
        )
        assertEquals(82, seg.startLevel)
        assertNull(seg.endLevel)
        assertNull(seg.delta)
        assertTrue(seg.ongoing)
        assertNull(seg.end)
    }

    @Test
    fun `终点样本缺失时保留起点电量但不给差值`() {
        val seg = BatteryTimeline.usageSegment(
            100 * min, 130 * min, ongoing = false,
            samples = listOf(s(100 * min, 82))
        )
        assertEquals(82, seg.startLevel)
        assertNull(seg.endLevel)
        assertNull(seg.delta)
        assertTrue(seg.hasData)
    }

    @Test
    fun `同一样本不会同时充当段两端`() {
        val samples = listOf(s(100 * min, 82))
        val seg = BatteryTimeline.usageSegment(
            100 * min, 100 * min + 30_000L, ongoing = false, samples = samples
        )
        assertEquals(82, seg.startLevel)
        assertNull(seg.endLevel)
        assertNull(seg.delta)
    }

    @Test
    fun `锁屏段完整结算与跨夜`() {
        val samples = listOf(
            s(23 * 60 * min + 50 * min, 90),
            s(24 * 60 * min + 7 * 60 * min + 30 * min, 84)
        )
        val lockTs = 23 * 60 * min + 50 * min
        val unlockTs = 24 * 60 * min + 7 * 60 * min + 30 * min
        val seg = BatteryTimeline.lockSegment(lockTs, unlockTs, samples)
        assertEquals(90, seg.startLevel)
        assertEquals(84, seg.endLevel)
        assertEquals(-6, seg.delta)
        assertFalse(seg.ongoing)
    }

    @Test
    fun `锁屏段待解锁结算`() {
        val samples = listOf(s(100 * min, 79))
        val seg = BatteryTimeline.lockSegment(100 * min, null, samples)
        assertEquals(79, seg.startLevel)
        assertNull(seg.endLevel)
        assertNull(seg.delta)
        assertTrue(seg.ongoing)
        assertTrue(seg.hasData)
    }

    @Test
    fun `完全没有样本时没有数据可显示`() {
        val seg = BatteryTimeline.usageSegment(100 * min, 130 * min, false, emptyList())
        assertFalse(seg.hasData)
        assertNull(seg.delta)
    }
}
