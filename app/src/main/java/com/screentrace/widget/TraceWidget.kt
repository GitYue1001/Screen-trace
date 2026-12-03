package com.screentrace.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.os.Bundle
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.screentrace.MainActivity
import com.screentrace.R
import com.screentrace.data.WidgetRepo
import com.screentrace.data.WidgetSnapshot
import com.screentrace.util.Fmt

/**
 * 4×2 卡片（宽 4 格 × 高 2 格）。
 *
 * 用标准 AppWidget 而不是 OPPO 的 CardWidget SDK：后者需要授权码与商务审批，
 * 自用侧载包装不上；标准 AppWidget 至少能保证桌面可用，负一屏是否收录取决于系统。
 */
class TraceWidget4x2 : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) =
        WidgetRenderer.render4x2Async(context, ids)

    override fun onAppWidgetOptionsChanged(
        context: Context,
        mgr: AppWidgetManager,
        id: Int,
        newOptions: Bundle?
    ) = WidgetRenderer.render4x2Async(context, intArrayOf(id))
}

/** 2×2 卡片（宽 2 格 × 高 2 格）。 */
class TraceWidget2x2 : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) =
        WidgetRenderer.render2x2Async(context, ids)

    override fun onAppWidgetOptionsChanged(
        context: Context,
        mgr: AppWidgetManager,
        id: Int,
        newOptions: Bundle?
    ) = WidgetRenderer.render2x2Async(context, intArrayOf(id))
}

/**
 * 卡片渲染。
 *
 * 柱图不是用一堆 View 拼的，而是一次画成 Bitmap 塞进 ImageView：
 * RemoteViews 不允许自定义 View，用 24 个 View 拼柱子既慢又要逐条下发属性；
 * 画位图只有一次 IPC，且和首页柱图的视觉可以做到完全一致。
 *
 * 位图用直角矩形——ImageView 是 fitXY，位图与控件宽高比不一致时会被非等比拉伸，
 * 圆角在这种情况下会变成椭圆。直角矩形怎么拉都还是直角。
 */
object WidgetRenderer {

    private const val BARS_4X2_DP = 58f
    private const val BASE_WIDTH_4X2_DP = 218f
    private const val BARS_2X2_DP = 30f
    private const val BASE_WIDTH_2X2_DP = 124f

    private const val HOUR_MS = 3_600_000f

    fun render4x2Async(context: Context, ids: IntArray) =
        renderAsync(context, R.layout.widget_trace_4x2, BARS_4X2_DP, BASE_WIDTH_4X2_DP, ids)

    fun render2x2Async(context: Context, ids: IntArray) =
        renderAsync(context, R.layout.widget_trace_2x2, BARS_2X2_DP, BASE_WIDTH_2X2_DP, ids)

    /**
     * 供采集任务在写完新数据后调用。**同步执行**，因为 Worker 的 doWork 返回后进程可能很快进入空闲，
     * 再甩一个后台线程出去就不保证跑完了。Worker 本身已在后台线程，这里不需要再切。
     */
    fun updateAll(context: Context) {
        val app = context.applicationContext
        val mgr = AppWidgetManager.getInstance(app)
        val ids4 = mgr.getAppWidgetIds(ComponentName(app, TraceWidget4x2::class.java))
        if (ids4.isNotEmpty()) render(app, R.layout.widget_trace_4x2, BARS_4X2_DP, BASE_WIDTH_4X2_DP, ids4)
        val ids2 = mgr.getAppWidgetIds(ComponentName(app, TraceWidget2x2::class.java))
        if (ids2.isNotEmpty()) render(app, R.layout.widget_trace_2x2, BARS_2X2_DP, BASE_WIDTH_2X2_DP, ids2)
    }

    private fun renderAsync(
        context: Context,
        layoutId: Int,
        barsDp: Float,
        baseWidthDp: Float,
        ids: IntArray
    ) {
        if (ids.isEmpty()) return
        val app = context.applicationContext
        // 查库不能放主线程：onUpdate 是主线程回调，启动器会把主线程卡顿算成应用卡顿
        Thread({ render(app, layoutId, barsDp, baseWidthDp, ids) }, "screentrace-widget").start()
    }

    private fun render(
        app: Context,
        layoutId: Int,
        barsDp: Float,
        baseWidthDp: Float,
        ids: IntArray
    ) {
        try {
            val snapshot = WidgetRepo(app).today()
            val mgr = AppWidgetManager.getInstance(app)
            for (id in ids) {
                mgr.updateAppWidget(id, build(app, snapshot, layoutId, barsDp, baseWidthDp))
            }
        } catch (_: Throwable) {
            // 刷新失败就保留上一次的内容。卡片是只读展示，不值得为它弹错误或重试风暴
        }
    }

    private fun build(
        context: Context,
        snapshot: WidgetSnapshot,
        layoutId: Int,
        barsDp: Float,
        baseWidthDp: Float
    ): RemoteViews {
        val rv = RemoteViews(context.packageName, layoutId)
        val density = context.resources.displayMetrics.density
        val wPx = (baseWidthDp * density).toInt().coerceAtLeast(24)
        val hPx = (barsDp * density).toInt().coerceAtLeast(8)

        rv.setImageViewBitmap(
            R.id.widget_bars,
            barsBitmap(
                hourOn = snapshot.hourOn,
                widthPx = wPx,
                heightPx = hPx,
                density = density,
                bgColor = ContextCompat.getColor(context, R.color.widget_card_bg),
                barColor = ContextCompat.getColor(context, R.color.widget_bar),
                emptyColor = ContextCompat.getColor(context, R.color.widget_bar_empty),
                gridColor = ContextCompat.getColor(context, R.color.widget_grid)
            )
        )

        // 4×2 有刻度行和充足宽度，用完整文案；2×2 只有 110dp 宽，用紧凑文案
        val full = layoutId == R.layout.widget_trace_4x2
        rv.setTextViewText(
            R.id.widget_duration,
            if (full) cardDuration(snapshot.screenOnMs) else Fmt.durationCompact(snapshot.screenOnMs)
        )
        if (full) {
            rv.setTextViewText(R.id.widget_updated, "${Fmt.hm(snapshot.updatedAt)} 更新")
        }

        rv.setOnClickPendingIntent(R.id.widget_root, openApp(context))
        return rv
    }

    /**
     * 卡片上的时长文案，和列表页的 [Fmt.duration] 刻意分开：
     * 那个在不足 1 小时时会输出「51 分 2 秒」，放在卡片的大数字上很业余。
     * 卡片一律精确到分钟：满 1 小时给「x 小时 y 分」，不足 1 小时给「x 分」。
     */
    private fun cardDuration(ms: Long): String {
        val totalMin = ms / 60_000
        if (totalMin <= 0L) return "0 分"
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h > 0 && m > 0 -> "$h 小时 $m 分"
            h > 0 -> "$h 小时"
            else -> "$m 分"
        }
    }

    private fun openApp(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            REQ_OPEN,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun barsBitmap(
        hourOn: LongArray,
        widthPx: Int,
        heightPx: Int,
        density: Float,
        bgColor: Int,
        barColor: Int,
        emptyColor: Int,
        gridColor: Int
    ): Bitmap {
        val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.RGB_565)
        val canvas = Canvas(bmp)
        // RGB_565 没有 alpha 通道：不先铺底色的话，未绘制的像素全是 0 → 整块纯黑
        canvas.drawColor(bgColor)

        // 30 分钟位置一条虚线。纵轴只有小时刻度（下面那排 0/6/12/18/24），
        // 柱子多高没有参照，给一条中线才看得出「这根柱大概是半小时还是一小时」
        val grid = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
            color = gridColor
            pathEffect = DashPathEffect(floatArrayOf(4f * density, 5f * density), 0f)
        }
        canvas.drawLine(0f, heightPx / 2f, widthPx.toFloat(), heightPx / 2f, grid)

        val paint = Paint().apply {
            style = Paint.Style.FILL
            isAntiAlias = false
        }

        val slot = widthPx / 24f
        val barWidth = (slot * 0.62f).coerceAtLeast(1f)
        // 空小时留一道窄底座：区分「这小时没用」和「这小时不存在」，和首页柱图同一套语义
        val baseHeight = (heightPx * 0.08f).coerceAtLeast(1f)

        for (i in 0 until 24) {
            val on = hourOn.getOrElse(i) { 0L }.coerceIn(0L, 3_600_000L)
            val left = slot * i + (slot - barWidth) / 2f
            if (on <= 0L) {
                paint.color = emptyColor
                canvas.drawRect(left, heightPx - baseHeight, left + barWidth, heightPx.toFloat(), paint)
            } else {
                paint.color = barColor
                val barHeight = (on / HOUR_MS * heightPx).coerceAtLeast(baseHeight)
                canvas.drawRect(left, heightPx - barHeight, left + barWidth, heightPx.toFloat(), paint)
            }
        }
        return bmp
    }

    private const val ACTION_OPEN = "com.screentrace.action.OPEN_FROM_WIDGET"
    private const val REQ_OPEN = 1001
}
