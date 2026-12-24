package com.screentrace.domain

import com.screentrace.ui.TimelineRow

/**
 * 时间线精简模式：熄屏 / 无采集记录段全部保留，只折叠每次亮屏内部的中间应用。
 *
 * 输入必须已按开始时间倒序；每个亮屏段内只保留最后一个应用与第一个应用，
 * 在两者之间插入一条 [TimelineRow.MoreApps]，展开/收起状态由界面按该段独立维护。
 */
object TimelineCompact {

    fun fold(rows: List<TimelineRow>, expanded: Set<Long>): List<TimelineRow> {
        val out = ArrayList<TimelineRow>(rows.size)
        var index = 0
        while (index < rows.size) {
            val row = rows[index]
            if (row !is TimelineRow.App) {
                if (row !is TimelineRow.SessionDelta || !row.foldable) {
                    out += row
                }
                index++
                continue
            }
            var end = index + 1
            while (end < rows.size && rows[end] is TimelineRow.App) end++
            val apps = rows.subList(index, end).filterIsInstance<TimelineRow.App>()
            val anchor = apps.last().ui.start
            out += apps.first()
            if (apps.size > 2) {
                out += TimelineRow.MoreApps(
                    anchor = anchor,
                    hiddenCount = apps.size - 2,
                    delta = apps.first().sessionDelta
                )
                if (anchor in expanded) {
                    out.addAll(apps.subList(1, apps.size - 1))
                }
            }
            if (apps.size > 1) {
                out += apps.last()
            }
            index = end
        }
        return out
    }
}
