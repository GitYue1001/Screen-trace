package com.screentrace.domain

import com.screentrace.data.AppSession
import com.screentrace.data.EndReason
import com.screentrace.data.EventKind
import com.screentrace.data.RawEvent
import com.screentrace.data.ScreenSession

data class SynthResult(
    val appSessions: List<AppSession>,
    val screenSessions: List<ScreenSession>
)

/**
 * 事件流 → 会话的还原器。
 *
 * 这是一个纯函数（除了注入的时钟），不碰数据库、不碰 Android API，便于单测。
 *
 * 需要解决的四个现实问题：
 *
 * 1. **同一应用内的 Activity 切换**。用户从微信聊天页进入朋友圈，系统会上报
 *    `A_PAUSED → B_RESUMED`，两者 packageName 相同。若按「PAUSE 即结束」处理，
 *    每一次页面跳转都会切出一个新会话，统计结果被切成碎片。
 *    解法：PAUSE 只记一个「待定暂停点」，不立即闭合；等下一个事件到达再判定——
 *    同包 RESUMED 视为应用内切换（延续），异包 RESUMED / SCREEN_OFF / 超时视为真正离开。
 *
 * 2. **异常退出导致的悬挂事件**。进程被杀、系统重启、事件丢失，都会让某个 RESUMED
 *    后面永远等不到配对的 PAUSED。解法：收尾时把未闭合会话标记 `ongoing`，
 *    并在遇到 SCREEN_ON / 关机时兜底截断。
 *
 * 3. **时钟回拨**。NTP 校时、用户手改时间会让时间戳倒退，直接换算会出现负时长。
 *    解法：`ts` 单调化——任何小于前一条事件的时间戳都被钳制为前一条的时间戳。
 *
 * 4. **零长度与瞬时事件**。兜底截断可能产生 start == end 的空会话。
 *    解法：直接丢弃，不让脏数据进入统计。
 */
class Synthesizer(private val now: () -> Long = System::currentTimeMillis) {

    fun synth(rawEvents: List<RawEvent>, tailTs: Long = now()): SynthResult {
        val outApps = ArrayList<AppSession>()
        val outScreens = ArrayList<ScreenSession>()

        // 当前打开的应用前台会话
        var curPkg: String? = null
        var curCls = ""
        var curStart = 0L

        // 当前打开的屏幕点亮会话
        var curScreenStart: Long? = null

        // 「待定暂停点」：只记录，不立即闭合
        var pauseTs: Long? = null
        var pausePkg: String? = null

        var lastTs = 0L

        fun flushApp(endTs: Long, reason: Int) {
            val pkg = curPkg ?: return
            if (endTs > curStart) {
                outApps += AppSession(
                    pkg = pkg,
                    cls = curCls,
                    start = curStart,
                    end = endTs,
                    endReason = reason,
                    ongoing = false
                )
            }
            curPkg = null
            curCls = ""
        }

        fun flushScreen(endTs: Long, reason: Int) {
            val start = curScreenStart ?: return
            if (endTs > start) {
                outScreens += ScreenSession(
                    start = start,
                    end = endTs,
                    endReason = reason,
                    ongoing = false
                )
            }
            curScreenStart = null
        }

        fun clearPending() {
            pauseTs = null
            pausePkg = null
        }

        // 同一毫秒内的多条事件需要确定顺序：先结束、再开始
        val sorted = rawEvents.sortedWith(
            compareBy({ it.ts }, { orderOf(it.kind) })
        )

        for (e in sorted) {
            // 时钟回拨保护
            var ts = e.ts
            if (ts < lastTs) ts = lastTs
            lastTs = ts

            when (e.kind) {
                EventKind.SCREEN_ON -> {
                    flushScreen(ts, EndReason.UNKNOWN)
                    pauseTs?.let { flushApp(it, EndReason.LEFT_APP) }
                    clearPending()
                    curScreenStart = ts
                }

                EventKind.SCREEN_OFF -> {
                    val pending = pauseTs
                    if (pending != null) {
                        flushApp(pending, EndReason.SCREEN_OFF)
                        clearPending()
                    } else {
                        flushApp(ts, EndReason.SCREEN_OFF)
                    }
                    flushScreen(ts, EndReason.SCREEN_OFF)
                }

                EventKind.APP_RESUME -> {
                    if (e.pkg.isEmpty()) continue
                    val pending = pauseTs
                    if (curPkg == e.pkg) {
                        if (pending != null && ts - pending > MERGE_GAP_MS) {
                            // 同包名但离开时间较长（例如下拉通知栏后回来）：
                            // 不能合并，否则中间的空档会被算进使用时长。
                            flushApp(pending, EndReason.LEFT_APP)
                            clearPending()
                            curPkg = e.pkg
                            curCls = e.cls
                            curStart = ts
                        } else {
                            // 同一应用（含应用内 Activity 切换）：延续当前会话，不切分
                            clearPending()
                        }
                    } else {
                        if (curPkg != null) {
                            if (pending != null) {
                                flushApp(pending, EndReason.LEFT_APP)
                            } else {
                                flushApp(ts, EndReason.SWITCHED)
                            }
                        }
                        clearPending()
                        curPkg = e.pkg
                        curCls = e.cls
                        curStart = ts
                    }
                }

                EventKind.APP_PAUSE -> {
                    if (e.pkg.isEmpty()) continue
                    // 只记待定暂停点，等下一个事件来判定
                    if (curPkg == e.pkg) {
                        pauseTs = ts
                        pausePkg = e.pkg
                    }
                }

                EventKind.APP_STOP -> {
                    if (e.pkg.isEmpty()) continue
                    if (curPkg == e.pkg) {
                        val endTs = pauseTs ?: ts
                        flushApp(endTs, EndReason.LEFT_APP)
                        clearPending()
                    }
                }

                EventKind.DEVICE_SHUTDOWN, EventKind.DEVICE_STARTUP -> {
                    val endTs = pauseTs ?: ts
                    flushApp(endTs, EndReason.SHUTDOWN)
                    flushScreen(ts, EndReason.SHUTDOWN)
                    clearPending()
                }
            }
        }

        // 收尾
        //
        // tail 的三重约束：
        // 1. 不小于最后一条事件的时间（防止时钟偏差导致 end < start）
        // 2. 不超过当前时间（未来时间戳不可信）
        // 3. 不超过「最后一条事件 + MAX_ONGOING」——如果采集已经停了几天，
        //    最后一个未闭合的 RESUMED 会变成一条几十小时的假会话。
        //    这里是安全阀：宁可少报一段时间，也不要凭空造出 3 天的使用记录。
        //    采集恢复后会话会被重新推导，误报会自动修正。
        val tail = minOf(maxOf(tailTs, lastTs), lastTs + MAX_ONGOING_MS)
        pauseTs?.let {
            flushApp(it, EndReason.LEFT_APP)
            clearPending()
        }
        curPkg?.let { pkg ->
            if (tail > curStart) {
                outApps += AppSession(
                    pkg = pkg,
                    cls = curCls,
                    start = curStart,
                    end = tail,
                    endReason = EndReason.ONGOING,
                    ongoing = true
                )
            }
            curPkg = null
        }
        curScreenStart?.let { start ->
            if (tail > start) {
                outScreens += ScreenSession(
                    start = start,
                    end = tail,
                    endReason = EndReason.ONGOING,
                    ongoing = true
                )
            }
            curScreenStart = null
        }

        return SynthResult(outApps, outScreens)
    }

    private fun orderOf(kind: Int): Int = when (kind) {
        EventKind.APP_PAUSE -> 1
        EventKind.APP_STOP -> 2
        EventKind.SCREEN_OFF -> 3
        EventKind.SCREEN_ON -> 4
        EventKind.APP_RESUME -> 5
        EventKind.DEVICE_SHUTDOWN -> 6
        else -> 7
    }

    companion object {
        /**
         * 同包名 PAUSE→RESUMED 合并的时间上限。
         * 应用内 Activity 切换通常在数百毫秒内完成；超过 2 秒基本可以判定
         * 用户确实离开了（下了通知栏、切到桌面又回来），应当算作两段独立使用。
         */
        private const val MERGE_GAP_MS = 2_000L

        /**
         * 未闭合会话的最大延续时长。超过这个时间没有任何新事件，
         * 基本可以判定是采集中断而非真实使用。
         */
        private const val MAX_ONGOING_MS = 6 * 60 * 60 * 1000L
    }
}
