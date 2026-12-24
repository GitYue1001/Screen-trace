package com.screentrace.ui

import com.screentrace.domain.BatterySegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactTimelineTest {

    private fun app(start: Long, name: String) = TimelineRow.App(
        AppSessionUi(
            id = start,
            pkg = "pkg.$name",
            label = name,
            start = start,
            end = start + 60_000L,
            duration = 60_000L,
            ongoing = false,
            endReason = 0,
            noise = false
        )
    )

    private fun labels(rows: List<TimelineRow>): List<String> = rows.map { row ->
        when (row) {
            is TimelineRow.App -> row.ui.label
            is TimelineRow.Details -> "详情(${row.hiddenCount},${row.expanded}${row.batteryDelta?.let { ",$it" } ?: ""})"
            is TimelineRow.Off -> "熄屏"
            is TimelineRow.Unknown -> "无采集"
            is TimelineRow.Battery -> if (row.lockPeriod) "锁屏电量" else "亮屏电量"
        }
    }

    private fun usageBattery(start: Long, delta: Int? = -5) = TimelineRow.Battery(
        key = "u-$start",
        start = start,
        end = start + 400L,
        lockPeriod = false,
        segment = BatterySegment(start, start + 400L, 80, delta?.let { 80 + it }, delta, false),
        segmentKey = start
    )

    private fun lockBattery(start: Long, unlock: Long) = TimelineRow.Battery(
        key = "l-$start-$unlock",
        start = start,
        end = unlock,
        lockPeriod = true,
        segment = BatterySegment(start, unlock, 51, 52, 1, false)
    )

    private val span1 = ScreenSpan(key = 100L, from = 100L, to = 600L)
    private val span2 = ScreenSpan(key = 800L, from = 800L, to = 1_300L)

    @Test
    fun `没有亮屏段时原样返回`() {
        val rows = listOf(app(500L, "C"), app(200L, "B"), app(100L, "A"))
        assertEquals(rows, CompactTimeline.fold(rows, emptyList()))
    }

    @Test
    fun `一段内不超过两个应用时不插入折叠行`() {
        val rows = listOf(app(500L, "B"), app(200L, "A"))
        assertEquals(listOf("B", "A"), labels(CompactTimeline.fold(rows, listOf(span1))))
        assertEquals(listOf("A"), labels(CompactTimeline.fold(listOf(app(200L, "A")), listOf(span1))))
    }

    @Test
    fun `多个应用只留锁屏前最后与解锁后第一`() {
        // 倒序：D(锁屏前最后) C B A(解锁后第一)
        val rows = listOf(app(500L, "D"), app(400L, "C"), app(300L, "B"), app(200L, "A"))
        val folded = CompactTimeline.fold(rows, listOf(span1))
        assertEquals(listOf("D", "详情(2,false)", "A"), labels(folded))
        val details = folded[1] as TimelineRow.Details
        assertEquals(span1.key, details.segmentKey)
    }

    @Test
    fun `展开后显示全部行并标记可收起`() {
        val rows = listOf(app(500L, "D"), app(400L, "C"), app(300L, "B"), app(200L, "A"))
        val folded = CompactTimeline.fold(rows, listOf(span1), setOf(span1.key))
        assertEquals(listOf("D", "详情(2,true)", "C", "B", "A"), labels(folded))
    }

    @Test
    fun `多段独立展开且熄屏间隙行保留`() {
        val rows = listOf(
            app(1_200L, "F"), app(1_100L, "E"), app(1_000L, "D"), app(900L, "C"),
            TimelineRow.Off(800L, 800L + 60_000L),
            app(500L, "B"), app(400L, "B2"), app(300L, "B3"), app(200L, "A")
        )
        val folded = CompactTimeline.fold(rows, listOf(span1, span2), setOf(span1.key))
        assertEquals(
            listOf("F", "详情(2,false)", "C", "熄屏", "B", "详情(2,true)", "B2", "B3", "A"),
            labels(folded)
        )
    }

    @Test
    fun `落在亮屏段之外的应用不被折叠`() {
        val rows = listOf(app(700L, "段外"), app(500L, "D"), app(300L, "B"), app(200L, "A"))
        assertEquals(
            listOf("段外", "D", "详情(1,false)", "A"),
            labels(CompactTimeline.fold(rows, listOf(span1)))
        )
    }

    @Test
    fun `有折叠行时隐藏独立亮屏电量行并把差值并到折叠行`() {
        val rows = listOf(
            app(500L, "D"), app(400L, "C"), app(300L, "B"), app(200L, "A"),
            usageBattery(100L, -5),
            lockBattery(50L, 100L)
        )
        val folded = CompactTimeline.fold(
            rows, listOf(span1), emptySet(), usageDeltas = mapOf(100L to -5)
        )
        assertEquals(
            listOf("D", "详情(2,false,-5)", "A", "锁屏电量"),
            labels(folded)
        )
        val details = folded[1] as TimelineRow.Details
        assertEquals(-5, details.batteryDelta)
        assertEquals(1, folded.count { it is TimelineRow.Battery && it.lockPeriod })
    }

    @Test
    fun `没有折叠行时保留独立亮屏电量行`() {
        val rows = listOf(app(500L, "B"), app(200L, "A"), usageBattery(100L, -5))
        val folded = CompactTimeline.fold(
            rows, listOf(span1), emptySet(), usageDeltas = mapOf(100L to -5)
        )
        assertEquals(listOf("B", "A", "亮屏电量"), labels(folded))
        assertTrue(folded.none { it is TimelineRow.Details })
    }

    @Test
    fun `展开后折叠行仍带着该段耗电`() {
        val rows = listOf(
            app(500L, "D"), app(400L, "C"), app(200L, "A"),
            usageBattery(100L, 3)
        )
        val folded = CompactTimeline.fold(
            rows, listOf(span1), setOf(span1.key), usageDeltas = mapOf(100L to 3)
        )
        assertEquals(
            listOf("D", "详情(1,true,3)", "C", "A"),
            labels(folded)
        )
    }

    @Test
    fun `无差值的进行中亮屏段折叠行不显示电量`() {
        val rows = listOf(
            app(500L, "D"), app(400L, "C"), app(200L, "A"),
            usageBattery(100L, delta = null)
        )
        val folded = CompactTimeline.fold(rows, listOf(span1), usageDeltas = emptyMap())
        assertEquals(listOf("D", "详情(1,false)", "A"), labels(folded))
    }

    @Test
    fun `展开标记只影响对应的亮屏段`() {
        val rows = listOf(
            app(1_200L, "F"), app(1_100L, "E"), app(1_000L, "D"), app(900L, "C"),
            app(500L, "B"), app(400L, "B2"), app(300L, "B3"), app(200L, "A")
        )
        val folded = CompactTimeline.fold(rows, listOf(span1, span2), setOf(span2.key))
        assertEquals(
            listOf("F", "详情(2,true)", "E", "D", "C", "B", "详情(2,false)", "A"),
            labels(folded)
        )
        assertTrue(folded.any { it is TimelineRow.Details && it.expanded })
    }
}
