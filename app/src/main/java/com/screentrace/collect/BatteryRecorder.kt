package com.screentrace.collect

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.screentrace.data.BatterySample
import com.screentrace.data.DbLock
import com.screentrace.data.EventRepository
import com.screentrace.data.Prefs

/**
 * 电量采样器。
 *
 * 只在「亮灭屏切换」和「已有采集轮询」时读一次当前电量，**不注册常驻电池广播**：
 * 时间线需要的是解锁/锁屏边界电量及其差值，不需要电量变化曲线；
 * 常驻监听 ACTION_BATTERY_CHANGED 会在充电或使用期间被系统反复唤醒，违背近零待机功耗的取舍。
 *
 * 不申请任何电池权限：优先读取 ACTION_BATTERY_CHANGED 的 sticky 广播（与状态栏同源，
 * 模拟器上 `dumpsys battery set level` 也更新这里），取不到时回退 BatteryManager 的
 * BATTERY_PROPERTY_CAPACITY / isCharging。
 */
class BatteryRecorder(context: Context) {

    private val appContext = context.applicationContext
    private val repo = EventRepository(appContext)
    private val prefs = Prefs(appContext)

    /**
     * 读取当前电量与充电状态；系统未提供可用容量时返回 null。
     *
     * 优先读 `ACTION_BATTERY_CHANGED` 的 sticky 广播（与状态栏同源，模拟器上
     * `dumpsys battery set level` 也只更新这里）；sticky 取不到再用 BatteryManager 属性兜底。
     */
    fun snapshot(now: Long = System.currentTimeMillis()): BatterySample? {
        var level = -1
        var charging = false
        val sticky = runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        if (sticky != null) {
            val l = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (l >= 0 && scale > 0) level = (l * 100 / scale).coerceIn(0, 100)
            val status = sticky.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        }
        if (level !in 0..100) {
            val bm = appContext.getSystemService(BatteryManager::class.java)
            level = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            charging = bm?.isCharging ?: charging
        }
        if (level !in 0..100) return null
        return BatterySample(ts = now, level = level, charging = charging)
    }

    /**
     * 亮灭屏边界点：不受节流限制，且必须用广播到达时拍下的 [sample]（而不是协程调度后再读），
     * 否则边界时刻与电量会错开几百毫秒到几秒。
     */
    fun recordBoundary(sample: BatterySample): Boolean = DbLock.withLock {
        val ok = repo.insertBatterySample(sample)
        prefs.lastBatterySampleAt = sample.ts
        ok
    }

    /** 采集时顺带补点（5 分钟节流）：个别亮灭屏广播被拦截时仍给边界匹配留样本 */
    fun recordIfDue(now: Long = System.currentTimeMillis()): Boolean {
        if (now - prefs.lastBatterySampleAt < MIN_INTERVAL_MS) return false
        val sample = snapshot(now) ?: return false
        val ok = DbLock.withLock { repo.insertBatterySample(sample) }
        prefs.lastBatterySampleAt = now
        return ok
    }

    companion object {
        /** 补点最小间隔：远大于边界匹配容差（2 分钟），不会制造假边界样本 */
        const val MIN_INTERVAL_MS = 5 * 60_000L
    }
}
