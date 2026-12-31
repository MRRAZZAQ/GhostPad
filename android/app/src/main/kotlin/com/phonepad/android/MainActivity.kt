package com.phonepad.android

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.Typeface
import android.net.Uri
import android.widget.ImageView
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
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
    private lateinit var toolbar: LinearLayout
    private lateinit var input: GamepadInputState
    private lateinit var haptics: PhoneHaptics
    private lateinit var preferences: ControllerPreferences
    private lateinit var appRoot: LinearLayout
    private var session: PhoneSessionClient? = null
    @Volatile private var sessionEpoch = 0
    private var wifiLock: WifiManager.WifiLock? = null
    private var connected = false

    private val backgroundRequestCode = 8421

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_FULLSCREEN)
        showSystemBars()
        input = GamepadInputState()
        haptics = PhoneHaptics(this)
        preferences = ControllerPreferences(this)
        val saved = preferences.read()
        haptics.intensity = saved.hapticIntensityPercent
        input.configure(saved.deadZonePercent / 100f, saved.sensitivityPercent / 100f)
        input.setInvertY(saved.invertStickY)
        setContentView(buildLayout())
        applyBackground()
        session = newSession()
    }

    private fun buildLayout(): View {
        val frame = FrameLayout(this)
        appRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF070812.toInt(), 0xFF120B22.toInt(), 0xFF05070D.toInt()))
            setPadding(dp(10), dp(8), dp(10), dp(6))
        }
        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(12), dp(8))
            background = surfaceDrawable(0xEE141326.toInt(), 22, 0xFF7B4DFF.toInt())
            elevation = dp(8).toFloat()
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
            setTextColor(0xFF7F95AA.toInt())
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
            textSize = 18f
            isAllCaps = false
            setPadding(0, 0, 0, 0)
            setTextColor(0xFFF1DEFF.toInt())
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = surfaceDrawable(0xEE141326.toInt(), 19, 0xFF7657FF.toInt())
            elevation = dp(6).toFloat()
            contentDescription = "Ghostpad settings"
            setOnClickListener { showSettingsDialog() }
        }
        frame.addView(appRoot, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT))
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
            setPadding(dp(10), 0, dp(10), 0)
            background = surfaceDrawable(0xFF18132C.toInt(), 16, 0xFF5C3FCB.toInt())
            visibility = View.GONE
        }
        selectedControl = TextView(this).apply {
            text = "A"
            textSize = 12f
            setTextColor(0xFFE9EDF4.toInt())
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = surfaceDrawable(0xFF302B4A.toInt(), 12, 0xFF7657FF.toInt())
            setPadding(dp(10), 0, dp(10), 0)
        }
        selectedSize = SeekBar(this).apply {
            max = 150
            progress = 50
            progressTintList = ColorStateList.valueOf(0xFF72F1FF.toInt())
            thumbTintList = ColorStateList.valueOf(0xFFF1DEFF.toInt())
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
        bar.addView(toolbarButton("Reset", controls::resetLayout))
        bar.addView(toolbarButton("Done", ::toggleLayoutEditor))
        return bar
    }

    private fun toolbarButton(label: String, action: () -> Unit, primary: Boolean = false): Button = Button(this).apply {
        text = label
        textSize = 11f
        isAllCaps = false
        letterSpacing = .02f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(if (primary) 0xFF06131B.toInt() else 0xFFE4EDF8.toInt())
        minWidth = dp(58)
        minHeight = dp(40)
        setPadding(dp(14), 0, dp(14), 0)
        val colors = if (primary) intArrayOf(0xFF72F1FF.toInt(), 0xFFA84FFF.toInt()) else intArrayOf(0xFF302B4A.toInt(), 0xFF171425.toInt())
        val shape = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors).apply {
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), if (primary) 0xFFBDFBFF.toInt() else 0xFF7657FF.toInt())
        }
        background = RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), shape, null)
        elevation = dp(if (primary) 4 else 2).toFloat()
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply {
            marginStart = dp(6)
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
            showStatus("Drag to move. Use size +/- and Hide/Show for the selected control.")
            refreshHideButton()
        } else {
            val hiddenCount = controls.hiddenCount()
            val hiddenNote = if (hiddenCount > 0) " • $hiddenCount hidden" else ""
            showStatus((if (connected) "Connected controller ready" else "Controller ready") + hiddenNote)
        }
    }

    private fun refreshHideButton() {
        if (::hideButton.isInitialized && ::controls.isInitialized) {
            hideButton.text = if (controls.isSelectedVisible()) "Hide" else "Show"
        }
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
            it.progressTintList = ColorStateList.valueOf(0xFF62D9EE.toInt())
            it.thumbTintList = ColorStateList.valueOf(0xFFD4F7FF.toInt())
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
            setTextColor(0xFFDDE8F4.toInt())
            buttonTintList = ColorStateList.valueOf(0xFF62D9EE.toInt())
            isChecked = saved.invertStickY
            setOnCheckedChangeListener { _, enabled ->
                input.setInvertY(enabled)
                preferences.saveInvertStickY(enabled)
            }
        })
        var settingsDialog: AlertDialog? = null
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
                    danger -> intArrayOf(0xFF4A2831.toInt(), 0xFF331C23.toInt())
                    primary -> intArrayOf(0xFF83E9F7.toInt(), 0xFF4CC9E0.toInt())
                    else -> intArrayOf(0xFF26384C.toInt(), 0xFF192638.toInt())
                }
                setTextColor(when {
                    danger -> 0xFFFFD9DE.toInt()
                    primary -> 0xFF06131B.toInt()
                    else -> 0xFFE4EDF8.toInt()
                })
                val shape = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors).apply {
                    cornerRadius = dp(14).toFloat()
                    setStroke(dp(1), when {
                        danger -> 0xFF7A4452.toInt()
                        primary -> 0xFF9CF1FC.toInt()
                        else -> 0xFF344B61.toInt()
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
        body.addView(settingsAction("Choose background image") {
            settingsDialog?.dismiss()
            pickBackgroundImage()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        body.addView(settingsAction("Reset background", enabled = preferences.backgroundUri().isNotBlank()) {
            settingsDialog?.dismiss()
            preferences.clearBackgroundUri()
            applyBackground()
            showStatus("Background reset")
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        body.addView(settingsAction(if (connected) "Disconnect from PC" else "Not connected", danger = connected, enabled = connected) {
            settingsDialog?.dismiss()
            confirmDisconnect()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        body.addView(TextView(this).apply {
            text = "Test phone vibration"
            setTextColor(0xFFDDE8F4.toInt())
            textSize = 14f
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
            setTextColor(0xFF606873.toInt())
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
        dialog.window?.setBackgroundDrawable(surfaceDrawable(0xFF111B29.toInt(), 24, 0xFF30465C.toInt()))
        val titleId = resources.getIdentifier("alertTitle", "id", "android")
        dialog.findViewById<TextView>(titleId)?.apply {
            setTextColor(0xFFF2F7FF.toInt())
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE).forEach { which ->
            dialog.getButton(which)?.apply {
                isAllCaps = false
                setTextColor(0xFF78E3F1.toInt())
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                background = surfaceDrawable(0xFF1A2A3B.toInt(), 14, 0xFF344D64.toInt())
            }
        }
    }

    private fun settingLabel() = TextView(this).apply {
        setTextColor(0xFFDDE8F4.toInt())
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
        connectButton.setTextColor(0xFF06131B.toInt())
        val shape = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xFF72F1FF.toInt(), 0xFFA84FFF.toInt())).apply {
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), 0xFFBDFBFF.toInt())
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
                    connectedNow -> 0xFF7BE3A2.toInt()
                    message.startsWith("Disconnected", ignoreCase = true) -> 0xFFFFB4A8.toInt()
                    else -> 0xFF9BC9DF.toInt()
                })
            }
        }
    }

    private fun hideSystemBars() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
    }

    private fun showSystemBars() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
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

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != backgroundRequestCode || resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            preferences.saveBackgroundUri(uri.toString())
            applyBackground()
            showStatus("Background image set")
        } catch (_: SecurityException) {
            showStatus("Could not keep background image permission")
        }
    }

    private fun applyBackground() {
        val uriString = preferences.backgroundUri()
        if (uriString.isBlank()) {
            appRoot.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF070812.toInt(), 0xFF120B22.toInt(), 0xFF05070D.toInt()))
            controls.backgroundImageEnabled = false
            controls.invalidate()
            return
        }
        try {
            val uri = Uri.parse(uriString)
            val bitmap = contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            } ?: throw java.io.IOException("Image could not be decoded")
            val image = BitmapDrawable(resources, bitmap).apply {
                gravity = Gravity.FILL
            }
            val overlay = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xB8070812.toInt(), 0xB8120B22.toInt(), 0xB805070D.toInt()))
            appRoot.background = LayerDrawable(arrayOf(image, overlay))
            controls.backgroundImageEnabled = true
            controls.invalidate()
        } catch (_: SecurityException) {
            preferences.clearBackgroundUri()
            applyBackground()
            showStatus("Saved background permission expired; background reset")
        } catch (_: java.io.IOException) {
            preferences.clearBackgroundUri()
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

    override fun onStop() {
        session?.close()
        session = newSession()
        if (::controls.isInitialized) controls.reset()
        releaseLowLatencyWifi()
        haptics.stop()
        if (::status.isInitialized) showStatus("Disconnected")
        super.onStop()
    }

    override fun onDestroy() {
        session?.close()
        releaseLowLatencyWifi()
        haptics.stop()
        super.onDestroy()
    }
}
