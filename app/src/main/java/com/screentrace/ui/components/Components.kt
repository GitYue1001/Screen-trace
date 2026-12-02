package com.screentrace.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import com.screentrace.util.AppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 应用图标。图标解析走 IO 线程，解析失败时降级为「首字母方块」，不留空白。 */
@Composable
fun AppIcon(
    pkg: String,
    label: String,
    size: Dp = 34.dp,
    modifier: Modifier = Modifier
) {
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, key1 = pkg) {
        value = withContext(Dispatchers.IO) { AppInfo.icon(pkg) }
    }
    val shape = RoundedCornerShape(size / 4.2f)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size)
            )
        } else {
            Text(
                text = label.take(1).uppercase(),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 24 小时点亮条。比饼图更直观：一眼看出「今天什么时候在用手机」。 */
@Composable
fun DayStrip(
    blocks: List<Pair<Float, Float>>,
    modifier: Modifier = Modifier,
    height: Dp = 26.dp
) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    val accent = MaterialTheme.colorScheme.primary
    val tick = MaterialTheme.colorScheme.outlineVariant

    Column(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
        ) {
            val r = size.height / 2f
            drawRoundRect(color = track, size = size, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r))

            // 每 6 小时一道刻度，帮助定位
            for (i in 1..3) {
                val x = size.width * (i / 4f)
                drawRect(
                    color = tick,
                    topLeft = Offset(x, size.height * 0.28f),
                    size = Size(1.5f, size.height * 0.44f)
                )
            }

            for ((a, b) in blocks) {
                val left = a.coerceIn(0f, 1f) * size.width
                val right = b.coerceIn(0f, 1f) * size.width
                if (right - left < 1.5f) continue
                drawRect(
                    color = accent.copy(alpha = 0.85f),
                    topLeft = Offset(left, 0f),
                    size = Size(right - left, size.height)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("0", "6", "12", "18", "24").forEach {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** 单项占比条：用于 Top 应用排行。 */
@Composable
fun RatioBar(
    ratio: Float,
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(ratio.coerceIn(0f, 1f))
                .height(height)
                .clip(RoundedCornerShape(height / 2))
                .background(color)
        )
    }
}

/** 24 小时柱状分布。 */
@Composable
fun HourlyBars(
    values: List<Long>,
    modifier: Modifier = Modifier
) {
    val max = (values.maxOrNull() ?: 0L).coerceAtLeast(1L)
    val accent = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.surfaceVariant

    Column(modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(84.dp)
        ) {
            val gap = 2.dp.toPx()
            val barWidth = (size.width - gap * 23) / 24f
            for (i in 0 until 24) {
                val v = values.getOrElse(i) { 0L }
                val h = (v.toFloat() / max) * size.height
                val x = i * (barWidth + gap)
                drawRoundRect(
                    color = muted,
                    topLeft = Offset(x, 0f),
                    size = Size(barWidth, size.height),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2, barWidth / 2)
                )
                if (h > 0f) {
                    drawRoundRect(
                        color = accent.copy(alpha = if (v == max) 1f else 0.55f),
                        topLeft = Offset(x, size.height - h),
                        size = Size(barWidth, h),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2, barWidth / 2)
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("0", "6", "12", "18", "23").forEach {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** 每日趋势柱状图。onSelectIndex 非空时柱体可点击（用于「点某天跳到那天」）。 */
@Composable
fun DailyBars(
    values: List<Long>,
    labels: List<String>,
    modifier: Modifier = Modifier,
    highlightLast: Boolean = true,
    onSelectIndex: ((Int) -> Unit)? = null
) {
    val max = (values.maxOrNull() ?: 0L).coerceAtLeast(1L)
    val accent = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.surfaceVariant
    // 先落到局部 val：Kotlin 对可空参数的智能转换不能跨 lambda 边界保证
    val select = onSelectIndex

    Column(modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp)
                .then(
                    if (select == null) {
                        Modifier
                    } else {
                        Modifier.pointerInput(values.size) {
                            detectTapGestures { offset ->
                                val n = values.size.coerceAtLeast(1)
                                val slotPx = size.width.toFloat() / n
                                if (slotPx > 0f) {
                                    val idx = (offset.x / slotPx).toInt().coerceIn(0, n - 1)
                                    select(idx)
                                }
                            }
                        }
                    }
                )
        ) {
            val n = values.size.coerceAtLeast(1)
            val slot = size.width / n
            val barWidth = (slot * 0.46f).coerceAtLeast(3f)
            for (i in 0 until n) {
                val v = values.getOrElse(i) { 0L }
                val h = (v.toFloat() / max) * size.height
                val x = slot * i + (slot - barWidth) / 2f
                drawRoundRect(
                    color = muted,
                    topLeft = Offset(x, 0f),
                    size = Size(barWidth, size.height),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2, barWidth / 2)
                )
                val isLast = highlightLast && i == n - 1
                if (h > 0f) {
                    drawRoundRect(
                        color = if (isLast) accent else accent.copy(alpha = 0.35f),
                        topLeft = Offset(x, size.height - h),
                        size = Size(barWidth, h),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2, barWidth / 2)
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            labels.forEach { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Clip
                )
            }
        }
    }
}

/** 小圆点状态指示 */
@Composable
fun StatusDot(color: Color, size: Dp = 7.dp) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(size / 2))
            .background(color)
    )
}
