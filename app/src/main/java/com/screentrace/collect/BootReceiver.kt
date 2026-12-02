package com.screentrace.collect

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.screentrace.data.Prefs

/**
 * 开机 / 应用更新后恢复采集。
 *
 * BOOT_COMPLETED 属于前台服务的合法启动豁免场景，因此这里可以安全地拉起常驻服务。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val appContext = context.applicationContext
                val prefs = Prefs(appContext)
                if (prefs.collectingEnabled && Permissions.hasUsageAccess(appContext)) {
                    CollectorService.start(appContext)
                }
                CollectWorker.schedule(appContext)
            }
        }
    }
}
