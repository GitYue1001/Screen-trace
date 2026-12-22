package com.screentrace.collect

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.screentrace.data.EventRepository
import com.screentrace.data.Prefs
import com.screentrace.widget.WidgetRenderer
import java.util.concurrent.TimeUnit

/**
 * 周期补偿任务。
 *
 * 它是整个方案里「数据不丢」的最后一道保险：
 * 前台服务被 ROM 冻结、广播没收到、手机关机一整天，只要 WorkManager 还能跑，
 * 就会把这段时间的 UsageEvents 一次性补齐（最长受系统保留期限制）。
 *
 * 间隔取 30 分钟而不是系统允许的最小值 15 分钟：
 * - 前台服务负责实时性，熄屏期间的关键节点由屏幕广播即时处理，不需要靠它；
 * - 单次回填窗口长达 7 天，晚 15 分钟补齐对结果没有影响；
 * - 少一半的后台唤醒，就是实打实少一半待机耗电。
 * 每个唤醒本身只有几毫秒，但一天几十次的累积在待机上是可以测出来的。
 */
class CollectWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val prefs = Prefs(ctx)

        if (!prefs.collectingEnabled || !Permissions.hasUsageAccess(ctx)) {
            // 条件不满足属于正常状态，不重试，避免无意义的后台唤醒
            return Result.success()
        }

        return try {
            UsageCollector(ctx).ingest()
            pruneIfNeeded(ctx, prefs)
            // 卡片跟着补采一起刷新。没有添加卡片时这里只会查两次空 id 数组，开销为零
            WidgetRenderer.updateAll(ctx)
            Result.success()
        } catch (t: Throwable) {
            prefs.lastIngestError = t.message ?: t.javaClass.simpleName
            // 偶发失败（数据库忙、系统繁忙）交给退避重试
            if (runAttemptCount < 3) Result.retry() else Result.success()
        }
    }

    companion object {
        private const val PERIODIC_NAME = "screentrace-periodic-collect"
        private const val ONCE_NAME = "screentrace-once-collect"

        /**
         * 按「数据保留」设置清理过期记录。
         *
         * Worker 与前台服务都会调用：部分 ROM 会把周期任务冻结或大幅延后，
         * 只靠 Worker 的话保留期可能迟迟不生效，库文件就一路涨下去。
         */
        fun pruneIfNeeded(ctx: Context, prefs: Prefs) {
            val days = prefs.retentionDays
            if (days <= 0) return
            val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(days.toLong())
            EventRepository(ctx).pruneBefore(cutoff)
        }

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<CollectWorker>(30, TimeUnit.MINUTES)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_NAME)
        }

        /** 用户手动点「立即补采」时使用。 */
        fun runNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<CollectWorker>().build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(ONCE_NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
