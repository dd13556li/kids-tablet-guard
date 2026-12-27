package com.kidstablet.guard.service

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Renders instant full-screen overlays using TYPE_ACCESSIBILITY_OVERLAY (zero BAL restriction on Android 14/15/16)
 * for both hard blocks and quota accidental-tap confirmations.
 */
class GuardOverlayController(
    private val context: Context,
    private val windowType: Int = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentView: View? = null
    private var currentKey: String? = null

    fun isShowing(): Boolean = currentView != null

    fun isShowingFor(key: String): Boolean = currentView != null && currentKey == key

    fun showBlockOverlay(
        packageName: String,
        appLabel: String,
        title: String,
        message: String,
        onGoHome: () -> Unit,
        onParentUnlock: () -> Unit
    ) {
        val key = "BLOCK:$packageName:$title"
        mainHandler.post {
            if (currentKey == key && currentView != null) return@post
            dismissInternal()

            val root = createBackdrop()
            val card = createCardContainer()

            card.addView(createBadgeView("學習守護已攔截", "#FEE2E2", "#B91C1C"))
            card.addView(createSpacer(14))
            card.addView(createTitleText("$appLabel $title"))
            card.addView(createSpacer(10))
            card.addView(createBodyText(message))
            card.addView(createSpacer(24))

            val primaryBtn = createActionButton(
                text = "回到桌面繼續學習",
                bgColor = "#1B5E7A",
                textColor = "#FFFFFF"
            ) {
                dismissInternal()
                onGoHome()
            }
            card.addView(primaryBtn)
            card.addView(createSpacer(12))

            val parentBtn = createActionButton(
                text = "家長指紋 / 密碼臨時放行",
                bgColor = "#E2E8F0",
                textColor = "#1E293B"
            ) {
                dismissInternal()
                onParentUnlock()
            }
            card.addView(parentBtn)

            root.addView(card)
            attachView(root, key)
        }
    }

    fun showQuotaConfirmationOverlay(
        packageName: String,
        appLabel: String,
        remainingSessions: Int,
        dailyMaxSessions: Int,
        minutesPerSession: Int,
        onConfirmStart: () -> Unit,
        onCancel: () -> Unit
    ) {
        val key = "CONFIRM:$packageName:$remainingSessions"
        mainHandler.post {
            if (currentKey == key && currentView != null) return@post
            dismissInternal()

            val root = createBackdrop()
            val card = createCardContainer()

            card.addView(createBadgeView("配額使用確認（防誤觸）", "#FEF3C7", "#B45309"))
            card.addView(createSpacer(14))
            card.addView(createTitleText("要開始使用 $appLabel 嗎？"))
            card.addView(createSpacer(10))
            card.addView(
                createBodyText(
                    "今日剩餘 $remainingSessions / $dailyMaxSessions 次，本次可使用 $minutesPerSession 分鐘。\n" +
                        "按下「開始使用」會立即扣除 1 次額度，切出畫面或關閉螢幕時會自動暫停計時。"
                )
            )
            card.addView(createSpacer(24))

            val confirmBtn = createActionButton(
                text = "開始使用（扣 1 次，使用 $minutesPerSession 分鐘）",
                bgColor = "#0F766E",
                textColor = "#FFFFFF"
            ) {
                dismissInternal()
                onConfirmStart()
            }
            card.addView(confirmBtn)
            card.addView(createSpacer(12))

            val cancelBtn = createActionButton(
                text = "先不要（不扣次數）",
                bgColor = "#E2E8F0",
                textColor = "#1E293B"
            ) {
                dismissInternal()
                onCancel()
            }
            card.addView(cancelBtn)

            root.addView(card)
            attachView(root, key)
        }
    }

    fun dismiss() {
        mainHandler.post { dismissInternal() }
    }

    private fun dismissInternal() {
        currentView?.let { view ->
            runCatching { windowManager.removeViewImmediate(view) }
        }
        currentView = null
        currentKey = null
    }

    private fun attachView(view: View, key: String) {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }
        runCatching {
            windowManager.addView(view, params)
            currentView = view
            currentKey = key
        }
    }

    private fun createBackdrop(): FrameLayout {
        return FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#E60F172A"))
            isClickable = true
            isFocusable = true
        }
    }

    private fun createCardContainer(): LinearLayout {
        val padH = dp(28)
        val padV = dp(28)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(padH, padV, padH, padV)
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(24).toFloat()
            }
            layoutParams = FrameLayout.LayoutParams(
                dp(420).coerceAtMost((context.resources.displayMetrics.widthPixels * 0.9f).toInt()),
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
    }

    private fun createBadgeView(text: String, bgHex: String, textHex: String): TextView {
        return TextView(context).apply {
            this.text = text
            setTextColor(Color.parseColor(textHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(999).toFloat()
            }
        }
    }

    private fun createTitleText(text: String): TextView {
        return TextView(context).apply {
            this.text = text
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
    }

    private fun createBodyText(text: String): TextView {
        return TextView(context).apply {
            this.text = text
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            setLineSpacing(dp(4).toFloat(), 1.0f)
        }
    }

    private fun createActionButton(
        text: String,
        bgColor: String,
        textColor: String,
        onClick: () -> Unit
    ): Button {
        return Button(context).apply {
            this.text = text
            isAllCaps = false
            setTextColor(Color.parseColor(textColor))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgColor))
                cornerRadius = dp(14).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { onClick() }
        }
    }

    private fun createSpacer(heightDp: Int): View {
        return View(context).apply {
            layoutParams = LinearLayout.LayoutParams(1, dp(heightDp))
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
    }
}
