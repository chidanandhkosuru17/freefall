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
import com.example.model.HologramTheme
import com.example.model.HudStage
import com.example.model.SafetyGateRequest
import com.example.model.SafetyGateUserChoice
import com.example.model.SpeakingAudioState
import com.example.model.TargetReticleVisual
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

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
    private var waveformView: SpeakingWaveformView? = null
    private var hudParams: WindowManager.LayoutParams? = null
    private var hudAnimator: ValueAnimator? = null
    private var activeStage: HudStage = HudStage.IDLE
    private var activeTheme: HologramTheme = HologramTheme.HOLOGRAM_BLUE
    private var activeSpeakingState: SpeakingAudioState = SpeakingAudioState()
    private var lastIsDryRun: Boolean = false
    private var lastStatus: AgentStatus = AgentStatus.Idle

    private var reticleView: ReticleOverlayView? = null
    private var safetyModalView: LinearLayout? = null

    private data class OverlayThemeColors(
        val primaryInt: Int,
        val glowInt: Int,
        val accentInt: Int,
        val deepInt: Int,
        val shimmerTintInt: Int,
        val pillBgInt: Int,
        val pillBorderInt: Int
    )

    private fun colorsFor(theme: HologramTheme): OverlayThemeColors = when (theme) {
        HologramTheme.HOLOGRAM_BLUE -> OverlayThemeColors(
            primaryInt = Color.parseColor("#0284C7"),
            glowInt = Color.parseColor("#0EA5E9"),
            accentInt = Color.parseColor("#38BDF8"),
            deepInt = Color.parseColor("#2563EB"),
            shimmerTintInt = Color.argb(145, 224, 242, 254),
            pillBgInt = Color.parseColor("#EC0F172A"),
            pillBorderInt = Color.parseColor("#6638BDF8")
        )
        HologramTheme.ARC_REACTOR_GOLD -> OverlayThemeColors(
            primaryInt = Color.parseColor("#B45309"),
            glowInt = Color.parseColor("#F59E0B"),
            accentInt = Color.parseColor("#FBBF24"),
            deepInt = Color.parseColor("#D97706"),
            shimmerTintInt = Color.argb(155, 254, 243, 199),
            pillBgInt = Color.parseColor("#EC1C1407"),
            pillBorderInt = Color.parseColor("#66FBBF24")
        )
        HologramTheme.QUANTUM_CYAN -> OverlayThemeColors(
            primaryInt = Color.parseColor("#0E7490"),
            glowInt = Color.parseColor("#06B6D4"),
            accentInt = Color.parseColor("#22D3EE"),
            deepInt = Color.parseColor("#0891B2"),
            shimmerTintInt = Color.argb(150, 207, 250, 254),
            pillBgInt = Color.parseColor("#EC071E24"),
            pillBorderInt = Color.parseColor("#6622D3EE")
        )
        HologramTheme.STELLAR_CRIMSON -> OverlayThemeColors(
            primaryInt = Color.parseColor("#B91C1C"),
            glowInt = Color.parseColor("#EF4444"),
            accentInt = Color.parseColor("#FB7185"),
            deepInt = Color.parseColor("#DC2626"),
            shimmerTintInt = Color.argb(150, 254, 226, 226),
            pillBgInt = Color.parseColor("#EC22090D"),
            pillBorderInt = Color.parseColor("#66FB7185")
        )
    }

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)

    fun updateTheme(theme: HologramTheme) {
        if (activeTheme == theme) return
        activeTheme = theme
        mainHandler.post {
            val colors = colorsFor(theme)
            stageOrbView?.apply {
                this.themeColors = colors
                invalidate()
            }
            waveformView?.apply {
                this.themeColors = colors
                invalidate()
            }
            reticleView?.apply {
                this.themeColors = colors
                invalidate()
            }
            (pillContainerView?.background as? GradientDrawable)?.apply {
                val density = context.resources.displayMetrics.density
                setColor(colors.pillBgInt)
                setStroke((1.2f * density).toInt(), colors.pillBorderInt)
            }
            if (hudRootView != null) {
                updateHudStageVisuals(lastStatus, lastStatus.toHudStage(), lastIsDryRun)
            }
        }
    }

    fun updateSpeakingAudio(speakingState: SpeakingAudioState) {
        activeSpeakingState = speakingState
        if (speakingState.isSpeaking && !canDrawOverlays()) return
        mainHandler.post {
            if (speakingState.isSpeaking && canDrawOverlays()) {
                ensureHudAttached()
            }
            val colors = colorsFor(activeTheme)
            stageOrbView?.let { sv ->
                sv.themeColors = colors
                sv.speakingState = speakingState
                sv.invalidate()
            }
            waveformView?.let { wv ->
                wv.themeColors = colors
                wv.updateWave(speakingState)
                wv.visibility = if (speakingState.isSpeaking) View.VISIBLE else View.GONE
            }
            if (hudRootView != null) {
                if (speakingState.isSpeaking) {
                    pillContainerView?.visibility = View.VISIBLE
                    if (lastStatus is AgentStatus.Idle) {
                        pillLabelView?.text = "Speaking"
                        (pillDotView?.background as? GradientDrawable)?.setColor(colors.accentInt)
                    }
                    val ampScale = 1.0f + 0.06f * speakingState.amplitude
                    logoBubbleView?.scaleX = ampScale
                    logoBubbleView?.scaleY = ampScale
                } else {
                    updateHudStageVisuals(lastStatus, lastStatus.toHudStage(), lastIsDryRun)
                }
            }
        }
    }

    fun showOrUpdateHud(status: AgentStatus, isDryRun: Boolean) {
        lastStatus = status
        lastIsDryRun = isDryRun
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
            waveformView = null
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

        val themeColors = colorsFor(activeTheme)
        val stageCanvas = StageHoloOrbCanvasView(context).apply {
            this.themeColors = themeColors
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
                setStroke((2.5f * density).toInt(), themeColors.glowInt)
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
                setColor(themeColors.pillBgInt)
                setStroke((1.2f * density).toInt(), themeColors.pillBorderInt)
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
                setColor(themeColors.accentInt)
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

        val waveView = SpeakingWaveformView(context).apply {
            this.themeColors = themeColors
            visibility = if (activeSpeakingState.isSpeaking) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                (44 * density).toInt(),
                (18 * density).toInt()
            ).apply {
                marginStart = (8 * density).toInt()
            }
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
        pill.addView(waveView)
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
            waveformView = waveView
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
        val wave = waveformView
        val density = context.resources.displayMetrics.density

        activeStage = stage
        val colors = colorsFor(activeTheme)
        stageView.themeColors = colors
        stageView.stage = stage
        stageView.speakingState = activeSpeakingState
        wave?.themeColors = colors
        wave?.visibility = if (activeSpeakingState.isSpeaking) View.VISIBLE else View.GONE

        val ringColor = when (stage) {
            HudStage.IDLE -> if (isDryRun) Color.parseColor("#D97706") else colors.glowInt
            HudStage.LISTENING -> colors.accentInt
            HudStage.THINKING -> colors.glowInt
            HudStage.WORKING -> if (isDryRun) Color.parseColor("#F59E0B") else colors.deepInt
            HudStage.PAUSED -> Color.parseColor("#F59E0B")
            HudStage.ERROR -> Color.parseColor("#F43F5E")
            HudStage.DONE -> colors.glowInt
        }

        val dotColor = when (stage) {
            HudStage.IDLE -> colors.glowInt
            HudStage.LISTENING -> colors.accentInt
            HudStage.THINKING -> colors.accentInt
            HudStage.WORKING -> if (isDryRun) Color.parseColor("#F59E0B") else colors.accentInt
            HudStage.PAUSED -> Color.parseColor("#F59E0B")
            HudStage.ERROR -> Color.parseColor("#F43F5E")
            HudStage.DONE -> Color.parseColor("#10B981")
        }

        (bubble.background as? GradientDrawable)?.setStroke(
            (if (stage == HudStage.IDLE && !activeSpeakingState.isSpeaking) 2.5f else 3.2f * density).toInt(),
            ringColor
        )
        (dot.background as? GradientDrawable)?.setColor(dotColor)
        (pill.background as? GradientDrawable)?.apply {
            setColor(colors.pillBgInt)
            setStroke((1.2f * density).toInt(), colors.pillBorderInt)
        }

        if (stage == HudStage.IDLE && !activeSpeakingState.isSpeaking) {
            pill.visibility = View.GONE
            stopHudAnimator()
            stageView.phase = 0f
            stageView.invalidate()
            return
        }

        pill.visibility = View.VISIBLE
        label.text = when {
            status is AgentStatus.Idle && activeSpeakingState.isSpeaking -> "Speaking"
            status is AgentStatus.Listening -> status.partialTranscript.takeIf { it.isNotBlank() } ?: "Listening"
            status is AgentStatus.Observing -> "Thinking"
            status is AgentStatus.Thinking -> "Thinking"
            status is AgentStatus.Acting -> "Working"
            status is AgentStatus.DryRunPreview -> if (status.reticle?.isGuide == true) "Guiding" else "Working"
            status is AgentStatus.AwaitingSafety || status is AgentStatus.Halted -> "Paused"
            status is AgentStatus.Error -> status.message.take(26)
            status is AgentStatus.Completed -> if (activeSpeakingState.isSpeaking) "Speaking" else "Done"
            else -> ""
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
        val colors = colorsFor(activeTheme)
        if (existing != null) {
            existing.themeColors = colors
            existing.updateTarget(visual)
            return
        }
        val view = ReticleOverlayView(context).apply {
            this.themeColors = colors
            updateTarget(visual)
        }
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
            setBackgroundColor(colorsFor(activeTheme).primaryInt)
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

    private class SpeakingWaveformView(context: Context) : View(context) {
        var themeColors: OverlayThemeColors = OverlayThemeColors(
            primaryInt = Color.parseColor("#0284C7"),
            glowInt = Color.parseColor("#0EA5E9"),
            accentInt = Color.parseColor("#38BDF8"),
            deepInt = Color.parseColor("#2563EB"),
            shimmerTintInt = Color.argb(145, 224, 242, 254),
            pillBgInt = Color.parseColor("#EC0F172A"),
            pillBorderInt = Color.parseColor("#6638BDF8")
        )
        private var state: SpeakingAudioState = SpeakingAudioState()
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            strokeCap = Paint.Cap.ROUND
        }

        fun updateWave(newState: SpeakingAudioState) {
            state = newState
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val bands = if (state.bands.isNotEmpty()) state.bands else SpeakingAudioState.DEFAULT_WAVE_BANDS
            val count = bands.size
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val slotW = w / count
            val barW = (slotW * 0.56f).coerceAtLeast(2f)
            val cy = h / 2f
            val maxBarH = h * 0.92f
            val minBarH = h * 0.22f

            bands.forEachIndexed { idx, level ->
                val norm = level.coerceIn(0.12f, 1.0f)
                val barH = minBarH + (maxBarH - minBarH) * norm
                val left = idx * slotW + (slotW - barW) / 2f
                val top = cy - barH / 2f
                val bottom = cy + barH / 2f
                barPaint.color = if (norm > 0.62f) {
                    themeColors.accentInt
                } else {
                    themeColors.glowInt
                }
                barPaint.alpha = (180 + (75 * norm)).toInt().coerceIn(160, 255)
                val r = barW / 2f
                canvas.drawRoundRect(left, top, left + barW, bottom, r, r, barPaint)
            }
        }
    }

    private class StageHoloOrbCanvasView(context: Context) : View(context) {
        var stage: HudStage = HudStage.IDLE
        var phase: Float = 0f
        var speakingState: SpeakingAudioState = SpeakingAudioState()
        var themeColors: OverlayThemeColors = OverlayThemeColors(
            primaryInt = Color.parseColor("#0284C7"),
            glowInt = Color.parseColor("#0EA5E9"),
            accentInt = Color.parseColor("#38BDF8"),
            deepInt = Color.parseColor("#2563EB"),
            shimmerTintInt = Color.argb(145, 224, 242, 254),
            pillBgInt = Color.parseColor("#EC0F172A"),
            pillBorderInt = Color.parseColor("#6638BDF8")
        )

        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val waveBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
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

            if (speakingState.isSpeaking) {
                drawSpeakingOrbEqualizer(canvas, cx, cy, innerLogoR, maxR, density)
            }

            when (stage) {
                HudStage.LISTENING -> {
                    val p1 = phase
                    val p2 = (phase + 0.5f) % 1f
                    listOf(p1, p2).forEach { p ->
                        val r = innerLogoR + (maxR - innerLogoR - 2f * density) * p
                        val alpha = ((1f - p) * 195).toInt().coerceIn(0, 255)
                        ringPaint.color = Color.argb(
                            alpha,
                            Color.red(themeColors.accentInt),
                            Color.green(themeColors.accentInt),
                            Color.blue(themeColors.accentInt)
                        )
                        ringPaint.strokeWidth = (3.2f - 1.5f * p) * density
                        canvas.drawCircle(cx, cy, r, ringPaint)
                    }
                }
                HudStage.THINKING -> {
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
                            themeColors.shimmerTintInt,
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(0f, 0.5f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(cx, cy, innerLogoR + 2f * density, shimmerPaint)
                    canvas.restore()

                    ringPaint.color = Color.argb(
                        150,
                        Color.red(themeColors.glowInt),
                        Color.green(themeColors.glowInt),
                        Color.blue(themeColors.glowInt)
                    )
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
                    val arcR = innerLogoR + 6f * density
                    ringPaint.color = Color.argb(
                        210,
                        Color.red(themeColors.deepInt),
                        Color.green(themeColors.deepInt),
                        Color.blue(themeColors.deepInt)
                    )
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
                    if (!speakingState.isSpeaking) {
                        drawStageBadge(canvas, cx, cy, density, themeColors.primaryInt) {
                            badgeStrokePaint.strokeWidth = 2.5f * density
                            checkPath.reset()
                            checkPath.moveTo(cx - 5.5f * density, cy + 0.5f * density)
                            checkPath.lineTo(cx - 1.2f * density, cy + 4.8f * density)
                            checkPath.lineTo(cx + 6.2f * density, cy - 4.2f * density)
                            canvas.drawPath(checkPath, badgeStrokePaint)
                        }
                    }
                }
                HudStage.IDLE -> Unit
            }
        }

        private fun drawSpeakingOrbEqualizer(
            canvas: Canvas,
            cx: Float,
            cy: Float,
            innerLogoR: Float,
            maxR: Float,
            density: Float
        ) {
            val bands = if (speakingState.bands.isNotEmpty()) {
                speakingState.bands
            } else {
                SpeakingAudioState.DEFAULT_WAVE_BANDS
            }
            val rayCount = 18
            val baseR = innerLogoR + 3.5f * density
            val maxExt = (maxR - baseR - 2f * density).coerceAtLeast(4f * density)

            waveBarPaint.strokeWidth = 2.4f * density
            for (i in 0 until rayCount) {
                val bandLevel = bands[i % bands.size].coerceIn(0.12f, 1f)
                val angle = (i.toDouble() / rayCount) * 2.0 * PI
                val cosA = cos(angle).toFloat()
                val sinA = sin(angle).toFloat()
                val startR = baseR
                val endR = baseR + (2.5f * density) + maxExt * bandLevel

                waveBarPaint.color = Color.argb(
                    (175 + (80 * bandLevel)).toInt().coerceIn(140, 255),
                    Color.red(themeColors.accentInt),
                    Color.green(themeColors.accentInt),
                    Color.blue(themeColors.accentInt)
                )
                canvas.drawLine(
                    cx + cosA * startR,
                    cy + sinA * startR,
                    cx + cosA * endR,
                    cy + sinA * endR,
                    waveBarPaint
                )
            }

            ringPaint.color = Color.argb(
                (100 + 120 * speakingState.amplitude).toInt().coerceIn(90, 230),
                Color.red(themeColors.glowInt),
                Color.green(themeColors.glowInt),
                Color.blue(themeColors.glowInt)
            )
            ringPaint.strokeWidth = 2.0f * density
            canvas.drawCircle(cx, cy, baseR - 1f * density, ringPaint)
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
        var themeColors: OverlayThemeColors = OverlayThemeColors(
            primaryInt = Color.parseColor("#0284C7"),
            glowInt = Color.parseColor("#0EA5E9"),
            accentInt = Color.parseColor("#38BDF8"),
            deepInt = Color.parseColor("#2563EB"),
            shimmerTintInt = Color.argb(145, 224, 242, 254),
            pillBgInt = Color.parseColor("#EC0F172A"),
            pillBorderInt = Color.parseColor("#6638BDF8")
        )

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
                v.isGuide -> themeColors.primaryInt
                v.isDryRun -> Color.parseColor("#D97706")
                else -> themeColors.glowInt
            }
            noteTextPaint.color = themeColors.primaryInt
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
