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
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

object VoiceAssistantOverlay {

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

        val root = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((40 * density).toInt(), (32 * density).toInt(), (40 * density).toInt(), (32 * density).toInt())
            val bg = GradientDrawable().apply {
                cornerRadius = 28f * density
                setColor(Color.argb(245, 15, 23, 42))
                setStroke((1.5f * density).toInt(), Color.argb(80, 59, 130, 246))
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
            textSize = 18f
            setTextColor(Color.argb(255, 147, 197, 253))
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        root.addView(statusTv)

        val transcriptTv = TextView(host).apply {
            text = initialQuery ?: "Speak a command (e.g., \"Open YouTube\", \"Go Home\", \"Find action movies\")"
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, (12 * density).toInt(), 0, (16 * density).toInt())
        }
        root.addView(transcriptTv)

        val actionRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val retryBtn = TextView(host).apply {
            text = "Retry"
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding((20 * density).toInt(), (10 * density).toInt(), (20 * density).toInt(), (10 * density).toInt())
            isFocusable = true
            isFocusableInTouchMode = true

            val btnBg = GradientDrawable().apply {
                cornerRadius = 12f * density
                setColor(Color.argb(50, 255, 255, 255))
            }
            background = btnBg

            setOnFocusChangeListener { v, hasFocus ->
                val b = v.background as? GradientDrawable
                if (b != null) {
                    if (hasFocus) {
                        b.setColor(Color.argb(210, 37, 99, 235))
                        b.setStroke((2f * density).toInt(), Color.argb(255, 147, 197, 253))
                        v.animate().scaleX(1.04f).scaleY(1.04f).setDuration(150).start()
                    } else {
                        b.setColor(Color.argb(50, 255, 255, 255))
                        b.setStroke(0, Color.TRANSPARENT)
                        v.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                    }
                }
            }
        }

        val closeBtn = TextView(host).apply {
            text = "Cancel"
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding((20 * density).toInt(), (10 * density).toInt(), (20 * density).toInt(), (10 * density).toInt())
            isFocusable = true
            isFocusableInTouchMode = true

            val btnBg = GradientDrawable().apply {
                cornerRadius = 12f * density
                setColor(Color.argb(50, 255, 255, 255))
            }
            background = btnBg

            setOnClickListener { dismiss() }
            setOnFocusChangeListener { v, hasFocus ->
                val b = v.background as? GradientDrawable
                if (b != null) {
                    if (hasFocus) {
                        b.setColor(Color.argb(210, 37, 99, 235))
                        b.setStroke((2f * density).toInt(), Color.argb(255, 147, 197, 253))
                        v.animate().scaleX(1.04f).scaleY(1.04f).setDuration(150).start()
                    } else {
                        b.setColor(Color.argb(50, 255, 255, 255))
                        b.setStroke(0, Color.TRANSPARENT)
                        v.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                    }
                }
            }
        }

        actionRow.addView(retryBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = (12 * density).toInt() })
        actionRow.addView(closeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(actionRow)

        val container = FrameLayout(host).apply {
            setBackgroundColor(Color.argb(160, 0, 0, 0))
            addView(root, FrameLayout.LayoutParams((520 * density).toInt().coerceAtMost(host.screenW - 40), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            setOnClickListener { dismiss() }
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
                    private fun isSessionValid(): Boolean = currentSessionId == sessionAtStart && activeOverlay != null

                    override fun onReadyForSpeech(params: Bundle?) {
                        if (!isSessionValid()) return
                        statusTv.text = "Listening..."
                        micIcon.animate().scaleX(1.15f).scaleY(1.15f).setDuration(300).start()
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
                        micIcon.animate().scaleX(1f).scaleY(1f).setDuration(200).start()
                    }

                    override fun onError(error: Int) {
                        if (!isSessionValid()) return
                        statusTv.text = "Could not hear command"
                        transcriptTv.text = "Tap Retry or speak again"
                        micIcon.animate().scaleX(1f).scaleY(1f).setDuration(200).start()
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
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                }
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                if (currentSessionId == sessionAtStart && activeOverlay != null) {
                    statusTv.text = "Voice recognition error"
                    transcriptTv.text = e.localizedMessage ?: "Service unavailable"
                }
            }
        }

        retryBtn.setOnClickListener {
            startListening()
        }

        host.addContentView(container, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        activeOverlay = container
        closeBtn.requestFocus()

        startListening()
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
