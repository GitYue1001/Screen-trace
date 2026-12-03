package com.screentrace.domain

import com.screentrace.data.EndReason
import com.screentrace.data.EventKind
import com.screentrace.data.RawEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 合成器的回归断言。
 *
 * 每一条都对应一次真机踩过的坑，或者一条「防过度合并」的反向约束。
 * 只断言行为，不碰数据库和 Android API —— Synthesizer 是纯函数，所以这些用例跑在 JVM 上，
 * 不需要模拟器。改动合成规则前先跑这里，改完再跑一次。
 */
class SynthesizerTest {

    /** 固定时间基，避免用例依赖真实当前时间 */
    private val base = 1_700_000_000_000L

    private fun sec(n: Long) = n * 1000

    private fun ev(kind: Int, atMs: Long, pkg: String = "", cls: String = "") =
        RawEvent(kind = kind, ts = base + atMs, pkg = pkg, cls = cls)

    /**
     * tailTs 由用例显式给定，模拟「重算窗口的终点」。
     * 时钟也注入同一个值，保证收尾逻辑不受机器时间影响。
     */
    private fun synth(events: List<RawEvent>, tailMs: Long): SynthResult =
        Synthesizer { base + tailMs }.synth(events, base + tailMs)

    /**
     * 1. 同一页面内的短间隔 PAUSE/RESUME 是系统抖动（授权弹窗、系统打断），
     * 不能切成两条。间隔在 2 秒以内必须合并。
     */
    @Test
    fun shortBounceInSamePageKeepsOneSession() {
        val r = synth(
            listOf(
                ev(EventKind.APP_RESUME, sec(0), "com.a", "A"),
                ev(EventKind.APP_PAUSE, sec(60), "com.a", "A"),
                ev(EventKind.APP_RESUME, sec(60) + 900, "com.a", "A"),
            ),
            tailMs = sec(120)
        )

        assertEquals(1, r.appSessions.size)
        assertEquals(base, r.appSessions[0].start)
        assertTrue(r.appSessions[0].ongoing)
    }

    /**
     * 2. 应用内 Activity 跳转：即使中间隔了很久也属于同一次连续使用。
     * 这里刻意用 50 秒（远超 2 秒阈值），走的是「类名不同」这条判定，不是间隔判定。
     */
    @Test
    fun activityJumpInsideAppDoesNotSplitSession() {
        val r = synth(
            listOf(
                ev(EventKind.APP_RESUME, sec(0), "com.a", "A1"),
                ev(EventKind.APP_PAUSE, sec(10), "com.a", "A1"),
                ev(EventKind.APP_RESUME, sec(60), "com.a", "A2"),
            ),
            tailMs = sec(120)
        )

        assertEquals(1, r.appSessions.size)
        assertEquals(base, r.appSessions[0].start)
        // 前台已经换成 A2，会话的 cls 必须跟着走，否则随后 A1 的 STOP 会被当成当前页的 STOP
        assertEquals("A2", r.appSessions[0].cls)
    }

    /**
     * 3. 防过度合并：回到同一个页面、但离开了 110 秒，是「下拉通知栏 / 停在最近任务」，
     * 中间空档不能算进使用时长，必须拆成两段。
     */
    @Test
    fun returningToSamePageAfterLongGapSplitsSession() {
        val r = synth(
            listOf(
                ev(EventKind.APP_RESUME, sec(0), "com.a", "A"),
                ev(EventKind.APP_PAUSE, sec(10), "com.a", "A"),
                ev(EventKind.APP_RESUME, sec(120), "com.a", "A"),
            ),
            tailMs = sec(180)
        )

        assertEquals(2, r.appSessions.size)
        assertEquals(sec(10), r.appSessions[0].duration)
        assertEquals(base + sec(120), r.appSessions[1].start)
        assertEquals(EndReason.LEFT_APP, r.appSessions[0].endReason)
    }

    /**
     * 4. 旧 Activity 的 STOP 排在新 Activity 的 RESUMED 之后（PAUSE a1 → RESUME a2 → STOP a1）。
     * 拿这条 STOP 去结束会话，会把连续使用切成几百毫秒的碎片，所以它必须被识别为过期页面并忽略。
     */
    @Test
    fun lateStopFromOldActivityDoesNotCutNewSession() {
        val r = synth(
            listOf(
                ev(EventKind.APP_RESUME, sec(0), "com.a", "A1"),
                ev(EventKind.APP_PAUSE, sec(10), "com.a", "A1"),
                ev(EventKind.APP_RESUME, sec(10) + 400, "com.a", "A2"),
                ev(EventKind.APP_STOP, sec(10) + 700, "com.a", "A1"),
            ),
            tailMs = sec(60)
        )

        assertEquals(1, r.appSessions.size)
        assertEquals(base, r.appSessions[0].start)
        assertEquals(sec(60), r.appSessions[0].duration)
    }

    /**
     * 5. 锁屏流程里 ROM 会补发一条 launcher 的 RESUMED。屏幕已经灭了，
     * 这条必须丢弃，否则时间线上会出现一条永不闭合的「系统桌面 · 进行中」。
     */
    @Test
    fun resumeWhileScreenOffIsDropped() {
        val r = synth(
            listOf(
                ev(EventKind.SCREEN_ON, sec(0)),
                ev(EventKind.APP_RESUME, sec(1), "com.a", "A"),
                ev(EventKind.SCREEN_OFF, sec(60)),
                ev(EventKind.APP_RESUME, sec(60) + 300, "com.launcher", "Launcher"),
            ),
            tailMs = sec(120)
        )

        assertEquals(1, r.appSessions.size)
        assertEquals("com.a", r.appSessions[0].pkg)
        assertEquals(base + sec(60), r.appSessions[0].end)
        assertFalse(r.appSessions[0].ongoing)
    }

    /**
     * 6. 防过度拦截：重算窗口从半路起算、窗口内没有任何亮灭事件时，屏幕状态是「未知」。
     * 未知不能当成「灭屏」，否则正常的切应用会被整段丢弃。
     */
    @Test
    fun resumeWithUnknownScreenStateIsNotDropped() {
        val r = synth(
            listOf(ev(EventKind.APP_RESUME, sec(0), "com.a", "A")),
            tailMs = sec(30)
        )

        assertEquals(1, r.appSessions.size)
        assertEquals("com.a", r.appSessions[0].pkg)
    }

    /**
     * 7. 时钟回拨（NTP 校时、用户改时间）不能让会话出现负时长，也不能把回拨造成的空档算进使用时长。
     *
     * 钳制在排序之前按输入顺序做：这条 PAUSE 的时间戳落后于前面的 RESUMED，被钳到同样的 100s，
     * 排序后与 RESUMED 同刻进队，因「此刻还没有前台应用」被忽略。
     * 会话从真实的 RESUMED 起算，既不会负时长，也没有把 50–100s 这段空档算进去。
     *
     * 注意 EventRepository 的查询是 `ORDER BY ts ASC`，真实输入本来单调，
     * 这条钳制防的是调用方传入乱序或回拨的列表。
     */
    @Test
    fun clockRollbackNeverProducesNegativeDuration() {
        val r = synth(
            listOf(
                ev(EventKind.APP_RESUME, sec(100), "com.a", "A"),
                ev(EventKind.APP_PAUSE, sec(50), "com.a", "A"),
            ),
            tailMs = sec(200)
        )

        assertTrue(r.appSessions.all { it.duration >= 0 })
        assertEquals(1, r.appSessions.size)
        assertEquals(base + sec(100), r.appSessions[0].start)
    }

    /**
     * 8. 悬挂事件（进程被杀）收尾标记 ongoing，但不能无限延长：
     * 采集停了两天，未闭合会话最多只算 6 小时，宁可少记也不凭空造出几十小时的使用记录。
     */
    @Test
    fun danglingResumeIsCappedByMaxOngoing() {
        val r = synth(
            listOf(ev(EventKind.APP_RESUME, sec(0), "com.a", "A")),
            tailMs = sec(2 * 24 * 3600)
        )

        assertEquals(1, r.appSessions.size)
        assertTrue(r.appSessions[0].ongoing)
        assertEquals(6 * 60 * 60 * 1000L, r.appSessions[0].duration)
    }

    /**
     * 9. 切到别的应用时，上一段结束在「待定暂停点」而不是新应用 RESUMED 的时刻，
     * 中间那 300ms 的空档不能算进任何一个应用。
     */
    @Test
    fun appSwitchDoesNotSwallowTheGap() {
        val r = synth(
            listOf(
                ev(EventKind.APP_RESUME, sec(0), "com.a", "A"),
                ev(EventKind.APP_PAUSE, sec(10), "com.a", "A"),
                ev(EventKind.APP_RESUME, sec(10) + 300, "com.b", "B"),
            ),
            tailMs = sec(30)
        )

        assertEquals(2, r.appSessions.size)
        assertEquals(sec(10), r.appSessions[0].duration)
        assertEquals(base + sec(10) + 300, r.appSessions[1].start)
        assertEquals(EndReason.LEFT_APP, r.appSessions[0].endReason)
    }
}
