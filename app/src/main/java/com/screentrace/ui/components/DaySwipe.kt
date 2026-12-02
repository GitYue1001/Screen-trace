package com.screentrace.ui.components

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch

/** 手指实际横向移动超过屏宽的这么多才算一次翻页。 */
private const val SWIPE_THRESHOLD = 0.18f

/** 跟手位移的阻尼系数。1f 是完全跟手，会让整页平移露出背景。 */
private const val SWIPE_FOLLOW = 0.35f

/** 跟手位移的上限（占屏宽比例）。幅度小是故意的：整页平移太多像被拽飞了。 */
private const val DRAG_MAX = 0.1f

/**
 * 整页左右滑切换日期。[-1] 是前一天，[1] 是后一天。
 *
 * 竖直滚动由列表自己处理，方向判定不同，两者不会互抢。
 * 时间线和应用详情共用这一份：两处的手感必须一致，
 * 否则同一个手势在相邻页面表现不同会让人以为其中一页卡了。
 */
@Composable
fun Modifier.swipeDay(onShift: (Int) -> Unit): Modifier {
    var dragX by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    // 手势检测器只装一次；用最新引用，避免每次重组都重启 pointerInput
    val shift by rememberUpdatedState(onShift)

    return this
        .graphicsLayer { translationX = dragX }
        .pointerInput(Unit) {
            val w = size.width.toFloat()
            if (w <= 0f) return@pointerInput
            var raw = 0f

            fun settle() {
                scope.launch { animate(dragX, 0f) { v, _ -> dragX = v } }
            }

            detectHorizontalDragGestures(
                onDragStart = {
                    raw = 0f
                    dragX = 0f
                },
                onDragCancel = { settle() },
                onDragEnd = {
                    if (raw > w * SWIPE_THRESHOLD) shift(-1)
                    else if (raw < -w * SWIPE_THRESHOLD) shift(1)
                    settle()
                },
                onHorizontalDrag = { change, amount ->
                    change.consume()
                    raw += amount
                    dragX = (raw * SWIPE_FOLLOW).coerceIn(-w * DRAG_MAX, w * DRAG_MAX)
                }
            )
        }
}
