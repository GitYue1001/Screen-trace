package com.screentrace.domain

import com.screentrace.data.EndReason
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
    fun `展开后按原顺序还原中间应用`() {
        val rows = listOf(app(4, 400L), app(3, 300L), app(2, 200L), app(1, 100L), off)
        assertEquals(rows, TimelineCompact.fold(rows, setOf(100L)))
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
                app(5, 500L), app(4, 400L), app(3, 300L),
                off,
                app(2, 200L), TimelineRow.MoreApps(100L, 0), app(1, 100L)
            ),
            folded
        )
    }
}
