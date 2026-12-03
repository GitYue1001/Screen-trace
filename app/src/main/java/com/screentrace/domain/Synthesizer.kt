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
 *    解法：PAUSE 只记一个「待定暂停点」，不立即闭合；等下一个事件到达再判定。
 *
 *    同包名重入有两种截然不同的含义，必须分开处理：
 *    - **Activity 变了** → 一定是应用内页面跳转，无条件延续同一会话；
 *    - **Activity 没变** → 回到了同一个页面，可能是系统抖动的假 PAUSE，
 *      也可能是下拉通知栏 / 停在最近任务后回来。用间隔区分：短间隔合并，长间隔拆开，
 *      否则中间的空档会被算进使用时长。
 *
 *    只看包名、不看 Activity 就会落到「要么切碎、要么虚高」的二选一里。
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
 *
 * 5. **熄屏之后还有 RESUMED**。锁屏流程里 ROM 常会顺手 resume 一下桌面
 *    （`SCREEN_NON_INTERACTIVE` 之后紧跟 launcher 的 `ACTIVITY_RESUMED`）。
 *    若照单全收，会凭空开出一条永不闭合的会话，界面上写着「系统桌面 · 进行中」，
 *    而屏幕其实早就灭了。解法：跟踪屏幕状态，灭屏期间的 RESUMED 一律丢弃。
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

        /**
         * 屏幕是否亮着。三态：
         * - `null`：重算窗口内还没出现过亮灭事件，**不知道**——此时不拦截，
         *   否则从半路起算的窗口会把正常的切应用误判成「熄屏期间的事件」；
         * - `true` / `false`：已知。
         */
        var screenOn: Boolean? = null

        // 「待定暂停点」：只记录，不立即闭合
        var pauseTs: Long? = null
        var pauseCls = ""

        // 时钟回拨保护：时间戳只增不减，逐条钳制到前一条之后。
        // 必须在排序之前做——按 ts 排完序，序列已经天然单调，回拨的那条也早被挪到
        // 它「看起来该在」的位置，再钳制等于钳制一条正常事件，什么都挡不住。
        var clampedLast = 0L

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
            pauseCls = ""
        }

        // 按输入顺序钳制，保留调用方给的顺序语义（回填时可能后插入更早的事件）
        val monotonic = rawEvents.map { e ->
            val ts = if (e.ts < clampedLast) clampedLast else e.ts
            clampedLast = ts
            if (ts == e.ts) e else e.copy(ts = ts)
        }

        // 同一毫秒内的多条事件需要确定顺序：先结束、再开始
        val sorted = monotonic.sortedWith(
            compareBy({ it.ts }, { orderOf(it.kind) })
        )

        // 收尾用的「最后一条事件时间」。取排序后的最大值，而不是输入的最后一条：
        // 输入若乱序，后者未必是最大。
        val maxTs = sorted.lastOrNull()?.ts ?: 0L

        for (e in sorted) {
            val ts = e.ts

            when (e.kind) {
                EventKind.SCREEN_ON -> {
                    flushScreen(ts, EndReason.UNKNOWN)
                    val pending = pauseTs
                    if (pending != null) {
                        flushApp(pending, EndReason.LEFT_APP)
                        clearPending()
                    } else if (curPkg != null) {
                        // 兜底：熄屏事件丢了，会话跨着一次熄屏还没收尾。
                        // 不能让它接着算——那段时间屏幕是黑的。
                        flushApp(ts, EndReason.UNKNOWN)
                    }
                    screenOn = true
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
                    screenOn = false
                }

                EventKind.APP_RESUME -> {
                    if (e.pkg.isEmpty()) continue
                    // 屏幕黑着时不存在「前台应用」。这条 RESUMED 是 ROM 在锁屏流程里
                    // 顺手 resume 了一下桌面之类的产物（实测 ColorOS 就会这样：
                    // SCREEN_NON_INTERACTIVE 之后紧跟一条 launcher 的 ACTIVITY_RESUMED）。
                    // 若照单全收，就会凭空开出一条永不闭合的会话，时间线上写着
                    // 「系统桌面 · 进行中」，而屏幕其实早就灭了。
                    if (screenOn == false) continue
                    val pending = pauseTs
                    if (curPkg == e.pkg) {
                        if (pending != null &&
                            ts - pending > MERGE_GAP_MS &&
                            !isInAppNavigation(pauseCls, e.cls)
                        ) {
                            // 回到的是同一个页面，且离开较久（下拉通知栏、停在最近任务）：
                            // 中间的空档不能算进使用时长，拆成两段。
                            flushApp(pending, EndReason.LEFT_APP)
                            clearPending()
                            curPkg = e.pkg
                            curCls = e.cls
                            curStart = ts
                        } else {
                            // 应用内 Activity 跳转（cls 变了）→ 无论间隔多久都延续同一会话；
                            // cls 未变但间隔极短 → 系统抖动的假 PAUSE，同样合并。
                            // 前台已经换成新 Activity，curCls 必须跟着走：否则接下来旧 Activity
                            // 的 STOP 会被误判成「当前页面的 STOP」，会话照样被切断。
                            if (e.cls.isNotEmpty()) curCls = e.cls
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
                        pauseCls = e.cls
                    }
                }

                EventKind.APP_STOP -> {
                    if (e.pkg.isEmpty()) continue
                    if (curPkg == e.pkg) {
                        // 应用内 Activity 跳转时，旧 Activity 的 STOPPED 常常排在新 Activity
                        // 已经 RESUMED 之后（PAUSE a1 → RESUME a2 → STOP a1）。此时前台已经是
                        // 另一个 Activity，拿这条 STOP 去结束会话，会把一次连续使用切成两条
                        // 几百毫秒的碎片——实测 60 秒的使用只剩 0.6 秒。
                        // 只有当 STOP 的页面就是当前前台页面时，才认为应用真的结束了。
                        val staleActivity =
                            e.cls.isNotEmpty() && curCls.isNotEmpty() && e.cls != curCls
                        if (!staleActivity) {
                            val endTs = pauseTs ?: ts
                            flushApp(endTs, EndReason.LEFT_APP)
                            clearPending()
                        }
                    }
                }

                EventKind.DEVICE_SHUTDOWN, EventKind.DEVICE_STARTUP -> {
                    val endTs = pauseTs ?: ts
                    flushApp(endTs, EndReason.SHUTDOWN)
                    flushScreen(ts, EndReason.SHUTDOWN)
                    clearPending()
                    // 关机后必定是灭屏；开机后状态未知，交给随后的 SCREEN_ON 判定
                    screenOn = if (e.kind == EventKind.DEVICE_SHUTDOWN) false else null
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
        val tail = minOf(maxOf(tailTs, maxTs), maxTs + MAX_ONGOING_MS)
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

    /**
     * 同包名重入时，判断是否属于应用内 Activity 跳转。
     *
     * 两端都拿到类名才能判定；任一为空时退回间隔判定，
     * 避免把「拿不到 className 的普通重入」误当成跳转。
     */
    private fun isInAppNavigation(pausedCls: String, resumedCls: String): Boolean =
        pausedCls.isNotEmpty() && resumedCls.isNotEmpty() && pausedCls != resumedCls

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
         * 同包名 PAUSE→RESUMED 且 **Activity 未变** 时，允许合并的时间上限。
         *
         * 这种情况下用户回到了同一个页面，只有两种可能：
         * - 极短的 PAUSE/RESUME 抖动（系统打断、授权弹窗），应当合并；
         * - 真的离开过（下拉通知栏、停在最近任务），不能合并，否则空档被算进使用时长。
         *
         * 2 秒是区分两者的经验值。注意这条阈值**不适用于应用内 Activity 跳转**——
         * 那种情况由 [isInAppNavigation] 判定，无论间隔多久都合并。
         */
        private const val MERGE_GAP_MS = 2_000L

        /**
         * 未闭合会话的最大延续时长。超过这个时间没有任何新事件，
         * 基本可以判定是采集中断而非真实使用。
         */
        private const val MAX_ONGOING_MS = 6 * 60 * 60 * 1000L
    }
}
