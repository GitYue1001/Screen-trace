package com.screentrace.collect

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.screentrace.MainActivity
import com.screentrace.R
import com.screentrace.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 常驻采集服务。
 *
 * 定位：**只为「实时性」，不为「完整性」。**
 * 服务被系统杀掉或用户手动停止，数据也不会丢——[CollectWorker] 会周期性补偿。
 * 反过来，即使服务活着，也只是在反复调用 [UsageCollector.ingest]，
 * 数据来源始终是系统 UsageEvents，而不是本进程自己记的时间。
 *
 * 轮询间隔是自适应的：
 * - **亮屏 20 秒**。此时用户在频繁切换应用，时间线需要接近实时。
 * - **熄屏 5 分钟**。熄屏期间唯一会产生的系统事件就是「熄屏」本身，
 *   而它已经被 [ScreenStateReceiver] 的广播即时处理，高频轮询没有任何收益。
 *
 * 更关键的一点：这个循环**不会主动唤醒设备**。
 * 前台服务不等于 WakeLock——它只是提高进程优先级，不阻止 CPU 休眠。
 * `delay()` 依赖消息队列，设备挂起后计时器不会到点触发，只在别的原因唤醒设备时顺手跑一次。
 * 因此待机功耗几乎为零，这也正是这个方案没有用 AlarmManager 或 WakeLock 的原因。
 */
class CollectorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loopJob: Job? = null
    private var lastPruneAt = 0L
    private lateinit var prefs: Prefs
    private lateinit var collector: UsageCollector
    private lateinit var restReminder: RestReminder

    /**
     * 亮灭屏边界电量采样。
     *
     * SCREEN_ON / SCREEN_OFF 不会送达 manifest 声明的接收器（实测 API 37 上 ScreenStateReceiver
     * 收不到，仅有轮询采集），所以必须由常驻的前台服务在运行时注册才能拿到解锁/锁屏时刻；
     * 电量在 onReceive 里同步拍下，再切到 IO 落库，避免数据库写入拖慢广播回调。
     */
    private val boundaryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF, Intent.ACTION_USER_PRESENT -> {
                    val sample = runCatching { BatteryRecorder(context).snapshot() }.getOrNull() ?: return
                    scope.launch(Dispatchers.IO) {
                        runCatching { BatteryRecorder(context).recordBoundary(sample) }
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        collector = UsageCollector(this)
        restReminder = RestReminder(this)
        createChannel()
        registerBoundaryReceiver()
    }

    private fun registerBoundaryReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(boundaryReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(boundaryReceiver, filter)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat()
        if (loopJob?.isActive != true) {
            loopJob = scope.launch { pollingLoop() }
        }
        return START_STICKY
    }

    private suspend fun pollingLoop() {
        while (scope.isActive) {
            // 亮屏 20 秒（用户在切换应用，时间线需要实时性），
            // 熄屏退避到 5 分钟——熄屏期间唯一会发生的系统事件就是「熄屏」本身，
            // 而它已经被 ScreenStateReceiver 的广播即时处理了，高频轮询没有收益。
            var nextDelay = if (isInteractive()) POLL_SCREEN_ON_MS else POLL_SCREEN_OFF_MS
            try {
                if (prefs.collectingEnabled && Permissions.hasUsageAccess(this)) {
                    val now = System.currentTimeMillis()
                    val untilThreshold = withContext(Dispatchers.IO) {
                        collector.ingest()
                        val threshold = restReminder.evaluate(now)
                        // 保留期清理每小时兜底一次：周期 Worker 在部分 ROM 上会被冻结/延后，
                        // 前台服务活着时顺手清掉过期记录，避免数据库只涨不降
                        if (now - lastPruneAt >= PRUNE_INTERVAL_MS) {
                            lastPruneAt = now
                            CollectWorker.pruneIfNeeded(this@CollectorService, prefs)
                        }
                        threshold
                    }
                    // 快到阈值时提前醒来：把「达到阈值就弹出」的误差从 20 秒压到 1 秒内
                    if (untilThreshold < nextDelay) {
                        nextDelay = untilThreshold.coerceAtLeast(POLL_MIN_MS)
                    }
                }
            } catch (_: Throwable) {
                // 单次失败不影响循环，错误已记录到 Prefs，交由 UI 展示
            }

            delay(nextDelay)
        }
    }

    private fun isInteractive(): Boolean {
        val pm = getSystemService(PowerManager::class.java) ?: return true
        return pm.isInteractive
    }

    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(getString(R.string.collector_notify_title))
            .setContentText(getString(R.string.collector_notify_text))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
            .build()
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.collector_channel_name),
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = getString(R.string.collector_channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
        }
        nm.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(boundaryReceiver) }
        restReminder.release()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "collector"
        private const val NOTIFICATION_ID = 1001

        /** 亮屏时的轮询间隔：保证新记录 20 秒内出现在时间线上 */
        private const val POLL_SCREEN_ON_MS = 20_000L

        /** 熄屏后的轮询间隔：主要是兜底，正常情况由广播和 WorkManager 覆盖 */
        private const val POLL_SCREEN_OFF_MS = 5 * 60_000L

        /** 临近提醒阈值时的最小轮询间隔：再短就没有收益，只是空转 */
        private const val POLL_MIN_MS = 1_000L

        /** 前台服务兜底清理过期数据的间隔 */
        private const val PRUNE_INTERVAL_MS = 60 * 60_000L

        fun start(context: Context) {
            val intent = Intent(context, CollectorService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, CollectorService::class.java)) }
        }
    }
}
