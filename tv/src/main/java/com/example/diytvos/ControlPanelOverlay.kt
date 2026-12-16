package com.example.diytvos

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.graphics.Color
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.max

@SuppressLint("StaticFieldLeak", "SetTextI18n")
internal object ControlPanelOverlay {

    const val ACTION_INPUTS = "inputs"

    @JvmStatic
    fun isWifiEnabled(context: Context): Boolean {
        return try {
            val wifiManager =
                context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

            wifiManager?.isWifiEnabled == true
        } catch (_: Exception) {
            false
        }
    }

    @JvmStatic
    fun openWifiSettings(host: Context) {
        try {
            host.startActivity(
                Intent(android.provider.Settings.ACTION_WIFI_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        } catch (_: Exception) {
            host.startActivity(
                Intent(android.provider.Settings.ACTION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
    }

    private var inputsOverlay: View? = null
    private var overlayWindowManager: WindowManager? = null

    @JvmStatic
    fun isShowing(): Boolean = inputsOverlay != null

    @JvmStatic
    fun dismiss() {
        dismissInputsOverlay()
    }

    @JvmStatic
    fun dismissInputsOverlay() {
        val view = inputsOverlay ?: return

        try {
            val parent = view.parent as? android.view.ViewGroup
            parent?.removeView(view)
        } catch (_: Exception) {
        }

        inputsOverlay = null
        overlayWindowManager = null
    }

    @JvmStatic
    @Suppress("UNUSED_PARAMETER")
    fun hasCustomAction(context: Context, action: String): Boolean = false

    @JvmStatic
    @Suppress("UNUSED_PARAMETER")
    fun isBlurryBgMode(context: Context): Boolean = false

    @JvmStatic
    fun openInputs(host: MainActivity, callback: Runnable? = null) {
        if (callback != null) {
            callback.run()
        } else {
            showInputsOverlay(host)
        }
    }

    @JvmStatic
    fun cleanMemoryWithCallback(
        host: MainActivity,
        showToast: Boolean = false,
        onDone: ((Long) -> Unit)? = null
    ) {
        val am = host.getSystemService(ActivityManager::class.java)
        if (am == null) {
            onDone?.invoke(0L)
            return
        }
        val appsList = host.recentApps()
        if (appsList.isEmpty()) {
            if (showToast) {
                host.toast(I18n.resourceString(host, R.string.text_no_apps_to_close))
            }
            onDone?.invoke(0L)
            return
        }
        val before = host.availMem(am)
        for (pkg in appsList) {
            try {
                am.killBackgroundProcesses(pkg)
            } catch (_: Exception) {
            }
        }
        val done = Runnable {
            RecentAppsOverlay.markPackagesCleaned(host, appsList, null)
            val freed = max(0L, host.availMem(am) - before) / (1024L * 1024L)
            host.updateMemoryBar()
            HomeDashboard.notifyMemoryCleaned()
            if (showToast) {
                host.toast(
                    I18n.resourceString(
                        host,
                        if (freed > 0L) R.string.message_closed_apps_freed else R.string.message_closed_apps,
                        appsList.size,
                        freed
                    )
                )
            }
            onDone?.invoke(freed)
        }
        if (PowerService.instance != null) {
            host.closeProfilePicker()
            PowerService.forceStop(host, appsList) { host.handler.postDelayed(done, 600L) }
        } else {
            host.handler.postDelayed(done, 800L)
        }
    }

    @JvmStatic
    @Suppress("UNUSED_PARAMETER")
    fun buildControlPanelView(
        host: MainActivity,
        screenW: Int,
        screenH: Int,
        unit: Float,
        glassSource: Any?,
        cells: MutableList<View>,
        onInputsClick: Runnable?,
        onButtonMapperClick: Runnable?,
        onSettingsClick: Runnable?,
        onSearchClick: Runnable?
    ): View {
        val container = ScrollView(host).apply {
            isFillViewport = true
            isFocusable = false
            setBackgroundColor(Color.argb(220, 20, 25, 38))
        }

        val itemList = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 24, 32, 24)
            isFocusable = false
        }

        val gridRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            isFocusable = false
        }

        container.addView(
            itemList,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val items = listOf(
            "Inputs" to onInputsClick,
            "Memory" to Runnable {
                cleanMemoryWithCallback(host, true)
            },
            "Ambient Mode" to Runnable {
                host.enterAmbientShowcase()
            },
            "Audio" to Runnable {
                try {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SOUND_SETTINGS)
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "Search" to onSearchClick,
            "Settings" to onSettingsClick,
            "Button Mapper" to onButtonMapperClick,
            "Wi-Fi: ${if (isWifiEnabled(host)) "ON" else "OFF"}" to Runnable {
                openWifiSettings(host)
            },
            "Bluetooth" to Runnable {
                try {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "Display" to Runnable {
                try {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_DISPLAY_SETTINGS)
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "Battery" to Runnable {
                try {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS)
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "Date & Time" to Runnable {
                try {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_DATE_SETTINGS)
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "Accessibility" to Runnable {
                try {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "Location" to Runnable {
                try {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "Storage" to Runnable {
                try {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "Apps" to Runnable {
                try {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_APPLICATION_SETTINGS)
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "Network & Internet" to Runnable {
                try {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS)
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "Security" to Runnable {
                try {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "Sound & Notifications" to Runnable {
                try {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SOUND_SETTINGS)
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "About TV" to Runnable {
                try {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS)
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "Do Not Disturb" to Runnable {
                try {
                    host.startActivity(
                        Intent("android.settings.ZEN_MODE_SETTINGS")
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "Developer Options" to Runnable {
                try {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "Language & Input" to Runnable {
                try {
                    host.startActivity(
                        Intent("android.settings.INPUT_METHOD_SETTINGS")
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "Accounts" to Runnable {
                try {
                    host.startActivity(
                        Intent("android.settings.SYNC_SETTINGS")
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "VPN" to Runnable {
                try {
                    host.startActivity(
                        Intent("android.settings.VPN_SETTINGS")
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            },
            "System Update" to Runnable {
                try {
                    host.startActivity(
                        Intent("android.settings.SYSTEM_UPDATE_SETTINGS")
                    )
                } catch (_: Exception) {
                    host.startActivity(
                        Intent(android.provider.Settings.ACTION_SETTINGS)
                    )
                }
            }
        )

        var currentRow: LinearLayout? = null

        for ((index, item) in items.withIndex()) {

            if (index % 2 == 0) {
                currentRow = LinearLayout(host).apply {
                    orientation = LinearLayout.HORIZONTAL
                    isFocusable = false
                }

                itemList.addView(
                    currentRow,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }

            val row = currentRow ?: continue
            val (label, action) = item

            val tv = TextView(host).apply {
                text = label
                textSize = 16f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(16, 24, 16, 24)
                isFocusable = true
                isFocusableInTouchMode = true

                setBackgroundColor(Color.argb(45, 255, 255, 255))

                setOnClickListener {
                    action?.run()
                }

                setOnFocusChangeListener { v, hasFocus ->
                    v.setBackgroundColor(
                        if (hasFocus) Color.argb(110, 60, 130, 255)
                        else Color.argb(45, 255, 255, 255)
                    )
                }
            }

            row.addView(
                tv,
                LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    setMargins(8, 8, 8, 8)
                }
            )

            cells.add(tv)
        }

        return container
    }

    @JvmStatic
    fun showInputsOverlay(host: MainActivity) {
        dismissInputsOverlay()

        val inputs = Inputs.list(host)

        if (inputs.isEmpty()) {
            return
        }

        val root = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 24, 32, 24)
            setBackgroundColor(Color.rgb(20, 25, 38))
            isFocusable = true
            isFocusableInTouchMode = true
        }

        val title = TextView(host).apply {
            text = host.getString(R.string.text_inputs).uppercase()
            textSize = 22f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 20)
        }

        root.addView(title)

        for (input in inputs) {
            val item = TextView(host).apply {
                text = "${Inputs.glyph(input).uppercase()}   ${input.label}"
                textSize = 18f
                setTextColor(Color.WHITE)
                setPadding(20, 18, 20, 18)
                isFocusable = true
                isFocusableInTouchMode = true
                setBackgroundColor(Color.TRANSPARENT)

                alpha = if (input.disconnected) 0.5f else 1f

                setOnClickListener {
                    if (Inputs.open(host, input)) {
                        dismissInputsOverlay()
                    }
                }

                setOnKeyListener { _, keyCode, event ->
                    if (
                        event.action == KeyEvent.ACTION_UP &&
                        keyCode == KeyEvent.KEYCODE_BACK
                    ) {
                        dismissInputsOverlay()
                        true
                    } else {
                        false
                    }
                }
            }

            root.addView(
                item,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val container = FrameLayout(host).apply {
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            addView(
                root,
                FrameLayout.LayoutParams(
                    420,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )

            setOnClickListener {
                dismissInputsOverlay()
            }
        }

        host.addContentView(
            container,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        inputsOverlay = container
        container.requestFocus()
        root.getChildAt(1)?.requestFocus()
    }
}
