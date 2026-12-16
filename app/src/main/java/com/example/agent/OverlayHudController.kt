package com.example.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.R
import com.example.model.AgentStatus
import com.example.model.HudStage
import com.example.model.SafetyGateRequest
import com.example.model.SafetyGateUserChoice
import com.example.model.TargetReticleVisual
import kotlin.math.abs

class OverlayHudController(
    private val context: Context,
    private val onLogoTap: () -> Unit,
    private val onLogoLongPress: () -> Unit,
    private val onLogoPressStart: () -> Unit,
    private val onLogoPressRelease: () -> Unit,
    private val onStopFromPill: () -> Unit,
    private val onSafetyChoice: (SafetyGateUserChoice) -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var hudRootView: LinearLayout? = null
    private var stageOrbView: StageHoloOrbCanvasView? = null
    private var logoBubbleView: FrameLayout? = null
    private var pillContainerView: LinearLayout? = null
    private var pillDotView: View? = null
    private var pillLabelView: TextView? = null
    private var hudParams: WindowManager.LayoutParams? = null
    private var hudAnimator: ValueAnimator? = null
    private var activeStage: HudStage = HudStage.IDLE

    private var reticleView: ReticleOverlayView? = null
    private var safetyModalView: LinearLayout? = null

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)

    fun showOrUpdateHud(status: AgentStatus, isDryRun: Boolean) {
        if (!canDrawOverlays()) return
        mainHandler.post {
            ensureHudAttached()
            val stage = status.toHudStage()
            updateHudStageVisuals(status, stage, isDryRun)
            when (status) {
                is AgentStatus.Acting -> showReticle(status.reticle)
                is AgentStatus.DryRunPreview -> showReticle(status.reticle)
                else -> hideReticle()
            }
            if (status is AgentStatus.AwaitingSafety) {
                showSafetyModal(status.request)
            } else {
                hideSafetyModal()
            }
        }
    }

    fun hideAll() {
        mainHandler.post {
            stopHudAnimator()
            hideReticle()
            hideSafetyModal()
            hudRootView?.let {
                try {
                    windowManager.removeView(it)
                } catch (_: Exception) {
                }
            }
            hudRootView = null
            stageOrbView = null
            logoBubbleView = null
            pillContainerView = null
            pillDotView = null
            pillLabelView = null
            hudParams = null
        }
    }

    private fun ensureHudAttached() {
        if (hudRootView != null) return
        val density = context.resources.displayMetrics.density
        val orbContainerSize = (86 * density).toInt()
        val bubbleSize = (54 * density).toInt()
        val ringPad = (3 * density).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }

        val orbHost = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            contentDescription = "JARVIS Floating Hologram. Tap to speak, hold for push-to-talk, drag to move."
            layoutParams = LinearLayout.LayoutParams(orbContainerSize, orbContainerSize)
        }

        val stageCanvas = StageHoloOrbCanvasView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        orbHost.addView(stageCanvas)

        val container = FrameLayout(context).apply {
            setPadding(ringPad, ringPad, ringPad, ringPad)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setStroke((2.5f * density).toInt(), Color.parseColor("#0EA5E9"))
            }
            elevation = 10 * density
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            layoutParams = FrameLayout.LayoutParams(bubbleSize, bubbleSize, Gravity.CENTER)
        }

        val logoImage = ImageView(context).apply {
            setImageResource(R.drawable.freefall_icon_fg_1797427874622)
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        container.addView(logoImage)
        orbHost.addView(container)

        // Compact floating Skydive-style status pill: [ ● Label  ■ ]
        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(
                (10 * density).toInt(),
                (5 * density).toInt(),
                (8 * density).toInt(),
                (5 * density).toInt()
            )
            background = GradientDrawable().apply {
                cornerRadius = 999f * density
                setColor(Color.parseColor("#EC0F172A"))
                setStroke((1.2f * density).toInt(), Color.parseColor("#6638BDF8"))
            }
            elevation = 10 * density
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (2 * density).toInt()
            }
        }

        val dotSize = (7 * density).toInt()
        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#38BDF8"))
            }
            layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                marginEnd = (6 * density).toInt()
            }
        }

        val label = TextView(context).apply {
            text = "Listening"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = (150 * density).toInt()
        }

        val stopBadgeSize = (18 * density).toInt()
        val stopSquare = FrameLayout(context).apply {
            contentDescription = "Stop JARVIS"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#33FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(stopBadgeSize, stopBadgeSize).apply {
                marginStart = (8 * density).toInt()
            }
            val innerSqSize = (7 * density).toInt()
            val innerSq = View(context).apply {
                background = GradientDrawable().apply {
                    cornerRadius = 1.5f * density
                    setColor(Color.WHITE)
                }
                layoutParams = FrameLayout.LayoutParams(innerSqSize, innerSqSize, Gravity.CENTER)
            }
            addView(innerSq)
        }

        pill.setOnClickListener {
            pill.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onStopFromPill()
        }

        pill.addView(dot)
        pill.addView(label)
        pill.addView(stopSquare)

        root.addView(orbHost)
        root.addView(pill)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = (10 * density).toInt()
            y = (96 * density).toInt()
        }

        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        val pushToTalkThresholdMs = 240L
        val openAppLongHoldMs = 2600L

        orbHost.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var touchX = 0f
            private var touchY = 0f
            private var moved = false
            private var pushToTalkStarted = false
            private var openedAppOnHold = false

            private val pttStartRunnable = Runnable {
                if (!moved) {
                    pushToTalkStarted = true
                    orbHost.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onLogoPressStart()
                }
            }

            private val openAppHoldRunnable = Runnable {
                if (!moved && !pushToTalkStarted) {
                    openedAppOnHold = true
                    orbHost.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    onLogoLongPress()
                }
            }

            override fun onTouch(v: View?, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = params.x
                        startY = params.y
                        touchX = event.rawX
                        touchY = event.rawY
                        moved = false
                        pushToTalkStarted = false
                        openedAppOnHold = false
                        mainHandler.postDelayed(pttStartRunnable, pushToTalkThresholdMs)
                        mainHandler.postDelayed(openAppHoldRunnable, openAppLongHoldMs)
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (touchX - event.rawX).toInt()
                        val dy = (event.rawY - touchY).toInt()
                        if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            moved = true
                            mainHandler.removeCallbacks(pttStartRunnable)
                            mainHandler.removeCallbacks(openAppHoldRunnable)
                            if (pushToTalkStarted) {
                                pushToTalkStarted = false
                                onLogoPressRelease()
                            }
                        }
                        if (moved) {
                            val maxW = (context.resources.displayMetrics.widthPixels - orbContainerSize).coerceAtLeast(0)
                            val maxH = (context.resources.displayMetrics.heightPixels - orbContainerSize).coerceAtLeast(24)
                            params.x = (startX + dx).coerceIn(0, maxW)
                            params.y = (startY + dy).coerceIn(24, maxH)
                            try {
                                windowManager.updateViewLayout(root, params)
                            } catch (_: Exception) {
                            }
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        mainHandler.removeCallbacks(pttStartRunnable)
                        mainHandler.removeCallbacks(openAppHoldRunnable)
                        if (pushToTalkStarted) {
                            pushToTalkStarted = false
                            onLogoPressRelease()
                        } else if (!moved && !openedAppOnHold && event.actionMasked == MotionEvent.ACTION_UP) {
                            onLogoTap()
                        }
                        return true
                    }
                    else -> return false
                }
            }
        })

        try {
            windowManager.addView(root, params)
            hudRootView = root
            stageOrbView = stageCanvas
            logoBubbleView = container
            pillContainerView = pill
            pillDotView = dot
            pillLabelView = label
            hudParams = params
        } catch (e: Exception) {
            Log.e(TAG, "Unable to attach 7-stage hologram HUD", e)
        }
    }

    private fun updateHudStageVisuals(status: AgentStatus, stage: HudStage, isDryRun: Boolean) {
        val bubble = logoBubbleView ?: return
        val stageView = stageOrbView ?: return
        val pill = pillContainerView ?: return
        val dot = pillDotView ?: return
        val label = pillLabelView ?: return
        val density = context.resources.displayMetrics.density

        activeStage = stage
        stageView.stage = stage

        val ringHex = when (stage) {
            HudStage.IDLE -> if (isDryRun) "#D97706" else "#0EA5E9"
            HudStage.LISTENING -> "#38BDF8"
            HudStage.THINKING -> "#0EA5E9"
            HudStage.WORKING -> if (isDryRun) "#F59E0B" else "#2563EB"
            HudStage.PAUSED -> "#F59E0B"
            HudStage.ERROR -> "#F43F5E"
            HudStage.DONE -> "#0EA5E9"
        }

        val dotHex = when (stage) {
            HudStage.IDLE -> "#0EA5E9"
            HudStage.LISTENING -> "#38BDF8"
            HudStage.THINKING -> "#60A5FA"
            HudStage.WORKING -> if (isDryRun) "#F59E0B" else "#38BDF8"
            HudStage.PAUSED -> "#F59E0B"
            HudStage.ERROR -> "#F43F5E"
            HudStage.DONE -> "#10B981"
        }

        (bubble.background as? GradientDrawable)?.setStroke(
            (if (stage == HudStage.IDLE) 2.5f else 3.2f * density).toInt(),
            Color.parseColor(ringHex)
        )
        (dot.background as? GradientDrawable)?.setColor(Color.parseColor(dotHex))

        if (stage == HudStage.IDLE) {
            pill.visibility = View.GONE
            stopHudAnimator()
            stageView.phase = 0f
            stageView.invalidate()
            return
        }

        pill.visibility = View.VISIBLE
        label.text = when (status) {
            is AgentStatus.Listening -> status.partialTranscript.takeIf { it.isNotBlank() } ?: "Listening"
            is AgentStatus.Observing -> "Thinking"
            is AgentStatus.Thinking -> "Thinking"
            is AgentStatus.Acting -> "Working"
            is AgentStatus.DryRunPreview -> if (status.reticle?.isGuide == true) "Guiding" else "Working"
            is AgentStatus.AwaitingSafety, is AgentStatus.Halted -> "Paused"
            is AgentStatus.Error -> status.message.take(26)
            is AgentStatus.Completed -> "Done"
            AgentStatus.Idle -> ""
        }

        val shouldAnimate = stage == HudStage.LISTENING || stage == HudStage.THINKING || stage == HudStage.WORKING
        if (shouldAnimate) {
            ensureHudAnimatorRunning(stage)
        } else {
            stopHudAnimator()
            stageView.phase = 0.5f
            stageView.invalidate()
        }
    }

    private fun ensureHudAnimatorRunning(stage: HudStage) {
        if (hudAnimator?.isRunning == true) return
        val durationMs = when (stage) {
            HudStage.LISTENING -> 1400L
            HudStage.THINKING -> 1250L
            else -> 1100L
        }
        hudAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val p = anim.animatedValue as Float
                stageOrbView?.let { sv ->
                    sv.phase = p
                    sv.invalidate()
                }
                if (activeStage == HudStage.LISTENING) {
                    val pulseScale = 1.0f + 0.08f * kotlin.math.sin(p * Math.PI * 2.0).toFloat()
                    logoBubbleView?.scaleX = pulseScale
                    logoBubbleView?.scaleY = pulseScale
                } else {
                    logoBubbleView?.scaleX = 1f
                    logoBubbleView?.scaleY = 1f
                }
            }
            start()
        }
    }

    private fun stopHudAnimator() {
        hudAnimator?.cancel()
        hudAnimator = null
        logoBubbleView?.let {
            it.scaleX = 1f
            it.scaleY = 1f
        }
    }

    private fun showReticle(visual: TargetReticleVisual?) {
        if (visual == null) {
            hideReticle()
            return
        }
        val existing = reticleView
        if (existing != null) {
            existing.updateTarget(visual)
            return
        }
        val view = ReticleOverlayView(context).apply { updateTarget(visual) }
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        try {
            windowManager.addView(view, params)
            reticleView = view
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach reticle view", e)
        }
    }

    private fun hideReticle() {
        reticleView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        reticleView = null
    }

    private fun showSafetyModal(request: SafetyGateRequest) {
        if (safetyModalView != null) return
        val density = context.resources.displayMetrics.density
        val pad = (18 * density).toInt()

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                cornerRadius = 22 * density
                setColor(Color.parseColor("#FCFFFFFF"))
                setStroke((2 * density).toInt(), Color.parseColor("#D97706"))
            }
            elevation = 20 * density
        }

        val badge = TextView(context).apply {
            text = "SAFETY GATE • ${request.decision.category.label.uppercase()}"
            setTextColor(Color.parseColor("#B45309"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }

        val title = TextView(context).apply {
            text = "${request.action.action.name}: ${request.action.targetLabel ?: "UI Element"}"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setPadding(0, (8 * density).toInt(), 0, (4 * density).toInt())
        }

        val reason = TextView(context).apply {
            text = "${request.decision.reason}\nPackage: ${request.targetPackage.ifBlank { "unknown" }}"
            setTextColor(Color.parseColor("#475569"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, 0, (14 * density).toInt())
        }

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }

        val minH = (48 * density).toInt()

        val denyBtn = Button(context).apply {
            text = "Deny & Halt"
            minHeight = minH
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#DC2626"))
            setOnClickListener {
                hideSafetyModal()
                onSafetyChoice(SafetyGateUserChoice.DENY_HALT)
            }
        }

        val dryBtn = Button(context).apply {
            text = "Dry-Run"
            minHeight = minH
            setTextColor(Color.parseColor("#78350F"))
            setBackgroundColor(Color.parseColor("#FEF3C7"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = (8 * density).toInt()
            }
            setOnClickListener {
                hideSafetyModal()
                onSafetyChoice(SafetyGateUserChoice.SWITCH_DRY_RUN)
            }
        }

        val approveBtn = Button(context).apply {
            text = "Approve"
            minHeight = minH
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#0284C7"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = (8 * density).toInt()
            }
            setOnClickListener {
                hideSafetyModal()
                onSafetyChoice(SafetyGateUserChoice.APPROVE_ONCE)
            }
        }

        btnRow.addView(denyBtn)
        btnRow.addView(dryBtn)
        btnRow.addView(approveBtn)

        card.addView(badge)
        card.addView(title)
        card.addView(reason)
        card.addView(btnRow)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            (context.resources.displayMetrics.widthPixels * 0.90f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            dimAmount = 0.45f
        }

        try {
            windowManager.addView(card, params)
            safetyModalView = card
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach safety gate overlay", e)
        }
    }

    private fun hideSafetyModal() {
        safetyModalView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        safetyModalView = null
    }

    private class StageHoloOrbCanvasView(context: Context) : View(context) {
        var stage: HudStage = HudStage.IDLE
        var phase: Float = 0f

        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val badgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val shimmerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val clipCirclePath = Path()
        private val checkPath = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val maxR = minOf(width, height) / 2f
            val density = resources.displayMetrics.density
            val innerLogoR = 27f * density

            when (stage) {
                HudStage.LISTENING -> {
                    // 2 expanding concentric sonar ripple rings around logo (matching Skydive stage 2 in Hologram Blue)
                    val p1 = phase
                    val p2 = (phase + 0.5f) % 1f
                    listOf(p1, p2).forEach { p ->
                        val r = innerLogoR + (maxR - innerLogoR - 2f * density) * p
                        val alpha = ((1f - p) * 195).toInt().coerceIn(0, 255)
                        ringPaint.color = Color.argb(alpha, 56, 189, 248)
                        ringPaint.strokeWidth = (3.2f - 1.5f * p) * density
                        canvas.drawCircle(cx, cy, r, ringPaint)
                    }
                }
                HudStage.THINKING -> {
                    // Diagonal glossy light shimmer sweep across hologram bubble
                    clipCirclePath.reset()
                    clipCirclePath.addCircle(cx, cy, innerLogoR + 2f * density, Path.Direction.CW)
                    canvas.save()
                    canvas.clipPath(clipCirclePath)
                    val offset = (-1.2f + 2.4f * phase) * innerLogoR * 2f
                    shimmerPaint.shader = LinearGradient(
                        cx + offset - innerLogoR,
                        cy - innerLogoR,
                        cx + offset + innerLogoR,
                        cy + innerLogoR,
                        intArrayOf(
                            Color.TRANSPARENT,
                            Color.argb(145, 224, 242, 254),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(0f, 0.5f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(cx, cy, innerLogoR + 2f * density, shimmerPaint)
                    canvas.restore()

                    ringPaint.color = Color.argb(150, 14, 165, 233)
                    ringPaint.strokeWidth = 2.5f * density
                    canvas.drawArc(
                        RectF(cx - innerLogoR - 5f * density, cy - innerLogoR - 5f * density, cx + innerLogoR + 5f * density, cy + innerLogoR + 5f * density),
                        phase * 360f,
                        120f,
                        false,
                        ringPaint
                    )
                }
                HudStage.WORKING -> {
                    // Energized spinning orbital energy arc
                    val arcR = innerLogoR + 6f * density
                    ringPaint.color = Color.argb(210, 37, 99, 235)
                    ringPaint.strokeWidth = 3.2f * density
                    canvas.drawArc(
                        RectF(cx - arcR, cy - arcR, cx + arcR, cy + arcR),
                        phase * 360f,
                        150f,
                        false,
                        ringPaint
                    )
                }
                HudStage.PAUSED -> {
                    drawStageBadge(canvas, cx, cy, density, Color.parseColor("#F59E0B")) {
                        val bW = 2.2f * density
                        val bH = 6.5f * density
                        badgeStrokePaint.strokeWidth = bW
                        canvas.drawLine(cx - 3f * density, cy - bH, cx - 3f * density, cy + bH, badgeStrokePaint)
                        canvas.drawLine(cx + 3f * density, cy - bH, cx + 3f * density, cy + bH, badgeStrokePaint)
                    }
                }
                HudStage.ERROR -> {
                    drawStageBadge(canvas, cx, cy, density, Color.parseColor("#F43F5E")) {
                        badgeStrokePaint.strokeWidth = 2.4f * density
                        canvas.drawLine(cx, cy - 6.5f * density, cx, cy + 1.5f * density, badgeStrokePaint)
                        canvas.drawPoint(cx, cy + 5.8f * density, badgeStrokePaint)
                    }
                }
                HudStage.DONE -> {
                    drawStageBadge(canvas, cx, cy, density, Color.parseColor("#0284C7")) {
                        badgeStrokePaint.strokeWidth = 2.5f * density
                        checkPath.reset()
                        checkPath.moveTo(cx - 5.5f * density, cy + 0.5f * density)
                        checkPath.lineTo(cx - 1.2f * density, cy + 4.8f * density)
                        checkPath.lineTo(cx + 6.2f * density, cy - 4.2f * density)
                        canvas.drawPath(checkPath, badgeStrokePaint)
                    }
                }
                HudStage.IDLE -> Unit
            }
        }

        private inline fun drawStageBadge(
            canvas: Canvas,
            cx: Float,
            cy: Float,
            density: Float,
            bgColor: Int,
            drawSymbol: () -> Unit
        ) {
            badgePaint.color = bgColor
            canvas.drawCircle(cx, cy, 13.5f * density, badgePaint)
            ringPaint.color = Color.WHITE
            ringPaint.strokeWidth = 1.8f * density
            canvas.drawCircle(cx, cy, 13.5f * density, ringPaint)
            drawSymbol()
        }
    }

    private class ReticleOverlayView(context: Context) : View(context) {
        private var visual: TargetReticleVisual? = null

        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f
            pathEffect = DashPathEffect(floatArrayOf(18f, 12f), 0f)
        }
        private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F5FFFFFF")
            style = Paint.Style.FILL
        }
        private val labelBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        private val labelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 34f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        private val noteTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#075985")
            textSize = 30f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        fun updateTarget(target: TargetReticleVisual) {
            visual = target
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val v = visual ?: return
            val accent = when {
                v.isGuide -> Color.parseColor("#0284C7")
                v.isDryRun -> Color.parseColor("#D97706")
                else -> Color.parseColor("#0EA5E9")
            }
            val cx = v.xNorm.coerceIn(0.05f, 0.95f) * width
            val cy = v.yNorm.coerceIn(0.05f, 0.95f) * height

            ringPaint.color = accent
            fillPaint.color = Color.argb(60, Color.red(accent), Color.green(accent), Color.blue(accent))
            linePaint.color = accent
            labelBorderPaint.color = accent

            if (v.isGuide) {
                canvas.drawCircle(cx, cy, 82f, fillPaint)
                canvas.drawCircle(cx, cy, 82f, ringPaint)
            }
            canvas.drawCircle(cx, cy, 56f, fillPaint)
            canvas.drawCircle(cx, cy, 56f, ringPaint)
            canvas.drawCircle(cx, cy, 14f, ringPaint)

            canvas.drawLine(cx - 82f, cy, cx - 32f, cy, ringPaint)
            canvas.drawLine(cx + 32f, cy, cx + 82f, cy, ringPaint)
            canvas.drawLine(cx, cy - 82f, cx, cy - 32f, ringPaint)
            canvas.drawLine(cx, cy + 32f, cx, cy + 82f, ringPaint)

            if (v.endXNorm != null && v.endYNorm != null) {
                val ex = v.endXNorm.coerceIn(0.05f, 0.95f) * width
                val ey = v.endYNorm.coerceIn(0.05f, 0.95f) * height
                canvas.drawLine(cx, cy, ex, ey, linePaint)
                canvas.drawCircle(ex, ey, 16f, ringPaint)
            }

            val tag = when {
                v.isGuide -> "[GUIDE] ${v.label}"
                v.isDryRun -> "[DRY-RUN] ${v.label}"
                else -> v.label
            }
            val noteLine = v.guideNote?.takeIf { v.isGuide && it.isNotBlank() }?.take(62)
            val textW = maxOf(
                labelTextPaint.measureText(tag),
                noteLine?.let { noteTextPaint.measureText(it) } ?: 0f
            )
            val boxH = if (noteLine != null) 104f else 62f
            val boxLeft = (cx - textW / 2f - 24f).coerceIn(24f, (width - textW - 72f).coerceAtLeast(24f))
            val boxTop = if (cy > height * 0.25f) cy - boxH - 84f else cy + 95f
            canvas.drawRoundRect(
                boxLeft,
                boxTop,
                boxLeft + textW + 48f,
                boxTop + boxH,
                18f,
                18f,
                labelBgPaint
            )
            canvas.drawRoundRect(
                boxLeft,
                boxTop,
                boxLeft + textW + 48f,
                boxTop + boxH,
                18f,
                18f,
                labelBorderPaint
            )
            canvas.drawText(tag, boxLeft + 24f, boxTop + 42f, labelTextPaint)
            if (noteLine != null) {
                canvas.drawText(noteLine, boxLeft + 24f, boxTop + 82f, noteTextPaint)
            }
        }
    }

    companion object {
        private const val TAG = "OverlayHudController"
    }
}
