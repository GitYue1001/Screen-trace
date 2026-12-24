package com.screentrace.collect

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import com.screentrace.data.DbLock
import com.screentrace.data.EventKind
import com.screentrace.data.EventRepository
import com.screentrace.data.IngestResult
import com.screentrace.data.Prefs
import com.screentrace.data.RawEvent
import com.screentrace.data.Source
import com.screentrace.util.AppInfo
import java.util.concurrent.TimeUnit

/**
 * 采集器：把系统 UsageEvents 增量拉取到本地库。
 *
 * ## 为什么以 UsageStatsManager 为唯一真相源
 *
 * 采集有三条触发路径（前台服务轮询、屏幕亮灭广播、WorkManager 周期补偿），
 * 但它们**都不直接产生事件**，而是统一调用 [ingest] 去拉取系统记录。
 *
 * 这样做的好处：
 * - 广播只用于「立刻来一次」，不写入自己的时间戳，避免与系统事件产生毫秒级重复，
 *   否则同一次亮屏会被记成两条会话。
 * - 前台服务被杀、广播没收到、进程被冻结，都不会丢数据。只要系统还留着 UsageEvents，
 *   下一次任何一条路径触发时都能补齐。
 * - 每条事件的唯一索引（kind, ts, pkg, cls）保证反复回填不会重复写。
 *
 * ## 已知的固有边界
 *
 * 系统对 UsageEvents 的保留期是有限的（通常几天到数周，视 ROM 而定）。
 * 所以「最长可回填窗口」被定为 [MAX_BACKFILL_MS]，超过这个时长的空白无法补救，
 * UI 上会以「数据缺口」的形式如实标注，而不是假装那天没有使用手机。
 */
class UsageCollector(context: Context) {

    private val appContext = context.applicationContext
    private val repo = EventRepository(appContext)
    private val prefs = Prefs(appContext)
    private val battery = BatteryRecorder(appContext)

    /**
     * 采集入口。整段（读游标 → 写事件 → 重算会话）都在 [DbLock] 内完成。
     *
     * 这里刻意不用 `@Synchronized`：那是**实例级**锁，而四条触发路径各自 new 一个
     * UsageCollector（服务、广播、Worker、设置页），跨实例时完全挡不住。
     * 详见 [DbLock] 的注释。
     */
    fun ingest(): IngestResult = DbLock.withLock { ingestExclusive() }

    private fun ingestExclusive(): IngestResult {
        val started = System.currentTimeMillis()

        if (!Permissions.hasUsageAccess(appContext)) {
            return IngestResult.fail("未授予「使用情况访问」权限")
        }

        val usm = appContext.getSystemService(UsageStatsManager::class.java)
            ?: return IngestResult.fail("系统未提供 UsageStatsManager")

        val now = System.currentTimeMillis()
        val lastEventTs = repo.maxEventTs()

        // 与上次已有数据重叠 [OVERLAP_MS]，避免边界事件落在两次查询之间被漏掉；
        // 重复部分由唯一索引吸收。
        val from = if (lastEventTs <= 0L) {
            now - MAX_BACKFILL_MS
        } else {
            maxOf(lastEventTs - OVERLAP_MS, now - MAX_BACKFILL_MS)
        }

        val fetched = try {
            readEvents(usm, from, now)
        } catch (t: Throwable) {
            // 权限被系统回收时会抛 SecurityException，这里不能崩，要让 UI 能提示
            prefs.lastIngestError = t.message ?: t.javaClass.simpleName
            return IngestResult.fail("读取系统使用记录失败：${t.javaClass.simpleName}")
        }

        val inserted = repo.insertEvents(fetched, Source.USAGE_STATS)

        if (inserted > 0) {
            repo.rebuildSessions()
            AppInfo.syncLabels(repo, fetched.map { it.pkg })
            // 通知界面：有新数据了。放在会话重算之后，否则界面可能读到还没更新的会话表。
            IngestBus.notifyInserted()
        }

        // 顺带补一个电量采样（内部 5 分钟节流）：个别亮灭屏广播被系统拦截时，
        // 仍能在边界附近留下样本；失败不影响采集结果。
        runCatching { battery.recordIfDue() }

        val elapsed = System.currentTimeMillis() - started

        // 采集状态的回写要节流。
        // SharedPreferences 的每次提交都会把整个 XML 重写一遍并触发 fsync，
        // 若每 20 秒无脑写三个字段，一天就是上万次刷盘——纯属浪费电量。
        // 这里只在「确实采到了新数据」或「距上次回写超过 1 分钟」时才落盘。
        val finishedAt = System.currentTimeMillis()
        if (inserted > 0 || finishedAt - prefs.lastIngestAt >= PERSIST_MIN_INTERVAL_MS) {
            prefs.lastIngestAt = finishedAt
            prefs.lastIngestInserted = inserted
        }
        if (prefs.lastIngestError != null) {
            prefs.lastIngestError = null
        }

        return IngestResult(
            ok = true,
            reason = if (inserted > 0) "新增 $inserted 条事件" else "无新事件",
            insertedEvents = inserted,
            fromTs = from,
            toTs = now,
            elapsedMs = elapsed
        )
    }

    private fun readEvents(usm: UsageStatsManager, from: Long, to: Long): List<RawEvent> {
        val out = ArrayList<RawEvent>(128)
        val cursor = usm.queryEvents(from, to) ?: return out
        val event = UsageEvents.Event()
        while (cursor.hasNextEvent()) {
            cursor.getNextEvent(event)
            val kind = mapKind(event.eventType) ?: continue
            // 本应用的事件同样入库，不在这里过滤。
            // 曾经这里以「不污染统计」为由丢掉自己的事件，但事件不只是产生会话，还负责
            // 给上一段会话收尾：丢掉屏迹自己的 RESUMED/PAUSED，前一个应用（桌面）的会话
            // 就没人截断，会把「用户在屏迹里待的几小时」整段算到桌面头上。
            val pkg = event.packageName.orEmpty()
            out += RawEvent(
                kind = kind,
                ts = event.timeStamp,
                pkg = pkg,
                cls = event.className.orEmpty()
            )
        }
        return out
    }

    /**
     * 系统事件码 → 归一化事件类型。
     *
     * 刻意使用整型字面量而不是 `UsageEvents.Event.ACTIVITY_RESUMED` 之类的常量：
     * 这些值的定义在所有 API 级别上保持一致（RESUMED=1、PAUSED=2、STOPPED=23、
     * SCREEN_INTERACTIVE=15、SCREEN_NON_INTERACTIVE=16、DEVICE_SHUTDOWN=26、
     * DEVICE_STARTUP=27），用字面量可以避免 minSdk 26 上引用 API 29 常量导致的
     * Lint 告警和运行时找不到字段的风险。
     */
    private fun mapKind(eventType: Int): Int? = when (eventType) {
        1 -> EventKind.APP_RESUME          // ACTIVITY_RESUMED / MOVED_TO_FOREGROUND
        2 -> EventKind.APP_PAUSE           // ACTIVITY_PAUSED / MOVED_TO_BACKGROUND
        23 -> EventKind.APP_STOP           // ACTIVITY_STOPPED (API 29+)
        15 -> EventKind.SCREEN_ON          // SCREEN_INTERACTIVE
        16 -> EventKind.SCREEN_OFF         // SCREEN_NON_INTERACTIVE
        26 -> EventKind.DEVICE_SHUTDOWN    // DEVICE_SHUTDOWN
        27 -> EventKind.DEVICE_STARTUP     // DEVICE_STARTUP
        else -> null
    }

    companion object {
        /** 与上次数据的重叠窗口，防止边界事件漏采 */
        private val OVERLAP_MS = TimeUnit.MINUTES.toMillis(2)

        /** 采集状态回写的最小间隔，避免每个轮询周期都刷盘 */
        private const val PERSIST_MIN_INTERVAL_MS = 60_000L

        /** 单次最大回填窗口。超过系统保留期的数据无法获取。 */
        val MAX_BACKFILL_MS = TimeUnit.DAYS.toMillis(7)
    }
}
