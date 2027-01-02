package com.phonepad.android

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.Typeface
import android.media.MediaPlayer
import android.net.Uri
import android.widget.ImageView
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.ScrollView
import android.widget.TextView
import phonepad.haptics.PhoneHaptics
import phonepad.input.GamepadInputState
import phonepad.net.PhoneSessionClient
import phonepad.net.PhoneSessionListener
import phonepad.protocol.RumbleCommand
import phonepad.protocol.StatusInfo
import phonepad.settings.ControllerPreferences

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var controls: ControllerSurface
    private lateinit var editorBar: LinearLayout
    private lateinit var selectedControl: TextView
    private lateinit var selectedSize: SeekBar
    private lateinit var arrangeButton: Button
    private lateinit var connectButton: Button
    private lateinit var gearButton: Button
    private lateinit var hideButton: Button
    private lateinit var hiddenButton: Button
    private lateinit var toolbar: LinearLayout
    private lateinit var input: GamepadInputState
    private lateinit var haptics: PhoneHaptics
    private lateinit var preferences: ControllerPreferences
    private lateinit var appRoot: LinearLayout
    private lateinit var rootFrame: FrameLayout
    private var backgroundVideoView: TextureView? = null
    private var backgroundPhotoView: View? = null
    private var backgroundScrimView: View? = null
    private var backgroundPlayer: MediaPlayer? = null
    private var pendingVideoUri: String? = null
    private var activeVideoUri: String? = null
    private var videoFrameBitmap: Bitmap? = null
    private var lastVideoFrameMs = 0L
    private var session: PhoneSessionClient? = null
    @Volatile private var sessionEpoch = 0
    private var wifiLock: WifiManager.WifiLock? = null
    private var connected = false

    private val backgroundRequestCode = 8421
    private val videoRequestCode = 8422

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
        }
        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
        }
        input = GamepadInputState()
        haptics = PhoneHaptics(this)
        preferences = ControllerPreferences(this)
        val saved = preferences.read()
        haptics.intensity = saved.hapticIntensityPercent
        input.configure(saved.deadZonePercent / 100f, saved.sensitivityPercent / 100f)
        input.setInvertY(saved.invertStickY)
        setContentView(buildLayout())
        showSystemBars()
        applyBackground()
        session = newSession()
    }

    private fun buildLayout(): View {
        val frame = FrameLayout(this)
        rootFrame = frame
        appRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = defaultBackground()
            setPadding(dp(10), dp(8), dp(10), dp(6))
        }
        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(12), dp(8))
            background = surfaceDrawable(0xDD140C2A.toInt(), 24, 0xFFA855F7.toInt())
            elevation = dp(10).toFloat()
        }
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ghostpad_icon_art)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Ghostpad"
        }
        toolbar.addView(icon, LinearLayout.LayoutParams(dp(38), dp(38)))
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), 0, dp(12), 0)
        }
                brand.addView(TextView(this).apply {
            text = "GHOSTPAD"
            setTextColor(0xFFF4F8FF.toInt())
            textSize = 16f
            letterSpacing = .14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        brand.addView(TextView(this).apply {
            text = "Wireless Controller  •  v0.6.4"
            setTextColor(0xFFB9A8D9.toInt())
            textSize = 9f
            letterSpacing = .06f
        })
        status = TextView(this).apply {
            text = "● Offline  •  Tap Connect"
            tag = "Offline"
            setTextColor(0xFF93A7BC.toInt())
            textSize = 10f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            letterSpacing = .02f
            setPadding(0, dp(2), 0, 0)
            setOnClickListener { showFullStatus() }
        }
        brand.addView(status)
        toolbar.addView(brand, LinearLayout.LayoutParams(0, dp(42), 1f))
        connectButton = toolbarButton("Connect", ::onConnectButton, true)
        toolbar.addView(connectButton)
        arrangeButton = toolbarButton("Arrange", ::toggleLayoutEditor)
        toolbar.addView(arrangeButton)
        toolbar.addView(toolbarButton("Settings", ::showSettingsDialog))
        appRoot.addView(toolbar, LinearLayout.LayoutParams.MATCH_PARENT, dp(62))

        controls = ControllerSurface(this, input, preferences)
        editorBar = buildEditorBar()
        appRoot.addView(editorBar, LinearLayout.LayoutParams.MATCH_PARENT, dp(56))
        appRoot.addView(controls, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        controls.onSelectionChanged = { label, size ->
            runOnUiThread {
                if (::selectedControl.isInitialized) selectedControl.text = label
                if (::selectedSize.isInitialized) selectedSize.progress = size - 50
                refreshHideButton()
            }
        }
        styleConnectButton()
        gearButton = Button(this).apply {
            text = "⚙"
            textSize = 20f
            isAllCaps = false
            setPadding(0, 0, 0, 0)
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = RippleDrawable(ColorStateList.valueOf(0x55FFFFFF),
                GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    intArrayOf(0xFFA855F7.toInt(), 0xFFFF4FD8.toInt())).apply {
                    cornerRadius = dp(19).toFloat()
                    setStroke(dp(1), 0xFFE9D5FF.toInt())
                }, null)
            elevation = dp(8).toFloat()
            contentDescription = "Ghostpad settings"
            setOnClickListener { showSettingsDialog() }
        }
        // Full-screen background stack: video, photo, scrim, then all controls on top.
        val fullScreen = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        // Hidden decoder surface: video frames are copied into the same full-screen
        // center-cropped image view used for photo backgrounds.
        backgroundVideoView = TextureView(this).apply {
            surfaceTextureListener = videoSurfaceListener
            visibility = View.GONE
        }
        frame.addView(backgroundVideoView, FrameLayout.LayoutParams(1, 1))
        backgroundPhotoView = View(this).apply {
            background = defaultBackground()
            visibility = View.GONE
        }
        frame.addView(backgroundPhotoView, fullScreen)
        backgroundScrimView = View(this).apply { visibility = View.GONE }
        frame.addView(backgroundScrimView, fullScreen)
        frame.addView(appRoot, fullScreen)
        frame.addView(gearButton, FrameLayout.LayoutParams(dp(38), dp(38), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(8)
            marginEnd = dp(8)
        })
        gearButton.visibility = View.GONE
        return frame
    }

    private fun buildEditorBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            background = surfaceDrawable(0xE6181030.toInt(), 20, 0xFF8B5CF6.toInt())
            visibility = View.GONE
        }
        selectedControl = TextView(this).apply {
            text = "A"
            textSize = 12f
            setTextColor(0xFFF4F0FF.toInt())
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            background = surfaceDrawable(0xFF352356.toInt(), 14, 0xFFB15CFF.toInt())
            setPadding(dp(10), 0, dp(10), 0)
            gravity = Gravity.CENTER
        }
        selectedSize = SeekBar(this).apply {
            max = 150
            progress = 50
            progressTintList = ColorStateList.valueOf(0xFF2CE8F5.toInt())
            thumbTintList = ColorStateList.valueOf(0xFFFF4FD8.toInt())
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) controls.setSelectedSizePercent(progress + 50)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        bar.addView(selectedControl, LinearLayout.LayoutParams(dp(105), dp(44)))
        bar.addView(toolbarButton("−", { controls.setSelectedSizePercent(controls.selectedSizePercent() - 5) }))
        bar.addView(selectedSize, LinearLayout.LayoutParams(0, dp(42), 1f))
        bar.addView(toolbarButton("+", { controls.setSelectedSizePercent(controls.selectedSizePercent() + 5) }))
        hideButton = toolbarButton("Hide", { controls.toggleSelectedVisibility(); refreshHideButton() })
        bar.addView(hideButton)
        hiddenButton = toolbarButton("Hidden (0)", ::showHiddenControlsDialog)
        bar.addView(hiddenButton)
        bar.addView(toolbarButton("Reset", { controls.resetLayout(); refreshHideButton() }))
        bar.addView(toolbarButton("Done", ::toggleLayoutEditor))
        return bar
    }

    private fun toolbarButton(label: String, action: () -> Unit, primary: Boolean = false): Button = Button(this).apply {
        text = label
        textSize = 11f
        isAllCaps = false
        letterSpacing = .02f
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        setTextColor(if (primary) 0xFF0A0618.toInt() else 0xFFF2ECFF.toInt())
        minWidth = dp(56)
        minHeight = dp(40)
        setPadding(dp(12), 0, dp(12), 0)
        val colors = if (primary) intArrayOf(0xFF2CE8F5.toInt(), 0xFFB15CFF.toInt()) else intArrayOf(0xFF332457.toInt(), 0xFF1B1336.toInt())
        val shape = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
            cornerRadius = dp(15).toFloat()
            setStroke(dp(1), if (primary) 0xFFCFFBFF.toInt() else 0xFF9158E8.toInt())
        }
        background = RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), shape, null)
        elevation = dp(if (primary) 6 else 3).toFloat()
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply {
            marginStart = dp(5)
        }
        setOnClickListener { action() }
    }

    private fun toggleLayoutEditor() {
        val enabling = !controls.isLayoutEditing()
        controls.reset()
        controls.setLayoutEditing(enabling)
        editorBar.visibility = if (enabling) View.VISIBLE else View.GONE
        arrangeButton.text = if (enabling) "Done" else "Arrange"
        if (enabling) {
            showStatus("Drag to move. Use size +/- and Hide/Show; restore hidden controls with Hidden.")
            refreshHideButton()
        } else {
            val hiddenCount = controls.hiddenCount()
            val hiddenNote = if (hiddenCount > 0) " • $hiddenCount hidden" else ""
            showStatus((if (connected) "Connected controller ready" else "Controller ready") + hiddenNote)
        }
    }

    private fun refreshHideButton() {
        if (::hideButton.isInitialized && ::hiddenButton.isInitialized && ::controls.isInitialized) {
            hideButton.text = if (controls.isSelectedVisible()) "Hide" else "Show"
            hiddenButton.text = "Hidden (${controls.hiddenCount()})"
        }
    }

    private fun showHiddenControlsDialog() {
        val labels = controls.hiddenLabels()
        var hiddenDialog: AlertDialog? = null
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(6), dp(18), dp(4))
        }
        if (labels.isEmpty()) {
            body.addView(TextView(this).apply {
                text = "All controls are visible. Tap Hide while arranging to remove a control from the screen."
                setTextColor(0xFFDDD6F0.toInt())
                textSize = 14f
                setPadding(0, dp(8), 0, dp(8))
            })
        } else {
            body.addView(TextView(this).apply {
                text = "Hidden controls are invisible and cannot be pressed. Tap one to show it again."
                setTextColor(0xFFDDD6F0.toInt())
                textSize = 13f
                setPadding(0, 0, 0, dp(10))
            })
            labels.forEach { name ->
                body.addView(Button(this).apply {
                    text = "Show $name"
                    isAllCaps = false
                    textSize = 13f
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    setTextColor(0xFFF5F0FF.toInt())
                    background = surfaceDrawable(0xFF332457.toInt(), 14, 0xFF9158E8.toInt())
                    setOnClickListener {
                        controls.showHiddenControl(name)
                        refreshHideButton()
                        hiddenDialog?.dismiss()
                        showHiddenControlsDialog()
                    }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)).apply {
                    bottomMargin = dp(6)
                })
            }
            body.addView(Button(this).apply {
                text = "Show all hidden (${labels.size})"
                isAllCaps = false
                textSize = 13f
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                setTextColor(0xFF0A0618.toInt())
                background = surfaceDrawable(0xFF2CE8F5.toInt(), 14, 0xFFCFFBFF.toInt())
                setOnClickListener {
                    controls.showAllHidden()
                    refreshHideButton()
                    showStatus("All hidden controls restored")
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)).apply {
                topMargin = dp(6)
            })
        }
        hiddenDialog = AlertDialog.Builder(this)
            .setTitle("Hidden controls (${labels.size})")
            .setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton("Done", null)
            .create()
            .also { it.show(); styleDialog(it) }
    }

    private fun newSession(): PhoneSessionClient {
        val epoch = ++sessionEpoch
        return PhoneSessionClient(
            input = { input.snapshot() },
            listener = object : PhoneSessionListener {
                private fun isCurrent(): Boolean = sessionEpoch == epoch
                override fun onStatus(message: String) {
                    if (isCurrent()) showStatus(message)
                }
                override fun onConnected(pcName: String) {
                    if (!isCurrent()) return
                    holdLowLatencyWifi()
                    connected = true
                    runOnUiThread { styleConnectButton() }
                    showStatus("Connected to $pcName - ready")
                }
                override fun onDisconnected(reason: String) {
                    if (!isCurrent()) return
                    releaseLowLatencyWifi()
                    haptics.stop()
                    connected = false
                    runOnUiThread {
                        styleConnectButton()
                        if (::controls.isInitialized) controls.reset()
                    }
                    showStatus("Disconnected - $reason")
                }
                override fun onRumble(command: RumbleCommand) {
                    if (isCurrent()) haptics.apply(command)
                }
                override fun onServerStatus(status: StatusInfo) = Unit
            }
        )
    }

    private fun showConnectionDialog() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        form.addView(TextView(this).apply {
            text = "Start Ghostpad Companion on your PC. Use the same Wi-Fi or connect the PC to your phone hotspot. Enter the six-digit code below. If hotspot auto-find fails, enter a PC LAN address shown in its window."
            textSize = 14f
            setPadding(0, 0, 0, dp(12))
        })
        val pin = EditText(this).apply {
            hint = "Six-digit code from your PC"
            setTextColor(0xFFF3F7FC.toInt())
            setHintTextColor(0xFF8293A7.toInt())
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setSingleLine(true)
            filters = arrayOf(InputFilter.LengthFilter(6))
        }
        val host = EditText(this).apply {
            hint = "PC address (optional; blank finds it automatically)"
            setTextColor(0xFFF3F7FC.toInt())
            setHintTextColor(0xFF8293A7.toInt())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setText(preferences.read().lastHost)
        }
        form.addView(pin)
        form.addView(host)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Connect Ghostpad")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Connect", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val address = host.text.toString().trim()
                val code = pin.text.toString()
                if (code.length != 6 || code.any { it !in '0'..'9' }) {
                    pin.error = "Enter the six digits shown on your PC"
                    return@setOnClickListener
                }
                preferences.saveHost(address)
                controls.reset()
                showStatus("Looking for your PC…")
                session?.close()
                session = newSession()
                session?.connect(address.ifBlank { null }, code)
                dialog.dismiss()
            }
        }
        dialog.show()
        styleDialog(dialog)
    }

    private fun showSettingsDialog() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        val saved = preferences.read()
        val hapticLabel = settingLabel()
        val hapticsSlider = SeekBar(this).apply { max = 100; progress = saved.hapticIntensityPercent }
        val deadZoneLabel = settingLabel()
        val deadZone = SeekBar(this).apply { max = 30; progress = saved.deadZonePercent }
        val sensitivityLabel = settingLabel()
        val sensitivity = SeekBar(this).apply { max = 150; progress = saved.sensitivityPercent - 50 }
        listOf(hapticsSlider, deadZone, sensitivity).forEach {
            it.progressTintList = ColorStateList.valueOf(0xFF2CE8F5.toInt())
            it.thumbTintList = ColorStateList.valueOf(0xFFFF4FD8.toInt())
        }
        fun updateSettings() {
            val zone = deadZone.progress
            val sensitivityPercent = sensitivity.progress + 50
            val rumble = hapticsSlider.progress
            hapticLabel.text = "Vibration strength: $rumble%"
            deadZoneLabel.text = "Stick dead zone: $zone%"
            sensitivityLabel.text = "Stick response: $sensitivityPercent%"
            haptics.intensity = rumble
            input.configure(zone / 100f, sensitivityPercent / 100f)
            preferences.saveTuning(zone, sensitivityPercent, rumble)
        }
        val settingsListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) = updateSettings()
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        }
        hapticsSlider.setOnSeekBarChangeListener(settingsListener)
        deadZone.setOnSeekBarChangeListener(settingsListener)
        sensitivity.setOnSeekBarChangeListener(settingsListener)
        updateSettings()
        body.addView(hapticLabel); body.addView(hapticsSlider)
        body.addView(deadZoneLabel); body.addView(deadZone)
        body.addView(sensitivityLabel); body.addView(sensitivity)
        body.addView(CheckBox(this).apply {
            text = "Invert both stick Y axes"
            setTextColor(0xFFF0EAFF.toInt())
            buttonTintList = ColorStateList.valueOf(0xFF2CE8F5.toInt())
            isChecked = saved.invertStickY
            setOnCheckedChangeListener { _, enabled ->
                input.setInvertY(enabled)
                preferences.saveInvertStickY(enabled)
            }
        })
        body.addView(TextView(this).apply {
            text = "Background"
            setTextColor(0xFFC7FF3D.toInt())
            textSize = 13f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setPadding(0, dp(14), 0, dp(4))
        })
        val visibilityLabel = settingLabel()
        val visibilitySlider = SeekBar(this).apply {
            max = 100
            progress = preferences.backgroundVisibility()
            progressTintList = ColorStateList.valueOf(0xFFFF4FD8.toInt())
            thumbTintList = ColorStateList.valueOf(0xFF2CE8F5.toInt())
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    visibilityLabel.text = "Background visibility: $progress%"
                    preferences.saveBackgroundVisibility(progress)
                    applyBackground()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        visibilityLabel.text = "Background visibility: ${visibilitySlider.progress}%"
        val showVisibility = preferences.backgroundMode() != "gradient"
        visibilityLabel.visibility = if (showVisibility) View.VISIBLE else View.GONE
        visibilitySlider.visibility = if (showVisibility) View.VISIBLE else View.GONE
        fun refreshVisibilityControls() {
            val show = preferences.backgroundMode() != "gradient"
            visibilityLabel.visibility = if (show) View.VISIBLE else View.GONE
            visibilitySlider.visibility = if (show) View.VISIBLE else View.GONE
        }
        var settingsDialog: AlertDialog? = null
        body.addView(CheckBox(this).apply {
            text = "Loop a short video behind the controls"
            setTextColor(0xFFF0EAFF.toInt())
            buttonTintList = ColorStateList.valueOf(0xFFFF4FD8.toInt())
            isChecked = preferences.backgroundMode() == "video" && preferences.backgroundVideoUri().isNotBlank()
            setOnCheckedChangeListener { _, enabled ->
                if (enabled) {
                    if (preferences.backgroundVideoUri().isBlank()) {
                        showStatus("Tap Choose background video below")
                        return@setOnCheckedChangeListener
                    }
                    preferences.saveBackgroundMode("video")
                } else {
                    preferences.saveBackgroundMode(if (preferences.backgroundUri().isNotBlank()) "photo" else "gradient")
                }
                applyBackground()
                refreshVisibilityControls()
            }
        })
        body.addView(visibilityLabel)
        body.addView(visibilitySlider)
        body.addView(TextView(this).apply {
            text = "A short clip loops silently in the background; buttons and sticks stay unchanged."
            setTextColor(0xFFB9A8D9.toInt())
            textSize = 11f
            setPadding(0, dp(2), 0, dp(4))
        })
        fun settingsAction(label: String, primary: Boolean = false, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit): Button =
            Button(this).apply {
                text = label
                isAllCaps = false
                isEnabled = enabled
                alpha = if (enabled) 1f else 0.45f
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                val colors = when {
                    danger -> intArrayOf(0xFF5A2740.toInt(), 0xFF3B1830.toInt())
                    primary -> intArrayOf(0xFF2CE8F5.toInt(), 0xFFB15CFF.toInt())
                    else -> intArrayOf(0xFF352457.toInt(), 0xFF1D1435.toInt())
                }
                setTextColor(when {
                    danger -> 0xFFFFD9E8.toInt()
                    primary -> 0xFF0A0618.toInt()
                    else -> 0xFFF3EEFF.toInt()
                })
                val shape = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
                    cornerRadius = dp(16).toFloat()
                    setStroke(dp(1), when {
                        danger -> 0xFFFF4E6A.toInt()
                        primary -> 0xFFCFFBFF.toInt()
                        else -> 0xFF9158E8.toInt()
                    })
                }
                background = RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), shape, null)
                setOnClickListener { onClick() }
            }

        body.addView(settingsAction("Arrange buttons and sticks") {
            settingsDialog?.dismiss()
            toggleLayoutEditor()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        body.addView(settingsAction("Controller profiles") {
            settingsDialog?.dismiss()
            showProfilesDialog()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        body.addView(settingsAction("Choose background video") {
            settingsDialog?.dismiss()
            pickBackgroundVideo()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        body.addView(settingsAction("Choose background image") {
            settingsDialog?.dismiss()
            pickBackgroundImage()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        body.addView(settingsAction("Reset background", enabled = preferences.backgroundUri().isNotBlank() || preferences.backgroundVideoUri().isNotBlank() || preferences.backgroundMode() != "gradient") {
            settingsDialog?.dismiss()
            preferences.clearBackgroundUri()
            preferences.clearBackgroundVideoUri()
            preferences.saveBackgroundMode("gradient")
            applyBackground()
            showStatus("Background reset")
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        body.addView(settingsAction(if (connected) "Disconnect from PC" else "Not connected", danger = connected, enabled = connected) {
            settingsDialog?.dismiss()
            confirmDisconnect()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        body.addView(TextView(this).apply {
            text = "Test phone vibration"
            setTextColor(0xFFF0EAFF.toInt())
            textSize = 14f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setPadding(0, dp(14), 0, dp(6))
        })
        val testButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("Soft" to 25, "Medium" to 55, "Strong" to 100).forEachIndexed { index, (label, level) ->
            val b = settingsAction(label) { haptics.test(level) }
            val lp = LinearLayout.LayoutParams(0, dp(46), 1f)
            if (index > 0) lp.marginStart = dp(8)
            testButtons.addView(b, lp)
        }
        body.addView(testButtons)
        body.addView(TextView(this).apply {
            text = haptics.capabilitySummary
            setTextColor(0xFF9A90B5.toInt())
        })
        settingsDialog = AlertDialog.Builder(this)
            .setTitle("Ghostpad settings")
            .setView(ScrollView(this).apply {
                isFillViewport = false
                addView(body)
            })
            .setPositiveButton("Done", null)
            .create()
        settingsDialog?.show()
        settingsDialog?.let(::styleDialog)
    }

    private fun showProfilesDialog() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        body.addView(TextView(this).apply {
            text = "Save a separate button layout, stick tuning, and vibration level for each game."
            setTextColor(0xFFDDE8F4.toInt())
            textSize = 14f
        })
        val picker = Spinner(this)
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, preferences.profileNames())
        picker.adapter = adapter
        val active = preferences.activeProfileName()
        picker.setSelection(preferences.profileNames().indexOf(active).coerceAtLeast(0))
        body.addView(picker)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun action(label: String, callback: () -> Unit) {
            actions.addView(Button(this).apply { text = label; setOnClickListener { callback() } },
                LinearLayout.LayoutParams(0, dp(46), 1f))
        }
        fun reload() {
            adapter.clear()
            adapter.addAll(preferences.profileNames())
            adapter.notifyDataSetChanged()
        }
        fun applyProfile(name: String) {
            if (preferences.activateProfile(name)) {
                val settings = preferences.read()
                input.configure(settings.deadZonePercent / 100f, settings.sensitivityPercent / 100f)
                input.setInvertY(settings.invertStickY)
                haptics.intensity = settings.hapticIntensityPercent
                controls.reloadLayoutFromPreferences()
                showStatus("Profile loaded · $name")
            }
        }
        action("Load") { applyProfile(picker.selectedItem?.toString() ?: "Default") }
        action("Save") {
            val name = picker.selectedItem?.toString() ?: "Default"
            if (name == "Default") {
                showStatus("Choose New to create a named profile")
            } else {
                val tuning = preferences.read()
                preferences.saveProfile(name, controls.layoutSnapshot(), tuning.deadZonePercent,
                    tuning.sensitivityPercent, tuning.hapticIntensityPercent)
                showStatus("Profile saved · $name")
            }
        }
        action("New") {
            val field = EditText(this).apply {
                hint = "Profile name"
                filters = arrayOf(InputFilter.LengthFilter(24))
                setSingleLine(true)
            }
            val dialog = AlertDialog.Builder(this)
                .setTitle("New controller profile")
                .setMessage("Choose a name for this game's controls.")
                .setView(field)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Create", null)
                .create()
            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val name = field.text.toString().trim()
                    if (name.isEmpty() || name.any(Char::isISOControl) || name.equals("Default", true)) {
                        field.error = "Enter a different profile name"
                    } else {
                        val tuning = preferences.read()
                        preferences.saveProfile(name, controls.layoutSnapshot(), tuning.deadZonePercent,
                            tuning.sensitivityPercent, tuning.hapticIntensityPercent)
                        reload()
                        val index = (0 until adapter.count).firstOrNull { adapter.getItem(it) == name } ?: 0
                        picker.setSelection(index)
                        showStatus("Profile created · $name")
                        dialog.dismiss()
                    }
                }
            }
            dialog.show()
            styleDialog(dialog)
        }
        action("Delete") {
            val name = picker.selectedItem?.toString() ?: "Default"
            if (name == "Default") {
                showStatus("The Default profile cannot be deleted")
            } else {
                AlertDialog.Builder(this)
                    .setTitle("Delete $name?")
                    .setMessage("This removes the saved layout and settings for this profile.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        preferences.deleteProfile(name)
                        reload()
                        picker.setSelection(0)
                        applyProfile("Default")
                    }.show().also(::styleDialog)
            }
        }
        body.addView(actions)
        AlertDialog.Builder(this)
            .setTitle("Controller profiles")
            .setView(body)
            .setPositiveButton("Done", null)
            .create().also { it.show(); styleDialog(it) }
    }

    private fun styleDialog(dialog: AlertDialog) {
        dialog.window?.setBackgroundDrawable(surfaceDrawable(0xF2160E2C.toInt(), 26, 0xFFA855F7.toInt()))
        val titleId = resources.getIdentifier("alertTitle", "id", "android")
        dialog.findViewById<TextView>(titleId)?.apply {
            setTextColor(0xFFFFF7FF.toInt())
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE).forEach { which ->
            dialog.getButton(which)?.apply {
                isAllCaps = false
                setTextColor(0xFF2CE8F5.toInt())
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                background = surfaceDrawable(0xFF2D1F4F.toInt(), 14, 0xFF9158E8.toInt())
            }
        }
    }

    private fun settingLabel() = TextView(this).apply {
        setTextColor(0xFFF0EAFF.toInt())
        textSize = 13f
        setPadding(0, dp(8), 0, 0)
    }

    private fun holdLowLatencyWifi() {
        try {
            val manager = getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            val lock = wifiLock ?: manager.createWifiLock(mode, "Ghostpad:controller").apply {
                setReferenceCounted(false)
                wifiLock = this
            }
            if (!lock.isHeld) lock.acquire()
        } catch (_: Exception) {
            // The controller still works if the device does not grant the optional Wi-Fi lock.
        }
    }

    private fun releaseLowLatencyWifi() {
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (_: Exception) { }
    }

    private fun onConnectButton() {
        if (!connected) showConnectionDialog()
    }

    private fun styleConnectButton() {
        if (!::connectButton.isInitialized || !::toolbar.isInitialized || !::gearButton.isInitialized) return
        // Disconnect is only available in Settings to prevent accidental taps during play.
        connectButton.visibility = if (connected) View.GONE else View.VISIBLE
        connectButton.text = "Connect"
        connectButton.setTextColor(0xFF0A0618.toInt())
        val shape = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xFF2CE8F5.toInt(), 0xFFFF4FD8.toInt())).apply {
            cornerRadius = dp(15).toFloat()
            setStroke(dp(1), 0xFFCFFBFF.toInt())
        }
        connectButton.background = RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), shape, null)
        toolbar.visibility = if (connected) View.GONE else View.VISIBLE
        gearButton.visibility = if (connected) View.VISIBLE else View.GONE
        if (connected) hideSystemBars() else showSystemBars()
    }

    private fun confirmDisconnect() {
        AlertDialog.Builder(this)
            .setTitle("Disconnect?")
            .setMessage("This will stop the controller until you connect again.")
            .setNegativeButton("Stay connected", null)
            .setPositiveButton("Disconnect") { _, _ -> disconnect() }
            .show().also(::styleDialog)
    }

    private fun disconnect() {
        session?.close()
        session = newSession()
        controls.reset()
        releaseLowLatencyWifi()
        haptics.stop()
        connected = false
        styleConnectButton()
        showStatus("Disconnected")
    }

    private fun showStatus(message: String) {
        runOnUiThread {
            if (::status.isInitialized) {
                val connectedNow = message.startsWith("Connected", ignoreCase = true)
                val dot = when {
                    connectedNow -> "● "
                    message.startsWith("Disconnected", ignoreCase = true) || message.startsWith("Offline", ignoreCase = true) -> "● "
                    else -> "◌ "
                }

                status.text = dot + message
                status.tag = message
                status.contentDescription = "Connection status: $message. Tap to read the full message."
                status.setTextColor(when {
                    connectedNow -> 0xFF7BFFB2.toInt()
                    message.startsWith("Disconnected", ignoreCase = true) -> 0xFFFF9BB0.toInt()
                    else -> 0xFFC4B4E8.toInt()
                })
            }
        }
    }

    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            try {
                window.insetsController?.let {
                    it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                    it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } catch (_: NullPointerException) {
                // Some OEM builds can throw before decor is ready.
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
        }
    }

    private fun showSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            try {
                window.insetsController?.let {
                    it.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                    it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } catch (_: NullPointerException) {
                // Some OEM builds can throw before decor is ready.
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
        }
    }

    private fun showFullStatus() {
        val message = status.tag as? String ?: status.text.toString()
        AlertDialog.Builder(this)
            .setTitle("Connection status")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .create()
            .also { it.show(); styleDialog(it) }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun pickBackgroundImage() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        startActivityForResult(intent, backgroundRequestCode)
    }

    private fun pickBackgroundVideo() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
        }
        startActivityForResult(intent, videoRequestCode)
    }

    private fun defaultBackground(): GradientDrawable = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0xFF090617.toInt(), 0xFF170C2C.toInt(), 0xFF070613.toInt()))

    private fun scrim(): GradientDrawable {
        val alpha = (0xC8 - (preferences.backgroundVisibility() / 100f) * 0xB0).toInt().coerceIn(0x18, 0xC8)
        return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf((alpha shl 24) or 0x090617, (alpha shl 24) or 0x170C2C, (alpha shl 24) or 0x070613))
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (requestCode == videoRequestCode) {
                preferences.saveBackgroundVideoUri(uri.toString())
                preferences.saveBackgroundMode("video")
                applyBackground()
                showStatus("Background video set — loops behind controls")
            } else if (requestCode == backgroundRequestCode) {
                preferences.saveBackgroundUri(uri.toString())
                preferences.saveBackgroundMode("photo")
                applyBackground()
                showStatus("Background image set")
            }
        } catch (_: SecurityException) {
            showStatus("Could not keep background permission")
        }
    }

    private val videoSurfaceListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
            val uri = pendingVideoUri ?: activeVideoUri?.takeIf { it.isNotBlank() } ?: preferences.backgroundVideoUri()
            if (preferences.backgroundMode() == "video" && uri.isNotBlank()) startBackgroundVideo(uri)
        }
        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit
        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
            releaseBackgroundVideo()
            return true
        }
        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
            val now = System.currentTimeMillis()
            if (now - lastVideoFrameMs < 40) return
            lastVideoFrameMs = now
            renderVideoFrame()
        }
    }

    private fun centerCrop(bitmap: Bitmap, targetWidth: Int, targetHeight: Int): Bitmap {
        if (targetWidth <= 0 || targetHeight <= 0 || bitmap.width <= 0 || bitmap.height <= 0) return bitmap
        val targetRatio = targetWidth.toFloat() / targetHeight
        val sourceRatio = bitmap.width.toFloat() / bitmap.height
        return if (sourceRatio > targetRatio) {
            val cropWidth = (bitmap.height * targetRatio).toInt().coerceIn(1, bitmap.width)
            Bitmap.createBitmap(bitmap, (bitmap.width - cropWidth) / 2, 0, cropWidth, bitmap.height)
        } else {
            val cropHeight = (bitmap.width / targetRatio).toInt().coerceIn(1, bitmap.height)
            Bitmap.createBitmap(bitmap, 0, (bitmap.height - cropHeight) / 2, bitmap.width, cropHeight)
        }
    }

    private var videoBufferWidth = 0
    private var videoBufferHeight = 0
    private var videoCroppedBitmap: Bitmap? = null

    private fun configureVideoBuffer(videoW: Int, videoH: Int) {
        if (videoW <= 0 || videoH <= 0) return
        val scale = minOf(1f, 1280f / videoW)
        val bufW = (videoW * scale).toInt().coerceIn(16, 1920)
        val bufH = (videoH * scale).toInt().coerceIn(16, 1080)
        if (bufW == videoBufferWidth && bufH == videoBufferHeight) return
        videoBufferWidth = bufW
        videoBufferHeight = bufH
        videoFrameBitmap = null
        videoCroppedBitmap = null
        try {
            backgroundVideoView?.surfaceTexture?.setDefaultBufferSize(bufW, bufH)
        } catch (_: Exception) {
        }
    }

    // Uses the exact same full-screen center-cropped image path as photo backgrounds.
    private fun renderVideoFrame() {
        val view = backgroundVideoView ?: return
        val photoView = backgroundPhotoView ?: return
        if (preferences.backgroundMode() != "video" || backgroundPlayer == null) return
        if (view.surfaceTexture == null) return
        if (videoBufferWidth <= 0 || videoBufferHeight <= 0) return
        val frame = videoFrameBitmap ?: Bitmap.createBitmap(
            videoBufferWidth, videoBufferHeight, Bitmap.Config.ARGB_8888).also { videoFrameBitmap = it }
        try {
            view.getBitmap(frame)
        } catch (_: Exception) {
            return
        }
        val width = rootFrame.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val height = rootFrame.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        if (width <= 0 || height <= 0) return
        val cropped = videoCroppedBitmap?.takeIf { it.width == width && it.height == height }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { videoCroppedBitmap = it }
        val srcRatio = frame.width.toFloat() / frame.height
        val dstRatio = width.toFloat() / height
        val srcRect = if (srcRatio > dstRatio) {
            val cropW = (frame.height * dstRatio).toInt().coerceIn(1, frame.width)
            android.graphics.Rect((frame.width - cropW) / 2, 0, (frame.width - cropW) / 2 + cropW, frame.height)
        } else {
            val cropH = (frame.width / dstRatio).toInt().coerceIn(1, frame.height)
            android.graphics.Rect(0, (frame.height - cropH) / 2, frame.width, (frame.height - cropH) / 2 + cropH)
        }
        android.graphics.Canvas(cropped).drawBitmap(frame, srcRect,
            android.graphics.Rect(0, 0, width, height), null)
        photoView.background = BitmapDrawable(resources, cropped).apply { gravity = Gravity.FILL }
        photoView.visibility = View.VISIBLE
    }

    private fun releaseBackgroundVideo() {
        backgroundPlayer?.let { player ->
            try { player.stop() } catch (_: Exception) { }
            try { player.release() } catch (_: Exception) { }
        }
        backgroundPlayer = null
        activeVideoUri = null
    }

    private fun resetBrokenVideo(message: String) {
        releaseBackgroundVideo()
        backgroundVideoView?.visibility = View.GONE
        preferences.clearBackgroundVideoUri()
        preferences.saveBackgroundMode(if (preferences.backgroundUri().isNotBlank()) "photo" else "gradient")
        applyBackground()
        showStatus(message)
    }

    private fun startBackgroundVideo(uriString: String) {
        val view = backgroundVideoView ?: return
        val surfaceTexture = view.surfaceTexture ?: run {
            pendingVideoUri = uriString
            return
        }
        releaseBackgroundVideo()
        try {
            val player = MediaPlayer().apply {
                setDataSource(this@MainActivity, Uri.parse(uriString))
                isLooping = true
                setVolume(0f, 0f)
                setOnVideoSizeChangedListener { mp, w, h ->
                    configureVideoBuffer(w, h)
                    mp.videoWidth.takeIf { it > 0 }?.let { vw ->
                        mp.videoHeight.takeIf { it > 0 }?.let { vh -> configureVideoBuffer(vw, vh) }
                    }
                }
                setOnPreparedListener { mp ->
                    configureVideoBuffer(mp.videoWidth, mp.videoHeight)
                    mp.start()
                }
                setOnInfoListener { mp, what, _ ->
                    if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                        configureVideoBuffer(mp.videoWidth, mp.videoHeight)
                    }
                    false
                }
                setOnErrorListener { mp, _, _ ->
                    mp.release()
                    backgroundPlayer = null
                    activeVideoUri = null
                    resetBrokenVideo("Background video could not be played; background reset")
                    true
                }
                setSurface(Surface(surfaceTexture))
                prepareAsync()
            }
            backgroundPlayer = player
            activeVideoUri = uriString
            pendingVideoUri = null
        } catch (_: Exception) {
            resetBrokenVideo("Background video could not be read; background reset")
        }
    }

    private fun applyBackground() {
        val mode = preferences.backgroundMode()
        window.setBackgroundDrawable(ColorDrawable(0xFF090617.toInt()))
        rootFrame.background = null
        val mediaActive = mode == "video" || mode == "photo"
        toolbar.background = surfaceDrawable(
            if (mediaActive) 0xBB140C2A.toInt() else 0xEE140C2A.toInt(), 24, 0xFFA855F7.toInt())
        backgroundScrimView?.apply {
            background = if (mediaActive) scrim() else null
            visibility = if (mediaActive) View.VISIBLE else View.GONE
        }
        if (mode == "video" && preferences.backgroundVideoUri().isNotBlank()) {
            val uri = preferences.backgroundVideoUri()
            backgroundPhotoView?.apply {
                if (background == null) background = defaultBackground()
                visibility = View.VISIBLE
            }
            backgroundVideoView?.visibility = View.VISIBLE
            appRoot.background = null
            controls.backgroundImageEnabled = true
            controls.invalidate()
            if (activeVideoUri != uri) startBackgroundVideo(uri)
            return
        }
        releaseBackgroundVideo()
        videoBufferWidth = 0
        videoBufferHeight = 0
        videoFrameBitmap = null
        videoCroppedBitmap = null
        backgroundVideoView?.visibility = View.GONE
        val uriString = if (mode == "photo") preferences.backgroundUri() else ""
        if (uriString.isBlank()) {
            backgroundPhotoView?.apply { background = null; visibility = View.GONE }
            appRoot.background = defaultBackground()
            controls.backgroundImageEnabled = false
            controls.invalidate()
            return
        }
        try {
            val uri = Uri.parse(uriString)
            val bitmap = contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            } ?: throw java.io.IOException("Image could not be decoded")
            val width = rootFrame.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            val height = rootFrame.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
            // Center-crop to fill the entire screen edge to edge with no bars or stretching.
            val cropped = centerCrop(bitmap, width, height)
            backgroundPhotoView?.apply {
                background = BitmapDrawable(resources, cropped).apply { gravity = Gravity.FILL }
                visibility = View.VISIBLE
            }
            appRoot.background = null
            controls.backgroundImageEnabled = true
            controls.invalidate()
        } catch (_: SecurityException) {
            preferences.clearBackgroundUri()
            preferences.saveBackgroundMode("gradient")
            applyBackground()
            showStatus("Saved background permission expired; background reset")
        } catch (_: java.io.IOException) {
            preferences.clearBackgroundUri()
            preferences.saveBackgroundMode("gradient")
            applyBackground()
            showStatus("Saved background image could not be read; background reset")
        }
    }

    private fun surfaceDrawable(color: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            stroke?.let { setStroke(dp(1), it) }
        }

    override fun onStart() {
        super.onStart()
        if (preferences.backgroundMode() == "video" && backgroundPlayer != null && backgroundPlayer?.isPlaying == false) {
            try { backgroundPlayer?.start() } catch (_: Exception) { }
        }
    }

    override fun onStop() {
        try { if (backgroundPlayer?.isPlaying == true) backgroundPlayer?.pause() } catch (_: Exception) { }
        session?.close()
        session = newSession()
        if (::controls.isInitialized) controls.reset()
        releaseLowLatencyWifi()
        haptics.stop()
        if (::status.isInitialized) showStatus("Disconnected")
        super.onStop()
    }

    override fun onDestroy() {
        releaseBackgroundVideo()
        session?.close()
        releaseLowLatencyWifi()
        haptics.stop()
        super.onDestroy()
    }
}
