package com.mask.subtitle

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout

/**
 * 前台服务：在所有应用上方显示一个遮挡块。
 * 单击=变透明偷看，双击=关闭，拖动=移动，右下角蓝点=缩放，左上角彩点=换颜色。
 * 横屏/竖屏分别记忆位置和大小，转屏自动适配。
 */
class MaskService : Service() {

    companion object {
        private const val PREFS = "mask"
        private const val CHANNEL_ID = "mask_overlay"
        const val ACTION_RESET = "com.mask.subtitle.action.RESET"
        // 六种遮挡色：夜黑 / 藏蓝 / 石墨 / 暖棕 / 酒红 / 墨绿
        private val COLORS = intArrayOf(
            Color.argb(238, 8, 10, 14),
            Color.argb(238, 13, 27, 51),
            Color.argb(238, 24, 33, 44),
            Color.argb(238, 46, 26, 16),
            Color.argb(238, 48, 20, 20),
            Color.argb(238, 14, 46, 28),
        )
    }

    private var wm: WindowManager? = null
    private var overlay: FrameLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var maskBlock: View? = null
    private var colorDot: View? = null

    private var prefs: SharedPreferences? = null
    private var density = 1f
    private var screenW = 0
    private var screenH = 0
    private var landscape = false
    private var peek = false
    private var colorIdx = 0
    private var lastTapUptime = 0L

    private fun dp(v: Int) = (v * density).toInt()

    /** 横屏、竖屏各存一份几何参数，键前缀区分 */
    private fun prefKey(k: String) = (if (landscape) "l_" else "p_") + k

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startAsForeground()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RESET) {
            prefs?.edit()?.clear()?.apply()
            // clear() 会连颜色记忆一起清掉，恢复默认色（夜黑）
            colorIdx = 0
            peek = false
            if (overlay == null) addOverlay()
            else {
                landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                refreshScreenSize()
                loadGeometry()
                applyMaskVisual()
                runCatching { wm?.updateViewLayout(overlay, params) }
            }
            return START_NOT_STICKY
        }
        if (overlay == null) addOverlay()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        overlay?.let { runCatching { wm?.removeView(it) } }
        overlay = null
        super.onDestroy()
    }

    /**
     * 转屏适配：方向变化时刷新屏幕尺寸，
     * 加载该方向记忆的位置大小（没有则用该方向的默认值），再夹回屏幕内。
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (overlay == null) return
        val nowLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (nowLandscape == landscape) return
        landscape = nowLandscape
        refreshScreenSize()
        loadGeometry()
        params?.let { p -> runCatching { wm?.updateViewLayout(overlay, p) } }
    }

    // ---------------------------------------------------------------- 前台通知

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "遮挡悬浮窗", NotificationManager.IMPORTANCE_LOW).apply {
                description = "保持遮挡悬浮窗运行"
            }
        )
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("字幕遮挡运行中")
            .setContentText("单击偷看 · 双击关闭 · 拖动移动 · 蓝点缩放 · 彩点换色")
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        startForeground(1, n)
    }

    // ---------------------------------------------------------------- 屏幕与几何

    private fun refreshScreenSize() {
        val windowManager = wm ?: return
        if (Build.VERSION.SDK_INT >= 30) {
            val b = windowManager.currentWindowMetrics.bounds
            screenW = b.width()
            screenH = b.height()
        } else {
            val pt = Point()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealSize(pt)
            screenW = pt.x
            screenH = pt.y
        }
    }

    private fun clampX(v: Int) = v.coerceIn(0, (screenW - dp(30)).coerceAtLeast(0))
    private fun clampY(v: Int) = v.coerceIn(0, (screenH - dp(30)).coerceAtLeast(0))

    /** 按当前方向读取记忆的几何参数；无记忆时给该方向合适的默认位置 */
    private fun loadGeometry() {
        val p = params ?: return
        val sp = prefs ?: return
        val defW = screenW * 7 / 10
        val defH = dp(48)
        // 横屏视频字幕更靠下，默认放在约 80% 高度；竖屏沿用 5/8
        val defY = if (landscape) screenH * 4 / 5 - dp(24) else screenH * 5 / 8
        val w0 = sp.getInt(prefKey("w"), 0)
        val h0 = sp.getInt(prefKey("h"), 0)
        val x0 = sp.getInt(prefKey("x"), Int.MIN_VALUE)
        val y0 = sp.getInt(prefKey("y"), Int.MIN_VALUE)
        p.width = if (w0 > 0) w0.coerceAtMost(screenW) else defW
        p.height = if (h0 > 0) h0.coerceAtMost(screenH) else defH
        p.x = clampX(if (x0 != Int.MIN_VALUE) x0 else (screenW - p.width) / 2)
        p.y = clampY(if (y0 != Int.MIN_VALUE) y0 else defY)
    }

    private fun saveGeometry() {
        val p = params ?: return
        prefs?.edit()?.apply {
            putInt(prefKey("x"), clampX(p.x))
            putInt(prefKey("y"), clampY(p.y))
            putInt(prefKey("w"), p.width)
            putInt(prefKey("h"), p.height)
        }?.apply()
    }

    // ---------------------------------------------------------------- 悬浮窗

    private fun addOverlay() {
        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        wm = windowManager
        density = resources.displayMetrics.density
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        colorIdx = prefs!!.getInt("color_idx", 0).coerceIn(0, COLORS.size - 1)
        refreshScreenSize()

        val root = FrameLayout(this)

        maskBlock = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(maskBlock)

        // 右下角蓝点：缩放
        val handle = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#4A90FF"))
            }
            layoutParams = FrameLayout.LayoutParams(dp(20), dp(20)).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                rightMargin = dp(4)
                bottomMargin = dp(4)
            }
        }
        root.addView(handle)

        // 左上角彩点：换颜色（与右下缩放点分居对角，遮块缩到最小时也不会重合）
        colorDot = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(18), dp(18)).apply {
                gravity = Gravity.TOP or Gravity.START
                leftMargin = dp(4)
                topMargin = dp(4)
            }
        }
        root.addView(colorDot)

        applyMaskVisual()

        params = WindowManager.LayoutParams(
            1, 1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        loadGeometry()
        windowManager.addView(root, params)
        overlay = root

        setupMaskGestures()
        setupResizeGestures(handle)
        setupColorDotGestures()
    }

    /** 遮块外观：平时用所选颜色；偷看模式几乎全透明，仅剩淡蓝描边。彩点同步显示当前色。 */
    private fun applyMaskVisual() {
        val d = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            if (peek) {
                setColor(Color.argb(26, 0, 0, 0))
                setStroke(dp(1), Color.argb(140, 74, 144, 255))
            } else {
                setColor(COLORS[colorIdx])
                setStroke(dp(1), Color.argb(150, 74, 144, 255))
            }
        }
        maskBlock?.background = d
        colorDot?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(COLORS[colorIdx])
            setStroke(dp(1), Color.argb(200, 255, 255, 255))
        }
    }

    /** 遮块：拖动移动 / 单击偷看 / 双击关闭 */
    @Suppress("ClickableViewAccessibility")
    private fun setupMaskGestures() {
        val p = params ?: return
        var downRawX = 0f
        var downRawY = 0f
        var downX = 0
        var downY = 0
        var moved = false

        maskBlock?.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    downX = p.x
                    downY = p.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (!moved && Math.hypot(dx.toDouble(), dy.toDouble()) > dp(6)) moved = true
                    if (moved) {
                        p.x = clampX(downX + dx.toInt())
                        p.y = clampY(downY + dy.toInt())
                        wm?.updateViewLayout(overlay, p)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (ev.actionMasked == MotionEvent.ACTION_UP && !moved) {
                        val now = SystemClock.uptimeMillis()
                        if (now - lastTapUptime < 320) {
                            // 双击：关闭
                            saveGeometry()
                            stopSelf()
                        } else {
                            // 单击：切换偷看
                            peek = !peek
                            applyMaskVisual()
                        }
                        lastTapUptime = now
                    } else if (moved) {
                        saveGeometry()
                    }
                    true
                }
                else -> false
            }
        }
    }

    /** 右下角蓝点：拖动缩放 */
    @Suppress("ClickableViewAccessibility")
    private fun setupResizeGestures(handle: View) {
        val p = params ?: return
        var downRawX = 0f
        var downRawY = 0f
        var downW = 0
        var downH = 0

        handle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    downW = p.width
                    downH = p.height
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    p.width = (downW + (ev.rawX - downRawX)).toInt()
                        .coerceIn(dp(56), screenW)
                    p.height = (downH + (ev.rawY - downRawY)).toInt()
                        .coerceIn(dp(28), screenH * 9 / 10)
                    wm?.updateViewLayout(overlay, p)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    saveGeometry()
                    true
                }
                else -> false
            }
        }
    }

    /** 左上角彩点：点按循环切换 6 种遮挡色，立即生效并记住 */
    @Suppress("ClickableViewAccessibility")
    private fun setupColorDotGestures() {
        colorDot?.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> true
                MotionEvent.ACTION_UP -> {
                    colorIdx = (colorIdx + 1) % COLORS.size
                    prefs?.edit()?.putInt("color_idx", colorIdx)?.apply()
                    applyMaskVisual()
                    v.performClick()
                    true
                }
                else -> false
            }
        }
    }
}
