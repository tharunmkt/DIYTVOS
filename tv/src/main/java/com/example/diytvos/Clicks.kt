
package com.example.diytvos

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool

object Clicks {

    private const val VOLUME = 0.85f

    private var audio: AudioManager? = null
    private var pool: SoundPool? = null

    private var soundNavigate = 0
    private var soundClick = 0
    private var soundBack = 0

    @Volatile
    private var soundsLoaded = false

    @JvmStatic
    fun enabled(context: Context?): Boolean {
        return context?.getSharedPreferences(
            "sounds",
            Context.MODE_PRIVATE
        )?.getBoolean("nav_sounds", false) ?: false
    }

    @JvmStatic
    fun setEnabled(context: Context?, on: Boolean) {
        if (context == null) return

        context.getSharedPreferences(
            "sounds",
            Context.MODE_PRIVATE
        ).edit()
            .putBoolean("nav_sounds", on)
            .apply()

        if (on) init(context)
    }

    @JvmStatic
    @Synchronized
    fun init(context: Context?) {
        if (context == null) return

        val app = context.applicationContext

        if (audio == null) {
            audio = app.getSystemService(AudioManager::class.java)
        }

        if (pool == null) {
            try {
                val attributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()

                val soundPool = SoundPool.Builder()
                    .setMaxStreams(4)
                    .setAudioAttributes(attributes)
                    .build()

                pool = soundPool

                soundPool.setOnLoadCompleteListener { _, _, status ->
                    if (status == 0) {
                        soundsLoaded = true
                    }
                }

                soundNavigate = loadAssetSound(
                    app,
                    "sounds/Navigate.ogg"
                )

                soundClick = loadAssetSound(
                    app,
                    "sounds/Click.ogg"
                )

                soundBack = loadAssetSound(
                    app,
                    "sounds/Back.ogg"
                )

            } catch (_: Throwable) {
                // Sound effects are optional.
            }
        }
    }

    private fun loadAssetSound(
        context: Context,
        path: String
    ): Int {
        return try {
            val descriptor: AssetFileDescriptor =
                context.assets.openFd(path)

            val id = pool?.load(descriptor, 1) ?: 0

            descriptor.close()

            id
        } catch (_: Throwable) {
            0
        }
    }

    private fun playSample(
        context: Context?,
        sampleId: Int,
        fallbackEffect: Int
    ) {
        if (!enabled(context)) return

        init(context)

        val currentPool = pool

        if (currentPool != null && sampleId != 0 && soundsLoaded) {
            currentPool.play(
                sampleId,
                VOLUME,
                VOLUME,
                1,
                0,
                1.0f
            )
        } else {
            audio?.playSoundEffect(
                fallbackEffect,
                VOLUME
            )
        }
    }

    @JvmStatic
    fun move(context: Context?, keyCode: Int) {
        playSample(
            context,
            soundNavigate,
            AudioManager.FX_FOCUS_NAVIGATION_RIGHT
        )
    }

    @JvmStatic
    fun select(context: Context?) {
        playSample(
            context,
            soundClick,
            AudioManager.FX_KEY_CLICK
        )
    }

    @JvmStatic
    fun back(context: Context?) {
        playSample(
            context,
            soundBack,
            AudioManager.FX_KEY_CLICK
        )
    }
}
