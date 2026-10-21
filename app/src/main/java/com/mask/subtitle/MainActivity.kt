package com.mask.subtitle

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 主界面：授权引导 + 开关遮挡。
 */
class MainActivity : Activity() {

    private var statusText: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(40), dp(24), dp(28))
            setBackgroundColor(Color.parseColor("#10141B"))
        }

        root.addView(TextView(this).apply {
            text = "字幕遮挡"
            textSize = 26f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        })

        root.addView(TextView(this).apply {
            text = "看双语字幕时挡住一行，逼自己先用耳朵。\n\n" +
                "· 单击黑块 —— 变透明偷看，再点恢复\n" +
                "· 双击黑块 —— 关闭遮挡\n" +
                "· 拖动黑块 —— 移到字幕行上\n" +
                "· 拖右下角蓝点 —— 调整大小\n" +
                "· 点左上角彩点 —— 换遮挡颜色\n" +
                "· 位置大小自动记住，横竖屏各记一套\n\n" +
                "调乱了就在本页点「重置遮挡设置」。"
            textSize = 15f
            setTextColor(Color.parseColor("#B8C4D6"))
            setLineSpacing(dp(3).toFloat(), 1f)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(16) })

        statusText = TextView(this).apply { textSize = 15f }
        root.addView(statusText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(24) })

        val start = Button(this).apply { text = "▶  开启遮挡" }
        root.addView(start, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        val stop = Button(this).apply { text = "■  关闭遮挡" }
        root.addView(stop, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        val reset = Button(this).apply { text = "↺  重置遮挡设置" }
        root.addView(reset, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        reset.setOnClickListener {
            // 服务在运行则发重置指令；没运行也清掉记忆，下次开启即默认状态
            startForegroundService(
                Intent(this, MaskService::class.java)
                    .setAction(MaskService.ACTION_RESET)
            )
            statusText?.apply {
                text = "已重置：位置、大小、颜色恢复默认，当前悬浮窗立即生效。"
                setTextColor(Color.parseColor("#7BD88F"))
            }
        }

        start.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                // 跳到系统授权页，授权后回来再点一次即可
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName"))
                )
            } else {
                startForegroundService(Intent(this, MaskService::class.java))
            }
        }
        stop.setOnClickListener { stopService(Intent(this, MaskService::class.java)) }

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        val ok = Settings.canDrawOverlays(this)
        statusText?.apply {
            text = if (ok) "✅ 悬浮窗权限：已开启，点“开启遮挡”即可"
            else "⚠️ 还没授权“显示在其他应用上层”。点“开启遮挡”会跳到授权页，找到“字幕遮挡”打开开关，然后返回本页再点一次。"
            setTextColor(Color.parseColor(if (ok) "#7BD88F" else "#F0B36B"))
        }
    }
}
