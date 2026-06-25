package com.motionguard

import android.Manifest
import android.app.AlertDialog
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private var motionService: MotionDetectionService? = null
    private var isServiceBound = false

    // UI Elements
    private lateinit var btnToggle: Button
    private lateinit var btnScreenOff: Button
    private lateinit var tvStatus: TextView
    private lateinit var tvMotionCount: TextView
    private lateinit var tvSensitivity: TextView
    private lateinit var seekBarSensitivity: SeekBar
    private lateinit var switchVibrate: Switch
    private lateinit var switchSound: Switch
    private lateinit var progressBar: ProgressBar
    private lateinit var tvLastDetected: TextView
    private lateinit var cardStatus: View
    private lateinit var layoutSettings: View
    private lateinit var tvMotionLevel: TextView

    private var motionCount = 0
    private var isMonitoring = false

    // BroadcastReceiver untuk update dari service
    private val motionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                MotionDetectionService.ACTION_MOTION_DETECTED -> {
                    motionCount++
                    val motionLevel = intent.getIntExtra("motion_level", 0)
                    runOnUiThread {
                        updateMotionUI(motionLevel)
                    }
                }
                MotionDetectionService.ACTION_STATUS_UPDATE -> {
                    val status = intent.getStringExtra("status") ?: ""
                    runOnUiThread {
                        tvStatus.text = status
                    }
                }
            }
        }
    }

    // ServiceConnection
    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            val binder = service as MotionDetectionService.LocalBinder
            motionService = binder.getService()
            isServiceBound = true
            updateUI(true)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            motionService = null
            isServiceBound = false
            updateUI(false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        initViews()
        setupListeners()
        checkAndRequestPermissions()
    }

    private fun initViews() {
        btnToggle = findViewById(R.id.btnToggle)
        btnScreenOff = findViewById(R.id.btnScreenOff)
        tvStatus = findViewById(R.id.tvStatus)
        tvMotionCount = findViewById(R.id.tvMotionCount)
        tvSensitivity = findViewById(R.id.tvSensitivity)
        seekBarSensitivity = findViewById(R.id.seekBarSensitivity)
        switchVibrate = findViewById(R.id.switchVibrate)
        switchSound = findViewById(R.id.switchSound)
        progressBar = findViewById(R.id.progressBar)
        tvLastDetected = findViewById(R.id.tvLastDetected)
        cardStatus = findViewById(R.id.cardStatus)
        layoutSettings = findViewById(R.id.layoutSettings)
        tvMotionLevel = findViewById(R.id.tvMotionLevel)

        switchVibrate.isChecked = true
        seekBarSensitivity.progress = 50
        updateSensitivityLabel(50)
    }

    private fun setupListeners() {
        btnToggle.setOnClickListener {
            if (isMonitoring) {
                stopMonitoring()
            } else {
                startMonitoring()
            }
        }

        btnScreenOff.setOnClickListener {
            // Matikan layar tapi tetap jalan di background
            val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                // Biarkan service terus berjalan
                moveTaskToBack(true)
                Toast.makeText(this, "📱 Layar bisa dimatikan. Monitoring tetap aktif!", Toast.LENGTH_LONG).show()
            }
        }

        seekBarSensitivity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                updateSensitivityLabel(progress)
                motionService?.setSensitivity(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        })

        switchVibrate.setOnCheckedChangeListener { _, isChecked ->
            motionService?.setVibrateEnabled(isChecked)
        }
    }

    private fun updateSensitivityLabel(progress: Int) {
        val label = when {
            progress < 25 -> "Rendah"
            progress < 50 -> "Sedang"
            progress < 75 -> "Tinggi"
            else -> "Sangat Tinggi"
        }
        tvSensitivity.text = "Sensitivitas: $label ($progress%)"
    }

    private fun startMonitoring() {
        if (!hasRequiredPermissions()) {
            checkAndRequestPermissions()
            return
        }

        val serviceIntent = Intent(this, MotionDetectionService::class.java).apply {
            putExtra("sensitivity", seekBarSensitivity.progress)
            putExtra("vibrate", switchVibrate.isChecked)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }

        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)
        isMonitoring = true
        motionCount = 0
        updateUI(true)
    }

    private fun stopMonitoring() {
        if (isServiceBound) {
            unbindService(serviceConnection)
            isServiceBound = false
        }
        stopService(Intent(this, MotionDetectionService::class.java))
        isMonitoring = false
        motionService = null
        updateUI(false)
    }

    private fun updateUI(monitoring: Boolean) {
        isMonitoring = monitoring
        btnToggle.text = if (monitoring) "⏹ STOP MONITORING" else "▶ MULAI MONITORING"
        btnToggle.setBackgroundColor(
            if (monitoring) getColor(android.R.color.holo_red_dark)
            else getColor(android.R.color.holo_green_dark)
        )
        btnScreenOff.isEnabled = monitoring
        btnScreenOff.alpha = if (monitoring) 1.0f else 0.4f

        tvStatus.text = if (monitoring) "🟢 Aktif - Memantau gerakan..." else "🔴 Tidak aktif"
        progressBar.visibility = if (monitoring) View.VISIBLE else View.GONE
        tvMotionCount.text = "Gerakan Terdeteksi: $motionCount"
    }

    private fun updateMotionUI(motionLevel: Int) {
        motionCount++
        tvMotionCount.text = "Gerakan Terdeteksi: $motionCount"

        val now = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date())
        tvLastDetected.text = "Terakhir: $now"
        tvLastDetected.visibility = View.VISIBLE

        val levelStr = when {
            motionLevel > 70 -> "🔴 TINGGI"
            motionLevel > 40 -> "🟡 SEDANG"
            else -> "🟢 RENDAH"
        }
        tvMotionLevel.text = "Level Gerakan: $levelStr ($motionLevel%)"
        tvMotionLevel.visibility = View.VISIBLE
    }

    private fun hasRequiredPermissions(): Boolean {
        val cameraOk = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        val notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
        } else true
        return cameraOk && notifOk
    }

    private fun checkAndRequestPermissions() {
        val permissions = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val missing = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), PERMISSION_REQUEST_CODE)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSION_REQUEST_CODE) {
            if (grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                Toast.makeText(this, "Izin diberikan! Siap monitoring.", Toast.LENGTH_SHORT).show()
            } else {
                AlertDialog.Builder(this)
                    .setTitle("Izin Diperlukan")
                    .setMessage("Aplikasi memerlukan izin Kamera dan Notifikasi untuk berfungsi.")
                    .setPositiveButton("Coba Lagi") { _, _ -> checkAndRequestPermissions() }
                    .setNegativeButton("Batal", null)
                    .show()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter().apply {
            addAction(MotionDetectionService.ACTION_MOTION_DETECTED)
            addAction(MotionDetectionService.ACTION_STATUS_UPDATE)
        }
        registerReceiver(motionReceiver, filter, RECEIVER_NOT_EXPORTED)
    }

    override fun onPause() {
        super.onPause()
        try { unregisterReceiver(motionReceiver) } catch (e: Exception) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isServiceBound) {
            unbindService(serviceConnection)
        }
    }

    companion object {
        private const val PERMISSION_REQUEST_CODE = 1001
    }
}
