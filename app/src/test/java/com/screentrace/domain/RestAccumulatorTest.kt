package com.screentrace.domain

import com.screentrace.data.EndReason
import com.screentrace.data.ScreenSession
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 连续用眼累计的回归测试。
 *
 * 这些规则不是「看起来合理」就够的：合并、扣减、清零三条分支互相覆盖，
 * 写错一条只会在用了一整天之后才表现为「怎么不提醒了」。
 */
class RestAccumulatorTest {

    private val min = 60_000L
    private val sec = 1_000L
    private val restMs = 20 * sec

    private fun on(startMin: Long, lenMin: Long, ongoing: Boolean = false) =
        onMs(startMin * min, lenMin * min, ongoing)

    private fun onMs(startMs: Long, lenMs: Long, ongoing: Boolean = false) = ScreenSession(
        start = startMs,
        end = startMs + lenMs,
        endReason = if (ongoing) EndReason.ONGOING else EndReason.SCREEN_OFF,
        ongoing = ongoing
    )

    private fun acc(sessions: List<ScreenSession>, nowMin: Long, resetMin: Long = 0L, rest: Long = restMs) =
        RestAccumulator.accumulate(sessions, nowMin * min, rest, resetMin * min)

    @Test
    fun `没有会话时为零`() {
        assertEquals(0L, acc(emptyList(), nowMin = 100))
    }

    @Test
    fun `单段亮屏按原样累计`() {
        assertEquals(10 * min, acc(listOf(on(0, 10)), nowMin = 10))
    }

    @Test
    fun `短息屏后两段合并累计`() {
        // 10 分钟 → 息屏 10 秒 → 5 分钟
        assertEquals(15 * min, acc(listOf(on(0, 10), on(10, 5)), nowMin = 20))
    }

    @Test
    fun `长息屏先扣减再累加`() {
        // 10 分钟 → 息屏 5 分钟 → 5 分钟：max(0, 10-5)=5，再加 5
        assertEquals(10 * min, acc(listOf(on(0, 10), on(15, 5)), nowMin = 20))
    }

    @Test
    fun `息屏长于累计时长时从零开始`() {
        // 10 分钟 → 息屏 20 分钟 → 5 分钟：扣到 0，再加 5
        assertEquals(5 * min, acc(listOf(on(0, 10), on(30, 5)), nowMin = 35))
    }

    @Test
    fun `上一段已满二十分钟且短暂息屏则重新计数`() {
        // 25 分钟 → 息屏 10 秒 → 5 分钟：上一段够长，不并入下一轮
        assertEquals(5 * min, acc(listOf(on(0, 25), on(25, 5)), nowMin = 30))
    }

    @Test
    fun `息屏恰好等于休息时长按长息屏处理`() {
        // 10 分钟 → 息屏 20 秒（== 休息时长）→ 5 分钟：先扣掉这 20 秒，再加 5 分钟
        val sessions = listOf(onMs(0, 10 * min), onMs(10 * min + 20 * sec, 5 * min))
        assertEquals(
            15 * min - 20 * sec,
            RestAccumulator.accumulate(sessions, 20 * min, 20 * sec, 0L)
        )
    }

    @Test
    fun `进行中的会话按当前时刻裁剪`() {
        // 段起点 0，库里记的终点也是 0，但它是进行中的，真实长度是到 now 的 10 分钟
        val ongoing = ScreenSession(
            start = 0L,
            end = 0L,
            endReason = EndReason.ONGOING,
            ongoing = true
        )
        assertEquals(10 * min, acc(listOf(ongoing), nowMin = 10))
    }

    @Test
    fun `累计起点之前的时长被裁掉`() {
        // 会话 0–10 分钟，但只在第 6 分钟之后开始算
        assertEquals(4 * min, acc(listOf(on(0, 10)), nowMin = 12, resetMin = 6))
    }

    @Test
    fun `零长度与倒序会话不影响结果`() {
        val zero = ScreenSession(start = 5 * min, end = 5 * min, endReason = EndReason.UNKNOWN, ongoing = false)
        assertEquals(10 * min, acc(listOf(on(0, 10), zero), nowMin = 12))
    }

    @Test
    fun `休息时长为零时不会除零或死循环`() {
        // 设置层会夹到 5 秒以上，这里只保证极端值也不炸：
        // 0 被当成 1 毫秒，5 分钟的息屏按长息屏扣减，10-5 再加 5 = 10
        assertEquals(10 * min, acc(listOf(on(0, 10), on(15, 5)), nowMin = 20, rest = 0L))
    }

    @Test
    fun `只有今天这条链有累计 隔夜空档会把它扣光`() {
        // 昨天用了 20 分钟，隔了一夜，今天再用 5 分钟
        val sessions = listOf(on(0, 20), on(600, 5))
        assertEquals(5 * min, acc(sessions, nowMin = 605))
    }
}
