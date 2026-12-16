package com.example.diytvos

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Point
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.os.Process
import android.util.TypedValue
import android.view.Display
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import java.util.HashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

object Ui {

    private val fonts = HashMap<String, Typeface>()

    @JvmStatic
    fun newIdlePool(
        maxThreads: Int,
        keepAliveSec: Long,
        namePrefix: String
    ): ExecutorService {
        val seq = AtomicInteger(1)

        val executor = ThreadPoolExecutor(
            maxOf(1, maxThreads),
            maxOf(1, maxThreads),
            maxOf(5L, keepAliveSec),
            TimeUnit.SECONDS,
            LinkedBlockingQueue(),
            { runnable ->
                Thread({
                    try {
                        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                    } catch (_: Throwable) {
                    }
                    runnable.run()
                }, "$namePrefix-${seq.getAndIncrement()}").apply {
                    isDaemon = true
                }
            }
        )

        executor.allowCoreThreadTimeOut(true)
        return executor
    }

    @JvmStatic
    fun screen(context: Context): Point {
        val point = Point()
        val windowManager =
            context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val display: Display? =
            if (Build.VERSION.SDK_INT >= 30 && context is Activity) {
                context.display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            }

        val actualDisplay = display ?: windowManager.defaultDisplay
        actualDisplay.getRealSize(point)

        if (point.x < point.y) {
            point.set(point.y, point.x)
        }

        return point
    }

    @JvmStatic
    fun unit(context: Context): Float {
        val point = screen(context)
        return minOf(point.x / 960f, point.y / 540f)
    }

    @JvmStatic
    fun px(context: Context, units: Float): Int {
        return (units * unit(context)).toInt().let {
            kotlin.math.round(units * unit(context)).toInt()
        }
    }

    @JvmStatic
    fun font(context: Context, weight: String): Typeface {
        fonts[weight]?.let { return it }

        val file = when (weight) {
            "clock" -> "Antonio-Light"
            "clock_duo" -> "Bahnschrift"
            "clock_rounded" -> "VarelaRound-Regular"
            "display" -> "InterDisplay-Bold"
            "medium" -> "Inter-Medium"
            "semibold" -> "Inter-SemiBold"
            else -> "Inter-Regular"
        }

        val typeface = try {
            Typeface.createFromAsset(context.assets, "fonts/$file.ttf")
        } catch (_: RuntimeException) {
            Typeface.DEFAULT
        }

        fonts[weight] = typeface
        return typeface
    }

    @JvmStatic
    fun blur(
        source: Bitmap?,
        width: Int,
        height: Int,
        radius: Int,
        passes: Int
    ): Bitmap? {
        if (source == null || source.isRecycled) return null

        val bitmap = Bitmap.createBitmap(
            width,
            height,
            Bitmap.Config.ARGB_8888
        )

        val canvas = Canvas(bitmap)
        canvas.drawBitmap(
            source,
            null,
            Rect(0, 0, width, height),
            Paint(Paint.FILTER_BITMAP_FLAG)
        )

        blurInPlace(bitmap, width, height, radius, passes)
        return bitmap
    }

    @JvmStatic
    fun glassBackdrop(
        source: Bitmap?,
        width: Int,
        height: Int
    ): Bitmap? {
        if (source == null || source.isRecycled) return null

        val output = Bitmap.createBitmap(
            width,
            height,
            Bitmap.Config.ARGB_8888
        )

        val colorMatrix = ColorMatrix()
        colorMatrix.setSaturation(1.6f)
        colorMatrix.postConcat(
            ColorMatrix(
                floatArrayOf(
                    1.05f, 0f, 0f, 0f, 14f,
                    0f, 1.05f, 0f, 0f, 14f,
                    0f, 0f, 1.05f, 0f, 14f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )

        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        paint.colorFilter = ColorMatrixColorFilter(colorMatrix)

        Canvas(output).drawBitmap(
            source,
            null,
            Rect(0, 0, width, height),
            paint
        )

        blurInPlace(output, width, height, 3, 3)
        return output
    }

    private fun blurInPlace(
        bitmap: Bitmap,
        width: Int,
        height: Int,
        radius: Int,
        passes: Int
    ) {
        val pixels = IntArray(width * height)
        val temporary = IntArray(width * height)

        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        repeat(passes) {
            boxBlur(pixels, temporary, width, height, radius, true)
            boxBlur(temporary, pixels, width, height, radius, false)
        }

        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    }

    private fun boxBlur(
        input: IntArray,
        output: IntArray,
        width: Int,
        height: Int,
        radius: Int,
        horizontal: Boolean
    ) {
        val length = if (horizontal) width else height
        val lines = if (horizontal) height else width

        for (line in 0 until lines) {
            var red = 0
            var green = 0
            var blue = 0
            var count = 0

            for (i in -radius..radius) {
                val index = i.coerceIn(0, length - 1)
                val color = input[
                    if (horizontal) line * width + index
                    else index * width + line
                ]

                red += (color shr 16) and 0xFF
                green += (color shr 8) and 0xFF
                blue += color and 0xFF
                count++
            }

            for (i in 0 until length) {
                output[
                    if (horizontal) line * width + i
                    else i * width + line
                ] =
                    (0xFF shl 24) or
                            ((red / count) shl 16) or
                            ((green / count) shl 8) or
                            (blue / count)

                val outgoing = (i - radius).coerceIn(0, length - 1)
                val incoming = (i + radius + 1).coerceIn(0, length - 1)

                val oldColor = input[
                    if (horizontal) line * width + outgoing
                    else outgoing * width + line
                ]

                val newColor = input[
                    if (horizontal) line * width + incoming
                    else incoming * width + line
                ]

                red += ((newColor shr 16) and 0xFF) -
                        ((oldColor shr 16) and 0xFF)

                green += ((newColor shr 8) and 0xFF) -
                        ((oldColor shr 8) and 0xFF)

                blue += (newColor and 0xFF) -
                        (oldColor and 0xFF)
            }
        }
    }

    @JvmStatic
    fun textSize(textView: TextView, units: Float) {
        textView.setTextSize(
            TypedValue.COMPLEX_UNIT_PX,
            units * unit(textView.context)
        )
    }

    @JvmStatic
    fun setupDialogEditText(input: EditText?, dialog: AlertDialog?) {
        if (input == null) return

        val context = input.context

        if (context is Activity) {
            context.window?.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            )
        }

        dialog?.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        )

        input.setSingleLine(true)
        input.imeOptions =
            EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI

        val closeKeyboardAndFocusButton = {
            try {
                val inputMethodManager =
                    input.context.getSystemService(
                        Context.INPUT_METHOD_SERVICE
                    ) as? InputMethodManager

                inputMethodManager?.hideSoftInputFromWindow(
                    input.windowToken,
                    0
                )

                if (input.applicationWindowToken != null) {
                    inputMethodManager?.hideSoftInputFromWindow(
                        input.applicationWindowToken,
                        0
                    )
                }
            } catch (_: Throwable) {
            }

            dialog?.let {
                val positiveButton =
                    it.getButton(DialogInterface.BUTTON_POSITIVE)

                if (positiveButton != null &&
                    positiveButton.visibility == View.VISIBLE
                ) {
                    positiveButton.isFocusable = true
                    positiveButton.isFocusableInTouchMode = true
                    positiveButton.requestFocus()
                }
            }
        }

        input.setOnEditorActionListener { _, actionId, event ->
            if (
                actionId == EditorInfo.IME_ACTION_DONE ||
                actionId == EditorInfo.IME_ACTION_GO ||
                actionId == EditorInfo.IME_ACTION_SEARCH ||
                actionId == EditorInfo.IME_ACTION_SEND ||
                actionId == EditorInfo.IME_ACTION_NEXT ||
                actionId == EditorInfo.IME_NULL ||
                event?.keyCode == KeyEvent.KEYCODE_ENTER ||
                event?.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
            ) {
                closeKeyboardAndFocusButton()
                true
            } else {
                false
            }
        }

        input.setOnKeyListener { _, keyCode, event ->
            if (
                keyCode == KeyEvent.KEYCODE_ENTER ||
                keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
            ) {
                if (event.action == KeyEvent.ACTION_UP) {
                    closeKeyboardAndFocusButton()
                }
                true
            } else {
                false
            }
        }
    }
}
