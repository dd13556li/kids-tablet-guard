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
import android.widget.ScrollView
import android.widget.TextView
import com.kidstablet.guard.core.security.PinVerifyResult

data class InlinePinCallbacks(
    val onVerifyPin: (String) -> PinVerifyResult,
    val onGrantTemporary15Min: () -> Unit,
    val onAllowPermanently: () -> Unit,
    val onStartAdultPause: () -> Unit,
    val onDisableGuardCompletely: () -> Unit
)

/**
 * Renders instant full-screen overlays using TYPE_ACCESSIBILITY_OVERLAY (zero BAL restriction on Android 14–17).
 *
 * Fail-safe design:
 * - Does NOT set FLAG_FULLSCREEN so the top status bar / quick settings remain accessible at all times.
 * - Includes a self-contained inline PIN keypad + emergency action panel right inside the overlay itself,
 *   so even if OS BAL blocks launching UnlockActivity, the parent can ALWAYS verify PIN & unlock/pause immediately.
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

    fun isShowingInlineAuth(): Boolean = currentKey?.startsWith("INLINE_PIN:") == true

    fun showBlockOverlay(
        packageName: String,
        appLabel: String,
        title: String,
        message: String,
        onGoHome: () -> Unit,
        onParentUnlock: () -> Unit,
        inlinePinCallbacks: InlinePinCallbacks
    ) {
        val key = "BLOCK:$packageName:$title"
        mainHandler.post {
            // Never interrupt parent if they are currently typing their inline emergency PIN
            if (isShowingInlineAuth()) return@post
            if (currentKey == key && currentView != null) return@post
            dismissInternal()

            val root = createBackdrop()
            val card = createCardContainer()

            card.addView(createBadgeView("學習守護已攔截", "#FEE2E2", "#B91C1C"))
            card.addView(createSpacer(14))
            card.addView(createTitleText("$appLabel $title"))
            card.addView(createSpacer(10))
            card.addView(createBodyText(message))
            card.addView(createSpacer(22))

            card.addView(
                createActionButton(
                    text = "回到桌面繼續學習",
                    bgColor = "#1B5E7A",
                    textColor = "#FFFFFF"
                ) {
                    dismissInternal()
                    onGoHome()
                }
            )
            card.addView(createSpacer(10))

            card.addView(
                createActionButton(
                    text = "家長指紋 / 密碼臨時放行",
                    bgColor = "#E2E8F0",
                    textColor = "#1E293B"
                ) {
                    onParentUnlock()
                }
            )
            card.addView(createSpacer(10))

            // Zero-startActivity fallback directly inside overlay (immune to Android 14–17 BAL restrictions)
            val fallbackLink = TextView(context).apply {
                text = "改為直接在此輸入 PIN 碼 / 緊急暫停守護"
                setTextColor(Color.parseColor("#475569"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(4))
                setOnClickListener {
                    showInlinePinOverlay(
                        packageName = packageName,
                        appLabel = appLabel,
                        subtitle = "免跳窗直接驗證家長 PIN 碼（驗證後可臨時放行或暫停守護）",
                        callbacks = inlinePinCallbacks,
                        onCancel = {
                            dismissInternal()
                            onGoHome()
                        }
                    )
                }
            }
            card.addView(fallbackLink)

            root.addView(wrapScrollable(card))
            attachView(root, key)
        }
    }

    fun showInlinePinOverlay(
        packageName: String,
        appLabel: String,
        subtitle: String,
        callbacks: InlinePinCallbacks,
        onCancel: () -> Unit
    ) {
        val key = "INLINE_PIN:$packageName"
        mainHandler.post {
            dismissInternal()

            val root = createBackdrop()
            val card = createCardContainer()

            var enteredPin = ""
            val badge = createBadgeView("家長直接驗證（防卡死內建面板）", "#D0ECF7", "#0A3244")
            val titleView = createTitleText("驗證：$appLabel")
            val subView = createBodyText(subtitle)
            val dotsView = TextView(context).apply {
                text = "○  ○  ○  ○"
                setTextColor(Color.parseColor("#1B5E7A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(4))
            }
            val errorView = TextView(context).apply {
                text = ""
                setTextColor(Color.parseColor("#DC2626"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                gravity = Gravity.CENTER
            }

            fun refreshDots() {
                val len = enteredPin.length
                val totalSlots = len.coerceAtLeast(4).coerceAtMost(6)
                dotsView.text = (0 until totalSlots).joinToString("  ") { i ->
                    if (i < len) "●" else "○"
                }
            }

            card.addView(badge)
            card.addView(createSpacer(10))
            card.addView(titleView)
            card.addView(createSpacer(6))
            card.addView(subView)
            card.addView(dotsView)
            card.addView(errorView)
            card.addView(createSpacer(8))

            // Native 3x4 keypad directly inside overlay
            val keypadRows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf("清除", "0", "⌫")
            )
            keypadRows.forEach { rowItems ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(8) }
                }
                rowItems.forEachIndexed { idx, label ->
                    val btn = Button(context).apply {
                        text = label
                        isAllCaps = false
                        setTextColor(Color.parseColor("#0F172A"))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (label == "清除") 14f else 18f)
                        setTypeface(typeface, Typeface.BOLD)
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#F1F5F9"))
                            cornerRadius = dp(12).toFloat()
                        }
                        layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                            if (idx > 0) marginStart = dp(8)
                        }
                        setOnClickListener {
                            errorView.text = ""
                            when (label) {
                                "清除" -> enteredPin = ""
                                "⌫" -> if (enteredPin.isNotEmpty()) enteredPin = enteredPin.dropLast(1)
                                else -> if (enteredPin.length < 6) enteredPin += label
                            }
                            refreshDots()
                        }
                    }
                    row.addView(btn)
                }
                card.addView(row)
            }

            card.addView(createSpacer(6))
            card.addView(
                createActionButton("確認解鎖", "#0F766E", "#FFFFFF") {
                    if (enteredPin.length < 4) {
                        errorView.text = "請輸入 4 到 6 位家長 PIN 碼"
                        return@createActionButton
                    }
                    when (val result = callbacks.onVerifyPin(enteredPin)) {
                        PinVerifyResult.Success -> {
                            showInlineUnlockedActions(appLabel, callbacks, onCancel)
                        }
                        is PinVerifyResult.Failed -> {
                            enteredPin = ""
                            refreshDots()
                            errorView.text = "密碼錯誤（還剩 ${result.remainingAttempts} 次）"
                        }
                        is PinVerifyResult.LockedOut -> {
                            enteredPin = ""
                            refreshDots()
                            errorView.text = "錯誤次數過多，請等待 ${result.remainingSeconds} 秒"
                        }
                    }
                }
            )
            card.addView(createSpacer(8))
            card.addView(
                createActionButton("取消並回到桌面", "#E2E8F0", "#1E293B") {
                    dismissInternal()
                    onCancel()
                }
            )

            root.addView(wrapScrollable(card))
            attachView(root, key)
        }
    }

    private fun showInlineUnlockedActions(
        appLabel: String,
        callbacks: InlinePinCallbacks,
        onCancel: () -> Unit
    ) {
        val key = "INLINE_PIN:UNLOCKED"
        dismissInternal()

        val root = createBackdrop()
        val card = createCardContainer()

        card.addView(createBadgeView("家長驗證通過", "#CCFBF1", "#064E3B"))
        card.addView(createSpacer(12))
        card.addView(createTitleText("處理：$appLabel"))
        card.addView(createSpacer(8))
        card.addView(createBodyText("請選擇接下來的處理方式："))
        card.addView(createSpacer(18))

        card.addView(
            createActionButton("臨時開放「$appLabel」15 分鐘", "#1B5E7A", "#FFFFFF") {
                dismissInternal()
                callbacks.onGrantTemporary15Min()
            }
        )
        card.addView(createSpacer(10))

        card.addView(
            createActionButton("將「$appLabel」改為永遠開放（解除誤攔）", "#0F766E", "#FFFFFF") {
                dismissInternal()
                callbacks.onAllowPermanently()
            }
        )
        card.addView(createSpacer(10))

        card.addView(
            createActionButton("大人暫停模式（關螢幕自動恢復守護）", "#FEF3C7", "#92400E") {
                dismissInternal()
                callbacks.onStartAdultPause()
            }
        )
        card.addView(createSpacer(10))

        card.addView(
            createActionButton("完全關閉學習守護", "#FEE2E2", "#B91C1C") {
                dismissInternal()
                callbacks.onDisableGuardCompletely()
            }
        )
        card.addView(createSpacer(10))

        card.addView(
            createActionButton("取消", "#E2E8F0", "#1E293B") {
                dismissInternal()
                onCancel()
            }
        )

        root.addView(wrapScrollable(card))
        attachView(root, key)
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
            if (isShowingInlineAuth()) return@post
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

            card.addView(
                createActionButton(
                    text = "開始使用（扣 1 次，使用 $minutesPerSession 分鐘）",
                    bgColor = "#0F766E",
                    textColor = "#FFFFFF"
                ) {
                    dismissInternal()
                    onConfirmStart()
                }
            )
            card.addView(createSpacer(12))

            card.addView(
                createActionButton(
                    text = "先不要（不扣次數）",
                    bgColor = "#E2E8F0",
                    textColor = "#1E293B"
                ) {
                    dismissInternal()
                    onCancel()
                }
            )

            root.addView(wrapScrollable(card))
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
        // Deliberately omit FLAG_FULLSCREEN so top status bar & Quick Settings remain accessible
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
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
            setBackgroundColor(Color.parseColor("#E00F172A"))
            isClickable = true
            isFocusable = true
        }
    }

    private fun wrapScrollable(card: View): ScrollView {
        return ScrollView(context).apply {
            isFillViewport = false
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply {
                val margin = dp(16)
                setMargins(margin, dp(36), margin, margin)
            }
            addView(card)
        }
    }

    private fun createCardContainer(): LinearLayout {
        val padH = dp(24)
        val padV = dp(24)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(padH, padV, padH, padV)
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(24).toFloat()
            }
            layoutParams = FrameLayout.LayoutParams(
                dp(400).coerceAtMost((context.resources.displayMetrics.widthPixels * 0.9f).toInt()),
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
    }

    private fun createBodyText(text: String): TextView {
        return TextView(context).apply {
            this.text = text
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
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
            setPadding(dp(14), dp(13), dp(14), dp(13))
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
