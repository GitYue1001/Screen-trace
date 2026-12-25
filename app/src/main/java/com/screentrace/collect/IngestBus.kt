package com.screentrace.collect

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * 「有新事件写进库了」的进程内信号。
 *
 * 采集服务与界面在同一个进程里，所以不需要跨进程广播（还要处理 Android 14 的注册约束）；
 * 也不需要在界面里定时轮询——没有新数据时的刷新纯属空转。
 * 只有真的写入了事件才通知，界面收到后按自己的生命周期决定要不要重新查询。
 */
object IngestBus {

    private val _inserted = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    /** 采集写入新事件后发射。没有订阅者时直接丢弃，不留积压。 */
    val inserted = _inserted.asSharedFlow()

    fun notifyInserted() {
        _inserted.tryEmit(Unit)
    }

    /**
     * 护眼休息结束时发射：没有新事件入库，但界面上的「今天已完成」「本轮累计」
     * 都变了，同样需要重查。复用同一条「数据变了」信号，订阅方无需区分。
     */
    fun notifyRest() {
        _inserted.tryEmit(Unit)
    }

    /** 只写入了电量快照、没有新使用事件时，也需要让时间线重新查询。 */
    fun notifyBattery() {
        _inserted.tryEmit(Unit)
    }
}
