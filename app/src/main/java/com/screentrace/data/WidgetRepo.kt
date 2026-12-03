package com.screentrace.data

import android.content.Context
import com.screentrace.util.Fmt
import com.screentrace.util.Hourly

/**
 * 小组件的数据快照。
 *
 * 和 [com.screentrace.ui.AppViewModel] 分开是有意的：卡片渲染跑在启动器进程的
 * AppWidget 更新回调里，不该把整个 ViewModel（连带协程作用域、权限状态、服务引用）
 * 拉起来。这里只做一次只读查询，拿到四个数就走。
 */
class WidgetRepo(context: Context) {

    private val repo = EventRepository(context)

    /**
     * 今日（自然日）的亮屏时长与逐小时分布。
     *
     * 逐小时只算亮屏——卡片上不画息屏，所以不用像首页那样再跑一遍「短熄屏」判定。
     */
    fun today(now: Long = System.currentTimeMillis()): WidgetSnapshot {
        val date = Fmt.dateOf(now)
        val dayStart = Fmt.startOfDay(date)
        val dayEnd = Fmt.endOfDay(date)
        val hourOn = LongArray(24)
        var total = 0L

        for (s in repo.screenSessions(dayStart, dayEnd)) {
            val from = maxOf(s.start, dayStart)
            val to = minOf(s.end, dayEnd)
            if (to <= from) continue
            total += to - from
            Hourly.bucket(hourOn, from, to, dayStart, dayEnd)
        }

        return WidgetSnapshot(screenOnMs = total, hourOn = hourOn, updatedAt = now)
    }
}

data class WidgetSnapshot(
    val screenOnMs: Long,
    val hourOn: LongArray,
    val updatedAt: Long
) {
    // LongArray 用引用相等，data class 自动生成的 equals/hashCode 会误导；
    // 这个快照只用于渲染，不参与比较，显式覆盖掉以免以后误用。
    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = System.identityHashCode(this)
}
