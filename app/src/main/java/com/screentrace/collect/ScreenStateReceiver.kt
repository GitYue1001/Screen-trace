package com.screentrace.collect

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.screentrace.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 屏幕亮灭广播接收器。
 *
 * **它不写入任何事件。** 只做一件事：立刻触发一次增量采集。
 *
 * 原因：如果这里直接记一条「屏幕熄灭」事件，那么系统 UsageEvents 里那条
 * SCREEN_NON_INTERACTIVE 也会被采到，两条时间戳相差几十毫秒，
 * 会话合成时就会出现「熄灭→点亮」的假循环，时间线上多出一堆零长度记录。
 * 把广播当作「闹钟」而不是「数据源」，可以从根上避免这个问题。
 *
 * 另外，Android 12+ 禁止从这类后台广播启动前台服务，所以这里用 goAsync()
 * 在广播存活期内直接完成一次轻量入库，不起服务、不弹通知。
 */
class ScreenStateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        if (!Prefs(appContext).collectingEnabled) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                UsageCollector(appContext).ingest()
            } catch (_: Throwable) {
                // 广播里不能崩，静默失败；补偿交给 WorkManager
            } finally {
                runCatching { pending.finish() }
            }
        }
    }
}
