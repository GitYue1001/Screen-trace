package com.screentrace

import android.app.Application
import com.screentrace.collect.CollectWorker
import com.screentrace.util.AppInfo

class ScreenTraceApp : Application() {

    override fun onCreate() {
        super.onCreate()
        AppInfo.init(this)
        // 周期补偿任务尽早注册：即使本次进程只是被广播临时拉起，也能在 30 分钟内对齐数据
        CollectWorker.schedule(this)
    }
}
