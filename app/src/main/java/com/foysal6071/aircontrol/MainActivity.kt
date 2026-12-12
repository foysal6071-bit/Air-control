package com.foysal6071.aircontrol

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {
    private val prefs by lazy { getSharedPreferences(CameraGestureService.PREFS, MODE_PRIVATE) }
    private lateinit var statusText: TextView
    private lateinit var sensitivityText: TextView
    private lateinit var sensitivityBar: SeekBar

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) continueStart() else Toast.makeText(this, "Camera permission is required for hand tracking.", Toast.LENGTH_LONG).show()
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { continueStart() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.status_text)
        sensitivityText = findViewById(R.id.sensitivity_text)
        sensitivityBar = findViewById(R.id.sensitivity_bar)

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

        findViewById<Button>(R.id.start_button).setOnClickListener { requestStart() }
        findViewById<Button>(R.id.stop_button).setOnClickListener {
            stopService(Intent(this, CameraGestureService::class.java))
            updateStatus()
        }
        findViewById<Button>(R.id.overlay_button).setOnClickListener { openOverlaySettings() }
        findViewById<Button>(R.id.accessibility_button).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.calibrate_button).setOnClickListener {
            prefs.edit().putBoolean(CameraGestureService.KEY_CALIBRATE, true).apply()
            Toast.makeText(this, "Calibration reset. Hold your open hand in the center, then move it.", Toast.LENGTH_LONG).show()
        }
        updateStatus()
    }

    override fun onResume() {
        super.onResume()
        if (::statusText.isInitialized) updateStatus()
    }

    private fun requestStart() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow display over other apps, then press Start again.", Toast.LENGTH_LONG).show()
            openOverlaySettings()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            cameraPermission.launch(Manifest.permission.CAMERA)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        continueStart()
    }

    private fun continueStart() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        if (!Settings.canDrawOverlays(this)) {
            openOverlaySettings()
            return
        }
        ContextCompat.startForegroundService(this, Intent(this, CameraGestureService::class.java))
        Toast.makeText(this, "Air Mouse started. Keep your hand visible to the front camera.", Toast.LENGTH_LONG).show()
        updateStatus()
    }

    private fun openOverlaySettings() {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        startActivity(intent)
    }

    private fun updateSensitivityLabel() {
        sensitivityText.text = "Cursor sensitivity: ${sensitivityBar.progress.coerceAtLeast(1)}%"
    }

    private fun updateStatus() {
        val overlay = Settings.canDrawOverlays(this)
        val camera = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        statusText.text = "Overlay: ${if (overlay) "Allowed" else "Not allowed"}   •   Camera: ${if (camera) "Allowed" else "Not allowed"}\nClick access: enable AirControl in Android Accessibility settings."
    }
}
