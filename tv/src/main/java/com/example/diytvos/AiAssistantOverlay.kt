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

        val root = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((36 * density).toInt(), (28 * density).toInt(), (36 * density).toInt(), (28 * density).toInt())
            val bg = GradientDrawable().apply {
                cornerRadius = 24f * density
                setColor(Color.argb(248, 15, 23, 42))
                setStroke((1.5f * density).toInt(), Color.argb(90, 59, 130, 246))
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
            textSize = 19f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, (12 * density).toInt())
        }
        content.addView(titleTv)

        val container = FrameLayout(host).apply {
            setBackgroundColor(Color.argb(180, 0, 0, 0))
            addView(root, FrameLayout.LayoutParams((580 * density).toInt().coerceAtMost(host.screenW - 40), (host.screenH * 0.85f).toInt(), Gravity.CENTER))
            setOnClickListener { dismiss() }
        }
        val sessionAtShow = ++currentSessionId

        fun isSessionValid(reqId: Long): Boolean =
            sessionAtShow == currentSessionId &&
                    reqId == activeRequestId &&
                    activeOverlay === container &&
                    !host.isFinishing &&
                    !host.isDestroyed

        fun updateUI() {
            content.removeAllViews()
            content.addView(titleTv)

            val history = AIEngine.getSessionHistory()
            if (history.isNotEmpty()) {
                val histHeader = TextView(host).apply {
                    text = "CONVERSATION SESSION"
                    textSize = 12f
                    setTextColor(Color.argb(255, 147, 197, 253))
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
                            setColor(if (isAi) Color.argb(60, 37, 99, 235) else Color.argb(40, 255, 255, 255))
                            if (isAi) setStroke((1f * density).toInt(), Color.argb(120, 147, 197, 253))
                        }
                        background = cardBg

                        val senderTv = TextView(host).apply {
                            text = "${msg.sender} (${msg.timestamp})"
                            textSize = 11f
                            setTextColor(if (isAi) Color.argb(255, 147, 197, 253) else Color.LTGRAY)
                            setTypeface(null, Typeface.BOLD)
                        }
                        val textTv = TextView(host).apply {
                            text = msg.text
                            textSize = 14f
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
                textSize = 12f
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, (14 * density).toInt(), 0, (6 * density).toInt())
            }
            content.addView(promptHeader)

            for (prompt in AIEngine.getSuggestedPrompts().take(5)) {
                val btn = TextView(host).apply {
                    text = "💬 $prompt"
                    textSize = 14f
                    setTextColor(Color.WHITE)
                    setPadding((18 * density).toInt(), (12 * density).toInt(), (18 * density).toInt(), (12 * density).toInt())
                    isFocusable = true
                    isFocusableInTouchMode = true

                    val btnBg = GradientDrawable().apply {
                        cornerRadius = 12f * density
                        setColor(Color.argb(45, 255, 255, 255))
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
                        val b = v.background as? GradientDrawable
                        if (b != null) {
                            if (hasFocus) {
                                b.setColor(Color.argb(210, 37, 99, 235))
                                b.setStroke((2f * density).toInt(), Color.argb(255, 147, 197, 253))
                                v.animate().scaleX(1.03f).scaleY(1.03f).setDuration(150).start()
                            } else {
                                b.setColor(Color.argb(45, 255, 255, 255))
                                b.setStroke(0, Color.TRANSPARENT)
                                v.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                            }
                        }
                    }
                }
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = (6 * density).toInt()
                }
                content.addView(btn, lp)
            }

            val actionsHeader = TextView(host).apply {
                text = "ACTIONS"
                textSize = 12f
                setTextColor(Color.argb(255, 147, 197, 253))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, (14 * density).toInt(), 0, (6 * density).toInt())
            }
            content.addView(actionsHeader)

            val micBtn = TextView(host).apply {
                text = "🎙️ Speak Command (Voice Assistant)"
                textSize = 14f
                setTextColor(Color.WHITE)
                setPadding((18 * density).toInt(), (12 * density).toInt(), (18 * density).toInt(), (12 * density).toInt())
                isFocusable = true
                isFocusableInTouchMode = true
                val btnBg = GradientDrawable().apply {
                    cornerRadius = 12f * density
                    setColor(Color.argb(70, 37, 99, 235))
                }
                background = btnBg
                setOnClickListener {
                    dismiss()
                    VoiceAssistantOverlay.show(host)
                }
                setOnFocusChangeListener { v, hasFocus ->
                    val b = v.background as? GradientDrawable
                    if (b != null) {
                        if (hasFocus) {
                            b.setColor(Color.argb(220, 37, 99, 235))
                            b.setStroke((2f * density).toInt(), Color.argb(255, 147, 197, 253))
                            v.animate().scaleX(1.03f).scaleY(1.03f).setDuration(150).start()
                        } else {
                            b.setColor(Color.argb(70, 37, 99, 235))
                            b.setStroke(0, Color.TRANSPARENT)
                            v.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                        }
                    }
                }
            }
            content.addView(micBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (6 * density).toInt() })

            val closeBtn = TextView(host).apply {
                text = "Close Assistant"
                textSize = 14f
                setTextColor(Color.WHITE)
                setPadding((18 * density).toInt(), (12 * density).toInt(), (18 * density).toInt(), (12 * density).toInt())
                isFocusable = true
                isFocusableInTouchMode = true
                val btnBg = GradientDrawable().apply {
                    cornerRadius = 12f * density
                    setColor(Color.argb(45, 255, 255, 255))
                }
                background = btnBg
                setOnClickListener { dismiss() }
                setOnFocusChangeListener { v, hasFocus ->
                    val b = v.background as? GradientDrawable
                    if (b != null) {
                        if (hasFocus) {
                            b.setColor(Color.argb(210, 37, 99, 235))
                            b.setStroke((2f * density).toInt(), Color.argb(255, 147, 197, 253))
                            v.animate().scaleX(1.03f).scaleY(1.03f).setDuration(150).start()
                        } else {
                            b.setColor(Color.argb(45, 255, 255, 255))
                            b.setStroke(0, Color.TRANSPARENT)
                            v.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                        }
                    }
                }
            }
            content.addView(closeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (6 * density).toInt() })
        }

        updateUI()

        root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        host.addContentView(container, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        activeOverlay = container
        container.requestFocus()
        root.getChildAt(0)?.requestFocus()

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
