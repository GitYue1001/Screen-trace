package com.screentrace.domain

import com.screentrace.data.EndReason
import com.screentrace.data.BatteryDelta
import com.screentrace.ui.AppSessionUi
import com.screentrace.ui.TimelineRow
import org.junit.Assert.assertEquals
import org.junit.Test

class TimelineCompactTest {

    private fun app(id: Long, start: Long): TimelineRow.App = TimelineRow.App(
        AppSessionUi(
            id = id,
            pkg = "pkg$id",
            label = "App$id",
            start = start,
            end = start + 1000L,
            duration = 1000L,
            ongoing = false,
            endReason = EndReason.SWITCHED,
            noise = false
        )
    )

    private val off = TimelineRow.Off(4000L, 5000L)

    @Test
    fun `熄屏段保留 亮屏内部只留首尾并插入展开按钮`() {
        val rows = listOf(app(3, 300L), app(2, 200L), app(1, 100L), off)
        val folded = TimelineCompact.fold(rows, emptySet())
        assertEquals(listOf(app(3, 300L), TimelineRow.MoreApps(100L, 1), app(1, 100L), off), folded)
    }

    @Test
    fun `展开后按钮仍在首尾之间并还原中间应用`() {
        val rows = listOf(app(4, 400L), app(3, 300L), app(2, 200L), app(1, 100L), off)
        assertEquals(
            listOf(
                app(4, 400L), TimelineRow.MoreApps(100L, 2),
                app(3, 300L), app(2, 200L), app(1, 100L), off
            ),
            TimelineCompact.fold(rows, setOf(100L))
        )
    }

    @Test
    fun `单个应用或首尾重合不显示按钮`() {
        val single = listOf(app(1, 100L), off, app(2, 50L))
        assertEquals(single, TimelineCompact.fold(single, emptySet()))
    }

    @Test
    fun `多个亮屏段独立保留熄屏与各自展开状态`() {
        val rows = listOf(
            app(5, 500L), app(4, 400L), app(3, 300L),
            off,
            app(2, 200L), app(1, 100L)
        )
        val folded = TimelineCompact.fold(rows, setOf(300L))
        assertEquals(
            listOf(
                app(5, 500L), TimelineRow.MoreApps(300L, 1), app(4, 400L), app(3, 300L),
                off,
                app(2, 200L), app(1, 100L)
            ),
            folded
        )
    }

    @Test
    fun `只有两个应用时不显示展开按钮 电量行原样保留`() {
        val deltaRow = TimelineRow.SessionDelta(100L, 300L, BatteryDelta(80, 75))
        val rows = listOf(app(2, 200L), app(1, 100L), deltaRow, off)
        assertEquals(rows, TimelineCompact.fold(rows, emptySet()))
    }

    @Test
    fun `净变化随折叠行保留在首尾应用之间且不重复`() {
        val delta = BatteryDelta(80, 75)
        val latest = app(3, 300L).copy(sessionDelta = delta)
        val fallback = TimelineRow.SessionDelta(100L, 300L, delta, foldable = true)
        val rows = listOf(latest, app(2, 200L), app(1, 100L), fallback, off)
        val collapsed = TimelineCompact.fold(rows, emptySet())
        assertEquals(
            listOf(latest, TimelineRow.MoreApps(100L, 1, delta), app(1, 100L), off),
            collapsed
        )
        val expanded = TimelineCompact.fold(rows, setOf(100L))
        assertEquals(
            listOf(
                latest,
                TimelineRow.MoreApps(100L, 1, delta),
                app(2, 200L),
                app(1, 100L),
                off
            ),
            expanded
        )
    }

    @Test
    fun `净变化行按亮屏段结束时刻定位到段首`() {
        val row = TimelineRow.SessionDelta(100L, 300L, BatteryDelta(80, 75))
        assertEquals(300L, row.start)
    }
}
