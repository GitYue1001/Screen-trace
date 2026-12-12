package com.screentrace.collect

import android.content.Context
import android.os.PowerManager
import com.screentrace.data.EventRepository
import com.screentrace.data.Prefs
import com.screentrace.domain.RestAccumulator

/**
 * 连续用眼提醒。
 *
 * 不自己维护计时器：每次采集结束后从 `t_screen` 重新折叠一次累计时长。
 * 这样服务被杀、重启、时钟跳变之后都能重新推导，不会像内存计时器那样越漂越远。
 *
 * 只在 [CollectorService] 的轮询线程里调用，天然串行，不存在并发触发。
 */
class RestReminder(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = Prefs(appContext)
    private val repo = EventRepository(appContext)
    private val overlay = RestOverlay(appContext)

    /**
     * 每次采集后调用一次。
     *
     * @return 距离阈值还剩多少毫秒，调用方据此把下一次轮询提前到触发点；
     *         不适用（未开启 / 缺权限 / 遮罩已在显示 / 熄屏）时返回 [Long.MAX_VALUE]。
     */
    fun evaluate(now: Long): Long {
        if (!prefs.restEnabled || !prefs.collectingEnabled) return NO_HINT
        if (!Permissions.hasOverlayPermission(appContext)) return NO_HINT

        if (overlay.isShowing) {
            // 遮罩期间不计入用眼。熄屏**不**关闭遮罩：倒计时按墙钟继续走，
            // 亮屏时没到点就继续显示，已过点则由 RestOverlay 立刻关闭并回调完成。
            return NO_HINT
        }
        if (!isInteractive()) return NO_HINT

        var resetAt = prefs.restResetAt
        if (resetAt <= 0L || resetAt > now) {
            // 首次开启（或时钟回退）没有锚点，从现在开始算，不追溯今天早些时候的用眼
            prefs.restResetAt = now
            return NO_HINT
        }

        val thresholdMs = prefs.restThresholdMinutes * 60_000L
        val restMs = prefs.restRestSeconds * 1_000L
        val used = RestAccumulator.accumulate(
            sessions = repo.screenSessions(resetAt - RestAccumulator.SESSION_LOOKBACK_MS, now + 1),
            now = now,
            restMs = restMs,
            resetAt = resetAt
        )

        if (used >= thresholdMs) {
            overlay.show(restMs, prefs.restCountToday, prefs.restSkipToday) { completed ->
                finish(System.currentTimeMillis(), completed)
            }
            return NO_HINT
        }
        return thresholdMs - used
    }

    /** 服务销毁时把遮罩一起撤掉，避免留下无主窗口。 */
    fun release() = overlay.hide()

    private fun finish(now: Long, completed: Boolean) {
        overlay.hide()
        // 触发后归零：下一轮从这次休息结束起重新累计
        prefs.restResetAt = now
        if (completed) prefs.bumpRestCount() else prefs.bumpRestSkip()
        // 计数与累计起点都变了，让前台重查一次（护眼页的进度与次数要跟着刷新）
        IngestBus.notifyRest()
    }

    private fun isInteractive(): Boolean =
        appContext.getSystemService(PowerManager::class.java)?.isInteractive ?: true

    private companion object {
        const val NO_HINT = Long.MAX_VALUE
    }
}
