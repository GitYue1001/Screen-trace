package com.screentrace.collect

import android.content.Context
import android.content.Intent
import com.screentrace.data.BatteryKind
import com.screentrace.data.EventRepository
import com.screentrace.data.Prefs

/** 亮灭屏广播的统一处理：先记电量快照，再触发一次增量采集。 */
object ScreenEventRecorder {

    suspend fun handle(context: Context, action: String?) {
        val appContext = context.applicationContext
        if (!Prefs(appContext).collectingEnabled) return

        val batteryKind = when (action) {
            Intent.ACTION_SCREEN_ON -> BatteryKind.SCREEN_ON
            Intent.ACTION_SCREEN_OFF -> BatteryKind.SCREEN_OFF
            else -> 0
        }
        if (batteryKind != 0) {
            val ts = System.currentTimeMillis()
            val level = BatteryLevel.read(appContext)
            if (level != null) {
                runCatching {
                    if (EventRepository(appContext).insertBatterySample(ts, level, batteryKind)) {
                        IngestBus.notifyBattery()
                    }
                }
            }
        }
        UsageCollector(appContext).ingest()
    }
}
