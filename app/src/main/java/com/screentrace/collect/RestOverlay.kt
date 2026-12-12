package com.screentrace.collect

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.min

/**
 * 全屏休息遮罩。
 *
 * 用 `TYPE_APPLICATION_OVERLAY` 挂在 WindowManager 上，而不是起一个 Activity：
 * 遮罩要盖住**别的应用**，Activity 做不到；而且它属于采集服务的一部分，
 * 服务被销毁时遮罩跟着消失，不会留下一个无主的窗口。
 *
 * 只有两种方式能让它消失：倒计时走完，或点「跳过这次」。
 * 窗口不 focusable、整屏可点击但什么都不做，返回键/点击空白/滑动手势都碰不到它。
 *
 * 倒计时按**墙钟截止时间**算，而不是 `CountDownTimer`：后者基于 uptime，设备进入
 * 深度睡眠后会停走，熄屏三分钟再亮屏还能看到「剩 15 秒」。用 `deadline - now` 计算，
 * 深睡期间 tick 同样会停，但唤醒后的第一帧就会按真实时间校正——没到点显示正确剩余，
 * 已过点立刻关闭。熄屏本身不关闭遮罩（由 RestReminder 决定），窗口会一直挂着。
 */
class RestOverlay(private val context: Context) {

    private val handler = Handler(Looper.getMainLooper())
    private var window: View? = null
    private var manager: WindowManager? = null
    private var ticker: Runnable? = null
    private var onDone: ((Boolean) -> Unit)? = null

    /** 从任意线程读取：写入口都在主线程，用 @Volatile 保证可见性 */
    @Volatile
    var isShowing = false
        private set

    /**
     * @param countToday 今日已完成的休息次数，仅用于文案
     * @param countSkipped 今日已跳过的次数，仅用于文案
     * @param onDone 遮罩消失后回调，`true` = 倒计时走完（算一次休息），`false` = 被跳过
     */
    fun show(
        durationMs: Long,
        countToday: Int,
        countSkipped: Int,
        onDone: (Boolean) -> Unit
    ) {
        val total = durationMs.coerceAtLeast(1_000L)
        handler.post {
            if (window != null) return@post
            val wm = context.getSystemService(WindowManager::class.java) ?: return@post
            val dark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val content = buildContent(dark, countToday, countSkipped) {
                dismiss(completed = false)
            }

            val params = WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.OPAQUE
            )
            // 加不上窗口通常意味着悬浮窗权限刚被系统收回；不弹任何东西，也不重试
            if (runCatching { wm.addView(content.root, params) }.isFailure) return@post

            this.manager = wm
            this.window = content.root
            this.onDone = onDone
            isShowing = true

            // 首帧先把满圈和完整秒数画出来，避免窗口挂上后闪一下 0
            content.ring.secondsLeft = ((total + 999) / 1000).toInt()
            content.ring.progress = 1f

            val deadline = System.currentTimeMillis() + total
            val tick = object : Runnable {
                override fun run() {
                    val left = deadline - System.currentTimeMillis()
                    if (left <= 0L) {
                        dismiss(completed = true)
                        return
                    }
                    content.ring.progress = left.toFloat() / total
                    content.ring.secondsLeft = ((left + 999) / 1000).toInt()
                    content.ring.invalidate()
                    handler.postDelayed(this, TICK_MS)
                }
            }
            ticker = tick
            handler.post(tick)
        }
    }

    /** 只移除窗口，不触发回调。服务销毁、预览替换时用。 */
    fun hide() {
        handler.post { removeWindow() }
    }

    private fun dismiss(completed: Boolean) {
        handler.post {
            val callback = onDone
            val existed = window != null
            onDone = null
            removeWindow()
            if (existed) callback?.invoke(completed)
        }
    }

    private fun removeWindow() {
        ticker?.let { handler.removeCallbacks(it) }
        ticker = null
        window?.let { v -> runCatching { manager?.removeView(v) } }
        window = null
        manager = null
        isShowing = false
    }

    // ------------------------------------------------------------------ 视图

    private class Content(
        val root: FrameLayout,
        val ring: RestRingView,
        val ringWrap: FrameLayout,
        val content: LinearLayout,
        val textCol: LinearLayout,
        val skipWrap: FrameLayout,
        val title: TextView,
        val desc: TextView,
        val count: TextView,
        val skip: TextView
    ) {
        /** 当前按横屏还是竖屏排布，用来判断旋转后是否真的需要重排 */
        var landscape = false
    }

    private fun buildContent(
        dark: Boolean,
        countToday: Int,
        countSkipped: Int,
        onSkip: () -> Unit
    ): Content {
        val bg = if (dark) 0xFF0F1115.toInt() else 0xFFFAFAF8.toInt()
        val fg = if (dark) 0xFFE9EBF0.toInt() else 0xFF15181E.toInt()
        val sub = if (dark) 0xFF9AA2B0.toInt() else 0xFF5C6472.toInt()
        val accent = if (dark) 0xFF5FD6C6.toInt() else 0xFF0E9F8E.toInt()
        val track = if (dark) 0xFF23272F.toInt() else 0xFFE4E7EC.toInt()
        val line = if (dark) 0xFF343A45.toInt() else 0xFFD8DCE2.toInt()

        val root = FrameLayout(context).apply {
            setBackgroundColor(bg)
            // 整屏吃掉触摸：点哪里都不会穿透到下面那个应用，也不会关掉遮罩
            isClickable = true
        }

        val ring = RestRingView(context).apply {
            accentColor = accent
            trackColor = track
            numberColor = fg
            unitColor = sub
        }
        // 环是固定正方形，横屏时要在一列宽度里居中，所以套一层 FrameLayout 托着
        val ringWrap = FrameLayout(context).apply {
            addView(ring, FrameLayout.LayoutParams(dp(216), dp(216)).apply { gravity = Gravity.CENTER })
        }

        val title = label("请眺望远方", 21f, fg, bold = true)
        val desc = label("让眼睛放松一下\n看向 6 米以外的地方", 14f, sub).apply {
            gravity = Gravity.CENTER
            setLineSpacing(dp(6).toFloat(), 1f)
        }
        val count = label(todaySummary(countToday, countSkipped), 12f, sub)

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        textCol.addView(title, wrapContent())
        textCol.addView(desc, wrapContent())
        textCol.addView(count, wrapContent())

        // 环、文字组、跳过按钮的排列方向与列宽随屏幕方向切换，见 applyLayout()
        val skipWrap = FrameLayout(context)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        // 三块的顺序固定：倒数 / 文案 / 跳过
        content.addView(ringWrap, LinearLayout.LayoutParams(dp(216), dp(216)))
        content.addView(textCol, wrapContent())
        content.addView(skipWrap, wrapContent())

        root.addView(content, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER })

        val skip = label("跳过这次", 15f, fg).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(23).toFloat()
                setStroke(dp(1).coerceAtLeast(1), line)
            }
            isClickable = true
            setPadding(dp(34), dp(12), dp(34), dp(12))
            setOnClickListener { onSkip() }
        }
        // 挂载点由 applyLayout() 按方向决定：横屏在右侧那一列，竖屏在屏幕底部

        val holder = Content(root, ring, ringWrap, content, textCol, skipWrap, title, desc, count, skip)
        // 首次排布用屏幕尺寸判断；窗口真正布局后再按实际宽高校正
        val dm = context.resources.displayMetrics
        holder.landscape = dm.widthPixels > dm.heightPixels
        applyLayout(holder, holder.landscape)

        // 旋转只会改变窗口宽高，不会重建视图；宽高比变了才重排
        root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.width <= 0 || v.height <= 0) return@addOnLayoutChangeListener
            val landscape = v.width > v.height
            if (landscape != holder.landscape) {
                holder.landscape = landscape
                applyLayout(holder, landscape)
            }
        }

        return holder
    }

    private fun wrapContent() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )

    /**
     * 竖屏：环在上、文字在下，环径固定 216dp，跳过按钮吊在屏幕底部。
     * 横屏：从左到右三列均分屏宽——倒数 / 文案 / 跳过；环径取可用高度的一半
     * （120–200dp 之间），文字组间距同步收紧，否则横屏高度装不下。
     */
    private fun applyLayout(c: Content, landscape: Boolean) {
        val dm = context.resources.displayMetrics
        val availHeight = if (c.root.height > 0) {
            min(c.root.width, c.root.height)
        } else {
            min(dm.widthPixels, dm.heightPixels)
        }
        val ringSize = if (landscape) {
            (availHeight * 0.5f).toInt().coerceIn(dp(120), dp(200))
        } else {
            dp(216)
        }
        c.ring.layoutParams = FrameLayout.LayoutParams(ringSize, ringSize).apply {
            gravity = Gravity.CENTER
        }

        c.content.orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        c.content.gravity = if (landscape) Gravity.CENTER_VERTICAL else Gravity.CENTER_HORIZONTAL
        c.content.layoutParams = FrameLayout.LayoutParams(
            if (landscape) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER
            if (landscape) {
                leftMargin = dp(16)
                rightMargin = dp(16)
            }
        }

        // 横屏三列各占 1/3；竖屏恢复「环一块、文字一块」的自适应宽度
        c.ringWrap.layoutParams = if (landscape) {
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        } else {
            LinearLayout.LayoutParams(ringSize, ringSize)
        }
        c.textCol.layoutParams = if (landscape) {
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        } else {
            wrapContent()
        }
        c.skipWrap.layoutParams = if (landscape) {
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        } else {
            wrapContent()
        }

        c.title.setPadding(0, if (landscape) 0 else dp(30), 0, 0)
        c.desc.setPadding(0, if (landscape) dp(6) else dp(10), 0, 0)
        c.count.setPadding(0, if (landscape) dp(12) else dp(24), 0, 0)

        // 跳过的挂载点随方向迁移：横屏挂进右侧那一列，竖屏挂回根部底部居中
        (c.skip.parent as? ViewGroup)?.removeView(c.skip)
        val skipParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        if (landscape) {
            skipParams.gravity = Gravity.CENTER
            c.skipWrap.addView(c.skip, skipParams)
        } else {
            skipParams.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            skipParams.bottomMargin = dp(54)
            c.root.addView(c.skip, skipParams)
        }
    }

    /**
     * 遮罩上那行小字：完成几次、跳过几次。两者都是 0 时不提数字，
     * 只有跳过没有完成时也别写成「已完成 0 次休息」。
     */
    private fun todaySummary(done: Int, skipped: Int): String = when {
        done <= 0 && skipped <= 0 -> "●  今天还没有休息过"
        done <= 0 -> "●  今天已跳过 $skipped 次休息"
        skipped <= 0 -> "●  今天已完成 $done 次休息"
        else -> "●  今天已完成 $done 次休息 · 已跳过 $skipped 次"
    }

    private fun label(text: String, sizeSp: Float, color: Int, bold: Boolean = false) =
        TextView(context).apply {
            this.text = text
            setTextColor(color)
            textSize = sizeSp
            gravity = Gravity.CENTER
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics
    ).toInt()

    private companion object {
        /** 40ms 一帧，倒计时的进度环看起来是连续的 */
        const val TICK_MS = 40L
    }
}

/** 中央的进度环 + 倒计时数字。整块用 Canvas 画，避免为两个文本再套一层布局。 */
private class RestRingView(context: Context) : View(context) {

    var accentColor: Int = Color.WHITE
    var trackColor: Int = Color.DKGRAY
    var numberColor: Int = Color.WHITE
    var unitColor: Int = Color.GRAY

    /** 1 = 满圈，0 = 走完 */
    var progress: Float = 1f
    var secondsLeft: Int = 0

    private val density = resources.displayMetrics.density
    private val strokePx = 5f * density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx
        strokeCap = Paint.Cap.ROUND
    }
    private val arcPaint = Paint(trackPaint)
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 58f, resources.displayMetrics
        )
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics
        )
    }

    override fun onDraw(canvas: Canvas) {
        val size = min(width, height).toFloat()
        if (size <= 0f) return
        // 字号跟着环径走：竖屏 216dp 时约等于原来的 58sp / 13sp，
        // 横屏环缩小后数字不会溢出环内
        numberPaint.textSize = size * 0.268f
        unitPaint.textSize = size * 0.060f

        val inset = strokePx + 2f * density
        val rect = RectF(inset, inset, size - inset, size - inset)

        trackPaint.color = trackColor
        arcPaint.color = accentColor
        canvas.drawArc(rect, 0f, 360f, false, trackPaint)
        if (progress > 0f) {
            canvas.drawArc(rect, -90f, 360f * progress.coerceIn(0f, 1f), false, arcPaint)
        }

        numberPaint.color = numberColor
        unitPaint.color = unitColor
        val cx = width / 2f
        val cy = height / 2f
        val numberBaseline = cy + numberPaint.textSize * 0.36f - size * 0.055f
        canvas.drawText(secondsLeft.toString(), cx, numberBaseline, numberPaint)
        canvas.drawText("秒", cx, numberBaseline + size * 0.12f, unitPaint)
    }
}
