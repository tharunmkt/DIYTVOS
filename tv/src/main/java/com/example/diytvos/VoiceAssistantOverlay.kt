package com.example.diytvos

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

object VoiceAssistantOverlay {

    private const val TAG = "DIYTVOS_VoiceOverlay"
    const val REQ_RECORD_AUDIO = 101

    private var activeOverlay: View? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var currentSessionId: Long = 0L

    @Volatile
    private var pendingPermissionSessionId: Long = 0L

    @Volatile
    private var pendingInitialQuery: String? = null

    @JvmStatic
    fun dismiss() {
        currentSessionId++ // Invalidate any in-flight listener callbacks
        pendingPermissionSessionId = 0L
        pendingInitialQuery = null
        try {
            speechRecognizer?.stopListening()
        } catch (_: Exception) {}
        try {
            speechRecognizer?.cancel()
        } catch (_: Exception) {}
        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {}
        speechRecognizer = null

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

        if (!VoiceAssistantEngine.isVoiceEnabled(host)) {
            host.toast("Voice Assistant is disabled in settings")
            return
        }

        val hasMicPermission = ContextCompat.checkSelfPermission(host, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!hasMicPermission) {
            val reqGen = ++currentSessionId
            pendingPermissionSessionId = reqGen
            pendingInitialQuery = initialQuery
            host.toast("Microphone permission required for Voice Assistant")
            try {
                host.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO)
            } catch (_: Exception) {
                if (pendingPermissionSessionId == reqGen) {
                    pendingPermissionSessionId = 0L
                    pendingInitialQuery = null
                }
            }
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

        val root = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((40 * density).toInt(), (32 * density).toInt(), (40 * density).toInt(), (32 * density).toInt())
            val bg = GradientDrawable().apply {
                cornerRadius = 28f * density
                if (highContrastTheme) {
                    setColor(Color.BLACK)
                    setStroke((2f * density).toInt().coerceAtLeast(1), Color.WHITE)
                } else {
                    setColor(Color.argb(245, 15, 23, 42))
                    setStroke((1.5f * density).toInt(), Color.argb(80, 59, 130, 246))
                }
            }
            background = bg
            isFocusable = true
            isFocusableInTouchMode = true
        }

        val micIcon = ImageView(host).apply {
            val b = Glyphs.get("search", (36 * density).toInt(), Color.WHITE)
            setImageBitmap(b)
            setPadding(0, 0, 0, (12 * density).toInt())
        }
        root.addView(micIcon)

        val statusTv = TextView(host).apply {
            text = "Listening via system speech engine..."
            ControlPanelOverlay.applyScaledTextSp(this, 18f)
            setTextColor(if (highContrastTheme) Color.WHITE else Color.argb(255, 147, 197, 253))
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        root.addView(statusTv)

        val transcriptTv = TextView(host).apply {
            text = initialQuery ?: "Speak a command (e.g., \"Open YouTube\", \"Go Home\", \"Find action movies\")"
            ControlPanelOverlay.applyScaledTextSp(this, 15f)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, (12 * density).toInt(), 0, (16 * density).toInt())
        }
        root.addView(transcriptTv)

        val actionRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        fun applyBtnVisual(v: View, hasFocus: Boolean) {
            val b = v.background as? GradientDrawable
            if (b != null) {
                if (hasFocus) {
                    b.setColor(if (highContrastTheme) Color.argb(235, 37, 99, 235) else Color.argb(210, 37, 99, 235))
                    b.setStroke((2f * density).toInt().coerceAtLeast(1), if (highContrastTheme) Color.WHITE else Color.argb(255, 147, 197, 253))
                    applyFocusScale(v, 1.04f)
                } else {
                    if (highContrastTheme) {
                        b.setColor(Color.BLACK)
                        b.setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.WHITE)
                    } else {
                        b.setColor(Color.argb(50, 255, 255, 255))
                        b.setStroke(0, Color.TRANSPARENT)
                    }
                    applyFocusScale(v, 1f)
                }
            }
            HighContrastFocus.applyViewForeground(v, btnCornerRadius, hasFocus)
        }

        val retryBtn = TextView(host).apply {
            id = View.generateViewId()
            text = "Retry"
            ControlPanelOverlay.applyScaledTextSp(this, 14f)
            setTextColor(Color.WHITE)
            setPadding((20 * density).toInt(), (10 * density).toInt(), (20 * density).toInt(), (10 * density).toInt())
            isFocusable = true
            isFocusableInTouchMode = true

            val btnBg = GradientDrawable().apply {
                cornerRadius = btnCornerRadius
                if (highContrastTheme) {
                    setColor(Color.BLACK)
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.WHITE)
                } else {
                    setColor(Color.argb(50, 255, 255, 255))
                }
            }
            background = btnBg

            setOnFocusChangeListener { v, hasFocus ->
                applyBtnVisual(v, hasFocus)
            }
        }

        val closeBtn = TextView(host).apply {
            id = View.generateViewId()
            text = "Cancel"
            ControlPanelOverlay.applyScaledTextSp(this, 14f)
            setTextColor(Color.WHITE)
            setPadding((20 * density).toInt(), (10 * density).toInt(), (20 * density).toInt(), (10 * density).toInt())
            isFocusable = true
            isFocusableInTouchMode = true

            val btnBg = GradientDrawable().apply {
                cornerRadius = btnCornerRadius
                if (highContrastTheme) {
                    setColor(Color.BLACK)
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.WHITE)
                } else {
                    setColor(Color.argb(50, 255, 255, 255))
                }
            }
            background = btnBg

            setOnClickListener { dismiss() }
            setOnFocusChangeListener { v, hasFocus ->
                applyBtnVisual(v, hasFocus)
            }
        }

        retryBtn.nextFocusLeftId = retryBtn.id
        retryBtn.nextFocusRightId = closeBtn.id
        retryBtn.nextFocusUpId = retryBtn.id
        retryBtn.nextFocusDownId = retryBtn.id

        closeBtn.nextFocusLeftId = retryBtn.id
        closeBtn.nextFocusRightId = closeBtn.id
        closeBtn.nextFocusUpId = closeBtn.id
        closeBtn.nextFocusDownId = closeBtn.id

        val horizontalKeyListener = View.OnKeyListener { view, keyCode, event ->
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        val target = if (view.id == retryBtn.id && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                            closeBtn
                        } else if (view.id == closeBtn.id && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                            retryBtn
                        } else {
                            null
                        }
                        if (target != null && target.isAttachedToWindow && target.isFocusable && target.isEnabled && target.visibility == View.VISIBLE) {
                            target.requestFocus()
                        }
                    }
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN -> true
                else -> false
            }
        }
        retryBtn.setOnKeyListener(horizontalKeyListener)
        closeBtn.setOnKeyListener(horizontalKeyListener)

        actionRow.addView(retryBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = (12 * density).toInt() })
        actionRow.addView(closeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(actionRow)

        val container = FrameLayout(host).apply {
            setBackgroundColor(if (highContrastTheme) Color.argb(230, 0, 0, 0) else Color.argb(160, 0, 0, 0))
            addView(root, FrameLayout.LayoutParams((520 * density).toInt().coerceAtMost(host.screenW - 40), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            setOnClickListener { dismiss() }
        }

        fun applyMicScale(targetScale: Float, durationMs: Long) {
            if (reducedMotion) {
                micIcon.animate().cancel()
                micIcon.scaleX = targetScale
                micIcon.scaleY = targetScale
            } else {
                micIcon.animate().scaleX(targetScale).scaleY(targetScale).setDuration(durationMs).start()
            }
        }

        fun startListening() {
            val sessionAtStart = ++currentSessionId
            try {
                if (speechRecognizer != null) {
                    try { speechRecognizer?.stopListening() } catch (_: Exception) {}
                    try { speechRecognizer?.cancel() } catch (_: Exception) {}
                    try { speechRecognizer?.destroy() } catch (_: Exception) {}
                    speechRecognizer = null
                }

                if (ContextCompat.checkSelfPermission(host, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    statusTv.text = "Microphone permission required"
                    transcriptTv.text = "Grant microphone permission to use Voice Assistant."
                    return
                }

                if (!SpeechRecognizer.isRecognitionAvailable(host)) {
                    statusTv.text = "Voice recognition unavailable on this device."
                    transcriptTv.text = "Install or enable a compatible speech recognition service."
                    return
                }

                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(host)

                speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                    private fun isSessionValid(): Boolean = currentSessionId == sessionAtStart && activeOverlay === container

                    override fun onReadyForSpeech(params: Bundle?) {
                        if (!isSessionValid()) return
                        statusTv.text = "Listening..."
                        applyMicScale(1.15f, 300L)
                    }

                    override fun onBeginningOfSpeech() {
                        if (!isSessionValid()) return
                        statusTv.text = "Processing speech..."
                    }

                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {
                        if (!isSessionValid()) return
                        statusTv.text = "Executing command..."
                        applyMicScale(1f, 200L)
                    }

                    override fun onError(error: Int) {
                        if (!isSessionValid()) return
                        val (symbolic, userMessage) = describeSpeechError(error)
                        Log.w(TAG, "SpeechRecognizer onError: code=$error ($symbolic)")
                        statusTv.text = userMessage
                        transcriptTv.text = "Tap Retry or press Back to close"
                        applyMicScale(1f, 200L)
                    }

                    override fun onResults(results: Bundle?) {
                        if (!isSessionValid()) return
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val spoken = matches?.firstOrNull().orEmpty()
                        if (spoken.isNotEmpty()) {
                            transcriptTv.text = "\"$spoken\""
                            val cmd = VoiceAssistantEngine.parseCommand(host, spoken)
                            val feedback = VoiceAssistantEngine.executeCommand(host, cmd)
                            statusTv.text = feedback
                            host.handler.postDelayed({
                                if (isSessionValid()) dismiss()
                            }, 1800L)
                        } else {
                            statusTv.text = "No speech detected"
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        if (!isSessionValid()) return
                        val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val partial = matches?.firstOrNull().orEmpty()
                        if (partial.isNotEmpty()) {
                            transcriptTv.text = "\"$partial...\""
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, VoiceAssistantEngine.getVoiceLanguage(host))
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                }
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                Log.w(TAG, "SpeechRecognizer startListening failed: ${e.javaClass.simpleName}", e)
                if (currentSessionId == sessionAtStart && activeOverlay === container) {
                    statusTv.text = "Voice recognition error"
                    transcriptTv.text = "Tap Retry or press Back to close"
                }
            }
        }

        retryBtn.setOnClickListener {
            startListening()
        }

        host.addContentView(container, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        activeOverlay = container
        container.post {
            if (activeOverlay === container &&
                closeBtn.isAttachedToWindow &&
                closeBtn.isFocusable &&
                closeBtn.isEnabled &&
                closeBtn.visibility == View.VISIBLE &&
                !host.isFinishing &&
                !host.isDestroyed
            ) {
                closeBtn.requestFocus()
            }
        }

        startListening()
    }

    private fun describeSpeechError(error: Int): Pair<String, String> = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "ERROR_AUDIO" to "Microphone audio error — check TV mic"
        SpeechRecognizer.ERROR_CLIENT -> "ERROR_CLIENT" to "Voice recognition error — tap Retry"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "ERROR_INSUFFICIENT_PERMISSIONS" to "Microphone permission required"
        SpeechRecognizer.ERROR_NETWORK -> "ERROR_NETWORK" to "Network error — check connection"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "ERROR_NETWORK_TIMEOUT" to "Network timeout — tap Retry"
        SpeechRecognizer.ERROR_NO_MATCH -> "ERROR_NO_MATCH" to "Could not recognize speech — tap Retry"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "ERROR_RECOGNIZER_BUSY" to "Speech service busy — tap Retry"
        SpeechRecognizer.ERROR_SERVER -> "ERROR_SERVER" to "Speech service unavailable — tap Retry"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "ERROR_SPEECH_TIMEOUT" to "No speech detected — tap Retry"
        else -> "ERROR_$error" to "Could not hear command — tap Retry"
    }

    @JvmStatic
    fun onRequestPermissionsResult(
        host: MainActivity,
        requestCode: Int,
        grantResults: IntArray
    ): Boolean {
        if (requestCode != REQ_RECORD_AUDIO) return false
        val expectedGen = pendingPermissionSessionId
        val savedQuery = pendingInitialQuery
        pendingPermissionSessionId = 0L
        pendingInitialQuery = null

        if (expectedGen == 0L || expectedGen != currentSessionId || host.isFinishing || host.isDestroyed) {
            return true
        }

        val callbackGranted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        val systemGranted = ContextCompat.checkSelfPermission(
            host,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (callbackGranted && systemGranted) {
            show(host, savedQuery)
        } else {
            host.toast("Microphone permission denied — Voice Assistant unavailable")
        }
        return true
    }
}
