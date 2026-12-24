package com.example.diytvos

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object AiAssistantOverlay {

    private val overlayScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var activeOverlay: View? = null

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var currentSessionId: Long = 0L

    @Volatile
    private var activeRequestId: Long = 0L

    @JvmStatic
    fun dismiss() {
        currentSessionId++
        activeRequestId++
        val job = activeJob
        activeJob = null
        job?.cancel()

        val v = activeOverlay ?: return
        try {
            val parent = v.parent as? ViewGroup
            parent?.removeView(v)
        } catch (_: Exception) {}
        activeOverlay = null
    }

    @JvmStatic
    fun isShowing(): Boolean = activeOverlay != null

    @JvmStatic
    fun show(host: MainActivity, initialQuery: String? = null) {
        dismiss()

        if (!AIEngine.isAiEnabled(host)) {
            host.toast("AI Intelligence is disabled in settings")
            return
        }

        val density = host.resources.displayMetrics.density
        val highContrastTheme = AdaptiveLayoutEngine.isHighContrast(host)
        val reducedMotion = AdaptiveLayoutEngine.isReducedMotion(host)
        val btnCornerRadius = 12f * density

        fun applyFocusScale(v: View, targetScale: Float) {
            if (reducedMotion) {
                v.animate().cancel()
                v.scaleX = targetScale
                v.scaleY = targetScale
            } else {
                v.animate().scaleX(targetScale).scaleY(targetScale).setDuration(150).start()
            }
        }

        fun applyBtnVisual(v: View, hasFocus: Boolean, normalFillColor: Int) {
            val b = v.background as? GradientDrawable
            if (b != null) {
                if (hasFocus) {
                    b.setColor(if (highContrastTheme) Color.argb(235, 37, 99, 235) else Color.argb(215, 37, 99, 235))
                    b.setStroke((2f * density).toInt().coerceAtLeast(1), if (highContrastTheme) Color.WHITE else Color.argb(255, 147, 197, 253))
                    applyFocusScale(v, 1.03f)
                } else {
                    if (highContrastTheme) {
                        b.setColor(Color.BLACK)
                        b.setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.WHITE)
                    } else {
                        b.setColor(normalFillColor)
                        b.setStroke(0, Color.TRANSPARENT)
                    }
                    applyFocusScale(v, 1f)
                }
            }
            HighContrastFocus.applyViewForeground(v, btnCornerRadius, hasFocus)
        }

        fun findFocusableByText(parent: ViewGroup, targetText: String): View? {
            for (i in 0 until parent.childCount) {
                val child = parent.getChildAt(i)
                if (child is TextView && child.isFocusable && child.visibility == View.VISIBLE && child.text?.toString() == targetText) {
                    return child
                }
                if (child is ViewGroup) {
                    val found = findFocusableByText(child, targetText)
                    if (found != null) return found
                }
            }
            return null
        }

        fun findFirstFocusable(parent: ViewGroup): View? {
            for (i in 0 until parent.childCount) {
                val child = parent.getChildAt(i)
                if (child.isFocusable && child.visibility == View.VISIBLE) return child
                if (child is ViewGroup) {
                    val found = findFirstFocusable(child)
                    if (found != null) return found
                }
            }
            return null
        }

        val root = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((36 * density).toInt(), (28 * density).toInt(), (36 * density).toInt(), (28 * density).toInt())
            val bg = GradientDrawable().apply {
                cornerRadius = 24f * density
                if (highContrastTheme) {
                    setColor(Color.BLACK)
                    setStroke((2f * density).toInt().coerceAtLeast(1), Color.WHITE)
                } else {
                    setColor(Color.argb(248, 15, 23, 42))
                    setStroke((1.5f * density).toInt(), Color.argb(90, 59, 130, 246))
                }
            }
            background = bg
            isFocusable = true
            isFocusableInTouchMode = true
        }

        val sv = ScrollView(host).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_ALWAYS
        }

        val content = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, (12 * density).toInt())
        }
        sv.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val titleTv = TextView(host).apply {
            text = "🤖 DIYTVOS AI INTELLIGENCE 3.0"
            ControlPanelOverlay.applyScaledTextSp(this, 19f)
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, (12 * density).toInt())
        }
        content.addView(titleTv)

        val container = FrameLayout(host).apply {
            setBackgroundColor(if (highContrastTheme) Color.argb(230, 0, 0, 0) else Color.argb(180, 0, 0, 0))
            addView(root, FrameLayout.LayoutParams((580 * density).toInt().coerceAtMost(host.screenW - 40), (host.screenH * 0.85f).toInt(), Gravity.CENTER))
            setOnClickListener { dismiss() }
        }
        val sessionAtShow = ++currentSessionId
        var uiInitialized = false

        fun isSessionValid(reqId: Long): Boolean =
            sessionAtShow == currentSessionId &&
                    reqId == activeRequestId &&
                    activeOverlay === container &&
                    !host.isFinishing &&
                    !host.isDestroyed

        fun updateUI() {
            val prevFocusLabel = if (uiInitialized) {
                (content.findFocus() as? TextView)?.text?.toString()
            } else {
                null
            }

            content.removeAllViews()
            content.addView(titleTv)

            val history = AIEngine.getSessionHistory()
            if (history.isNotEmpty()) {
                val histHeader = TextView(host).apply {
                    text = "CONVERSATION SESSION"
                    ControlPanelOverlay.applyScaledTextSp(this, 12f)
                    setTextColor(if (highContrastTheme) Color.WHITE else Color.argb(255, 147, 197, 253))
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, 0, 0, (6 * density).toInt())
                }
                content.addView(histHeader)

                for (msg in history.takeLast(6)) {
                    val isAi = msg.sender == "DIYTVOS AI"
                    val msgCard = LinearLayout(host).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding((16 * density).toInt(), (10 * density).toInt(), (16 * density).toInt(), (10 * density).toInt())
                        val cardBg = GradientDrawable().apply {
                            cornerRadius = 10f * density
                            if (highContrastTheme) {
                                setColor(Color.BLACK)
                                setStroke(
                                    (if (isAi) 2f else 1f).let { (it * density).toInt().coerceAtLeast(1) },
                                    if (isAi) Color.WHITE else 0xFFB0B0B0.toInt()
                                )
                            } else {
                                setColor(if (isAi) Color.argb(60, 37, 99, 235) else Color.argb(40, 255, 255, 255))
                                if (isAi) setStroke((1f * density).toInt(), Color.argb(120, 147, 197, 253))
                            }
                        }
                        background = cardBg

                        val senderTv = TextView(host).apply {
                            text = "${msg.sender} (${msg.timestamp})"
                            ControlPanelOverlay.applyScaledTextSp(this, 11f)
                            setTextColor(
                                if (highContrastTheme) {
                                    if (isAi) Color.WHITE else 0xFFE5E7EB.toInt()
                                } else {
                                    if (isAi) Color.argb(255, 147, 197, 253) else Color.LTGRAY
                                }
                            )
                            setTypeface(null, Typeface.BOLD)
                        }
                        val textTv = TextView(host).apply {
                            text = msg.text
                            ControlPanelOverlay.applyScaledTextSp(this, 14f)
                            setTextColor(Color.WHITE)
                        }
                        addView(senderTv)
                        addView(textTv)
                    }
                    val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = (6 * density).toInt()
                    }
                    content.addView(msgCard, lp)
                }
            }

            val promptHeader = TextView(host).apply {
                text = "SUGGESTED AI PROMPTS"
                ControlPanelOverlay.applyScaledTextSp(this, 12f)
                setTextColor(if (highContrastTheme) Color.WHITE else Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, (14 * density).toInt(), 0, (6 * density).toInt())
            }
            content.addView(promptHeader)

            for (prompt in AIEngine.getSuggestedPrompts().take(5)) {
                val normalFill = Color.argb(45, 255, 255, 255)
                val btn = TextView(host).apply {
                    text = "💬 $prompt"
                    ControlPanelOverlay.applyScaledTextSp(this, 14f)
                    setTextColor(Color.WHITE)
                    setPadding((18 * density).toInt(), (12 * density).toInt(), (18 * density).toInt(), (12 * density).toInt())
                    isFocusable = true
                    isFocusableInTouchMode = true

                    val btnBg = GradientDrawable().apply {
                        cornerRadius = btnCornerRadius
                        if (highContrastTheme) {
                            setColor(Color.BLACK)
                            setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.WHITE)
                        } else {
                            setColor(normalFill)
                        }
                    }
                    background = btnBg

                    setOnClickListener {
                        titleTv.text = "🤖 Processing \"$prompt\"..."
                        activeJob?.cancel()
                        val reqId = ++activeRequestId
                        activeJob = overlayScope.launch {
                            val res = try {
                                AIEngine.processQuery(host, prompt)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Exception) {
                                null
                            }
                            if (!isSessionValid(reqId)) return@launch
                            if (res != null) {
                                res.intentAction?.run()
                                if (!isSessionValid(reqId)) return@launch
                            }
                            updateUI()
                        }
                    }

                    setOnFocusChangeListener { v, hasFocus ->
                        applyBtnVisual(v, hasFocus, normalFill)
                    }
                }
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = (6 * density).toInt()
                }
                content.addView(btn, lp)
            }

            val actionsHeader = TextView(host).apply {
                text = "ACTIONS"
                ControlPanelOverlay.applyScaledTextSp(this, 12f)
                setTextColor(if (highContrastTheme) Color.WHITE else Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, (14 * density).toInt(), 0, (6 * density).toInt())
            }
            content.addView(actionsHeader)

            val micNormalFill = Color.argb(70, 37, 99, 235)
            val micBtn = TextView(host).apply {
                text = "🎙️ Speak Command (Voice Assistant)"
                ControlPanelOverlay.applyScaledTextSp(this, 14f)
                setTextColor(Color.WHITE)
                setPadding((18 * density).toInt(), (12 * density).toInt(), (18 * density).toInt(), (12 * density).toInt())
                isFocusable = true
                isFocusableInTouchMode = true
                val btnBg = GradientDrawable().apply {
                    cornerRadius = btnCornerRadius
                    if (highContrastTheme) {
                        setColor(Color.BLACK)
                        setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.WHITE)
                    } else {
                        setColor(micNormalFill)
                    }
                }
                background = btnBg
                setOnClickListener {
                    dismiss()
                    VoiceAssistantOverlay.show(host)
                }
                setOnFocusChangeListener { v, hasFocus ->
                    applyBtnVisual(v, hasFocus, micNormalFill)
                }
            }
            content.addView(micBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (6 * density).toInt() })

            val closeNormalFill = Color.argb(45, 255, 255, 255)
            val closeBtn = TextView(host).apply {
                text = "Close Assistant"
                ControlPanelOverlay.applyScaledTextSp(this, 14f)
                setTextColor(Color.WHITE)
                setPadding((18 * density).toInt(), (12 * density).toInt(), (18 * density).toInt(), (12 * density).toInt())
                isFocusable = true
                isFocusableInTouchMode = true
                val btnBg = GradientDrawable().apply {
                    cornerRadius = btnCornerRadius
                    if (highContrastTheme) {
                        setColor(Color.BLACK)
                        setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.WHITE)
                    } else {
                        setColor(closeNormalFill)
                    }
                }
                background = btnBg
                setOnClickListener { dismiss() }
                setOnFocusChangeListener { v, hasFocus ->
                    applyBtnVisual(v, hasFocus, closeNormalFill)
                }
            }
            content.addView(closeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (6 * density).toInt() })

            if (uiInitialized && container.isAttachedToWindow) {
                val target = (if (!prevFocusLabel.isNullOrEmpty()) findFocusableByText(content, prevFocusLabel) else null)
                    ?: findFirstFocusable(content)
                target?.requestFocus()
            }
            uiInitialized = true
        }

        updateUI()

        root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        host.addContentView(container, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        activeOverlay = container
        (findFirstFocusable(content) ?: container).requestFocus()

        if (!initialQuery.isNullOrEmpty()) {
            titleTv.text = "🤖 Processing \"$initialQuery\"..."
            activeJob?.cancel()
            val reqId = ++activeRequestId
            activeJob = overlayScope.launch {
                val res = try {
                    AIEngine.processQuery(host, initialQuery)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    null
                }
                if (!isSessionValid(reqId)) return@launch
                if (res != null) {
                    res.intentAction?.run()
                    if (!isSessionValid(reqId)) return@launch
                }
                updateUI()
            }
        }
    }
}
