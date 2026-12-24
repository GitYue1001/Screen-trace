package com.screentrace.ui

/**
 * 精简模式的时间线折叠（纯函数）：每个亮屏段只保留解锁后第一个与锁屏前最后一个应用。
 *
 * [rows] 必须是按时间倒序、且已应用小时筛选的列表；[spans] 是当日亮屏段（升序）。
 * 熄屏 / 无采集记录行不属于任何亮屏段，原样保留以标明各段边界。
 * 放在 ui 包而不是 domain：折叠只涉及展示行，不反向依赖 ui 层会破坏 domain → data 的依赖方向。
 */
object CompactTimeline {

    fun fold(
        rows: List<TimelineRow>,
        spans: List<ScreenSpan>,
        expandedKeys: Set<Long> = emptySet()
    ): List<TimelineRow> {
        if (spans.isEmpty()) return rows

        val out = ArrayList<TimelineRow>(rows.size)
        var bucket = ArrayList<TimelineRow.App>()
        var bucketSpan: ScreenSpan? = null

        fun flush() {
            val span = bucketSpan ?: return
            val list = bucket
            bucket = ArrayList()
            bucketSpan = null
            if (list.size <= 2) {
                out.addAll(list)
                return
            }
            // 倒序下第一条是锁屏前最后，最后一条是解锁后第一个
            val hidden = list.size - 2
            val expanded = span.key in expandedKeys
            out += list.first()
            out += TimelineRow.Details(
                segmentKey = span.key,
                hiddenCount = hidden,
                expanded = expanded,
                start = list.first().start
            )
            if (expanded) out.addAll(list.drop(1)) else out += list.last()
        }

        for (row in rows) {
            val app = row as? TimelineRow.App
            val span = app?.let { r ->
                spans.firstOrNull { r.ui.start >= it.from && r.ui.start < it.to }
            }
            if (app == null || span == null) {
                flush()
                out += row
            } else {
                if (bucketSpan != null && bucketSpan?.key != span.key) flush()
                bucketSpan = span
                bucket += app
            }
        }
        flush()
        return out
    }
}
