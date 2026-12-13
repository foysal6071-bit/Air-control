package com.foysal6071.aircontrol

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : AppCompatActivity() {
    private val prefs by lazy { getSharedPreferences(CameraGestureService.PREFS, MODE_PRIVATE) }
    private lateinit var statusText: TextView
    private lateinit var sensitivityText: TextView
    private lateinit var sensitivityBar: SeekBar

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) Toast.makeText(this, "Camera access is required for hand tracking.", Toast.LENGTH_LONG).show()
        updateStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        setContentView(R.layout.activity_main)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main_root)) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(view.paddingLeft, bars.top + dp(12), view.paddingRight, bars.bottom + dp(20))
            insets
        }

        statusText = findViewById(R.id.status_text)
        sensitivityText = findViewById(R.id.sensitivity_text)
        sensitivityBar = findViewById(R.id.sensitivity_bar)
        val mirrorSwitch = findViewById<com.google.android.material.switchmaterial.SwitchMaterial>(R.id.mirror_control_switch)
        mirrorSwitch.isChecked = prefs.getBoolean(CameraGestureService.KEY_MIRROR_CONTROL, false)
        mirrorSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(CameraGestureService.KEY_MIRROR_CONTROL, checked).apply()
            Toast.makeText(this, if (checked) "Mirror control enabled: both cursor axes are reversed." else "Mirror control disabled: normal cursor directions restored.", Toast.LENGTH_SHORT).show()
        }
        sensitivityBar.max = 100
        sensitivityBar.progress = prefs.getInt(CameraGestureService.KEY_SENSITIVITY, 50).coerceIn(1, 100)
        updateSensitivityLabel()
        sensitivityBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val value = progress.coerceAtLeast(1)
                prefs.edit().putInt(CameraGestureService.KEY_SENSITIVITY, value).apply()
                updateSensitivityLabel()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        findViewById<Button>(R.id.camera_button).setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                cameraPermission.launch(Manifest.permission.CAMERA)
            } else Toast.makeText(this, "Camera permission is already allowed.", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.overlay_button).setOnClickListener { openOverlaySettings() }
        findViewById<Button>(R.id.accessibility_button).setOnClickListener { requestAccessibilitySetup() }
        findViewById<Button>(R.id.start_button).setOnClickListener { requestStart() }
        findViewById<Button>(R.id.stop_button).setOnClickListener {
            stopService(Intent(this, CameraGestureService::class.java))
            stopService(Intent(this, EyeControlService::class.java))
            updateStatus()
            Toast.makeText(this, "AirControl stopped.", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.calibrate_button).setOnClickListener {
            prefs.edit().putBoolean(CameraGestureService.KEY_CALIBRATE, true).putBoolean(EyeControlService.KEY_CALIBRATE, true).apply()
            Toast.makeText(this, "Center calibration reset. Look straight at the screen center, then tap this again.", Toast.LENGTH_LONG).show()
        }
        findViewById<Button>(R.id.privacy_button).setOnClickListener { showPrivacyPolicy() }
        updateStatus()
        showModeChooser()
    }

    override fun onResume() {
        super.onResume()
        if (::statusText.isInitialized) updateStatus()
    }

    private fun showModeChooser() {
        val current = prefs.getString(KEY_CONTROL_MODE, MODE_HAND) ?: MODE_HAND
        AlertDialog.Builder(this)
            .setTitle("Choose control mode")
            .setMessage("Only one tracking mode runs at a time.")
            .setSingleChoiceItems(arrayOf("Hand Control", "Eye Control"), if (current == MODE_EYE) 1 else 0) { dialog, which ->
                prefs.edit().putString(KEY_CONTROL_MODE, if (which == 1) MODE_EYE else MODE_HAND).apply()
                stopService(Intent(this, CameraGestureService::class.java))
                stopService(Intent(this, EyeControlService::class.java))
                updateStatus()
                dialog.dismiss()
            }
            .setPositiveButton("Continue", null)
            .show()
    }

    private fun requestStart() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            cameraPermission.launch(Manifest.permission.CAMERA)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            openOverlaySettings()
            Toast.makeText(this, "Allow AirControl to display over other apps, then tap Start.", Toast.LENGTH_LONG).show()
            return
        }
        if (!prefs.getBoolean(KEY_ACCESSIBILITY_DISCLOSURE_ACCEPTED, false)) {
            requestAccessibilitySetup()
            return
        }
        if (!isAccessibilityEnabled()) {
            openAccessibilitySettings()
            Toast.makeText(this, "Enable AirControl Click Service, then tap Start again.", Toast.LENGTH_LONG).show()
            return
        }
        continueStart()
    }

    private fun continueStart() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED ||
            !Settings.canDrawOverlays(this) || !isAccessibilityEnabled()) {
            updateStatus()
            return
        }
        val eyeMode = prefs.getString(KEY_CONTROL_MODE, MODE_HAND) == MODE_EYE
        stopService(Intent(this, CameraGestureService::class.java))
        stopService(Intent(this, EyeControlService::class.java))
        val service = if (eyeMode) EyeControlService::class.java else CameraGestureService::class.java
        ContextCompat.startForegroundService(this, Intent(this, service))
        Toast.makeText(this, if (eyeMode) "Eye Control starting. Look around; blink twice to click." else "Hand Control starting. Show your open palm to move the cursor.", Toast.LENGTH_LONG).show()
        updateStatus()
    }

    private fun requestAccessibilitySetup() {
        if (!prefs.getBoolean(KEY_ACCESSIBILITY_DISCLOSURE_ACCEPTED, false)) {
            AlertDialog.Builder(this)
                .setTitle("Why AirControl needs Accessibility")
                .setMessage(
                    """AirControl uses Android Accessibility only to perform the control gestures you request: a tap after the hand fist gesture, or a tap after two deliberate blinks in Eye Control, plus a short scroll when you deliberately look at the top or bottom edge. It does not read screen text, inspect other app content, record your screen, or send accessibility data to a server. Camera tracking is processed on this device.

You choose whether to enable this permission, and you can turn it off at any time in Android Settings."""
                )
                .setNegativeButton("Not now", null)
                .setPositiveButton("I understand — continue") { _, _ ->
                    prefs.edit().putBoolean(KEY_ACCESSIBILITY_DISCLOSURE_ACCEPTED, true).apply()
                    openAccessibilitySettings()
                }
                .show()
        } else {
            openAccessibilitySettings()
        }
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun openOverlaySettings() {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        startActivity(intent)
    }

    private fun isAccessibilityEnabled(): Boolean {
        val expected = ComponentName(this, AirControlAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    private fun updateSensitivityLabel() {
        sensitivityText.text = "Cursor sensitivity"
        findViewById<TextView>(R.id.sensitivity_value).text = "${sensitivityBar.progress.coerceAtLeast(1)}%"
    }

    private fun updateStatus() {
        val camera = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val overlay = Settings.canDrawOverlays(this)
        val accessibility = isAccessibilityEnabled()
        findViewById<TextView>(R.id.camera_status).text = if (camera) "Allowed" else "Required"
        findViewById<TextView>(R.id.overlay_status).text = if (overlay) "Allowed" else "Required"
        findViewById<TextView>(R.id.click_status).text = if (accessibility) "Enabled" else "Required"
        statusText.text = when {
            CameraGestureService.isRunning -> "HAND CONTROL IS ACTIVE"
            EyeControlService.isRunning -> "EYE CONTROL IS ACTIVE"
            camera && overlay && accessibility -> "ALL SET — READY TO START"
            else -> "COMPLETE SETUP TO GET STARTED"
        }
        val running = CameraGestureService.isRunning || EyeControlService.isRunning
        findViewById<Button>(R.id.start_button).isEnabled = !running
        findViewById<Button>(R.id.stop_button).isEnabled = running
    }

    private fun showPrivacyPolicy() {
        val message = """
            AIRCONTROL PRIVACY POLICY
            Last updated: 13 December 2026

            Camera: The front camera is used only to detect hand landmarks for cursor movement and gestures. Camera frames for hand and eye tracking are processed on your device and are not uploaded or stored by AirControl.

            Accessibility: If you enable the Android Accessibility Service, AirControl uses it only to perform a tap at the current cursor position after the open-palm-to-fist gesture. AirControl does not retrieve screen contents, read text, monitor other apps, or collect accessibility events.

            Permissions: Camera is needed for hand tracking, Display over other apps is needed to show the cursor, Accessibility is needed to perform requested taps and eye-scroll gestures, and notifications are used for the active foreground-service notice.

            Data and sharing: AirControl does not create an account, use advertising or analytics SDKs, or send personal data to the developer or third parties. Sensitivity and calibration preferences remain on your device.

            Retention and deletion: Settings are stored locally. Uninstall AirControl to remove its app data. You can revoke permissions at any time in Android Settings.

            Contact: GitHub profile @foysal6071-bit.
        """.trimIndent()
        val content = android.widget.TextView(this).apply {
            text = message
            setTextColor(Color.rgb(224, 233, 250))
            textSize = 14f
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(dp(22), dp(12), dp(22), dp(12))
        }
        val scroll = android.widget.ScrollView(this).apply { addView(content) }
        AlertDialog.Builder(this)
            .setTitle("Privacy & data")
            .setView(scroll)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val KEY_CONTROL_MODE = "control_mode"
        private const val MODE_HAND = "hand"
        private const val MODE_EYE = "eye"
        private const val KEY_ACCESSIBILITY_DISCLOSURE_ACCEPTED = "accessibility_disclosure_accepted"
    }
}
