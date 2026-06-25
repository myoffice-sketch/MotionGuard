package com.motionguard

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.ImageFormat
import android.hardware.camera2.*
import android.media.ImageReader
import android.os.*
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * MotionDetectionService
 * Foreground Service yang berjalan di background, membuka kamera diam-diam,
 * membandingkan frame untuk mendeteksi gerakan, lalu menggetarkan HP.
 */
class MotionDetectionService : Service() {

    // ── Kamera ──────────────────────────────────────────────────────────────
    private var cameraManager: CameraManager? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private val cameraOpenCloseLock = Semaphore(1)
    private lateinit var backgroundThread: HandlerThread
    private lateinit var backgroundHandler: Handler

    // ── Deteksi Gerak ────────────────────────────────────────────────────────
    private var previousFrameData: IntArray? = null
    private var sensitivity = 50          // 0–100
    private var vibrateEnabled = true
    private var motionCooldownMs = 2000L  // jeda antar deteksi
    private var lastMotionTime = 0L

    // ── Notifikasi ──────────────────────────────────────────────────────────
    private val CHANNEL_ONGOING = "motion_ongoing"
    private val CHANNEL_ALERT   = "motion_alert"
    private val NOTIF_ID_FG     = 1
    private val NOTIF_ID_ALERT  = 2

    // ── Binder ──────────────────────────────────────────────────────────────
    private val binder = LocalBinder()

    inner class LocalBinder : Binder() {
        fun getService(): MotionDetectionService = this@MotionDetectionService
    }

    // ── Resolusi frame kecil agar ringan ────────────────────────────────────
    private val FRAME_W = 160
    private val FRAME_H = 120

    // ── Lifecycle ───────────────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        startForeground(NOTIF_ID_FG, buildForegroundNotification())
        startBackgroundThread()
        cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        sensitivity    = intent?.getIntExtra("sensitivity", 50) ?: 50
        vibrateEnabled = intent?.getBooleanExtra("vibrate", true) ?: true
        openCamera()
        broadcastStatus("🟢 Aktif - Memantau gerakan...")
        return START_STICKY
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onDestroy() {
        closeCamera()
        stopBackgroundThread()
        super.onDestroy()
    }

    // ── Public API (dipanggil dari Activity) ────────────────────────────────

    fun setSensitivity(value: Int) { sensitivity = value }
    fun setVibrateEnabled(value: Boolean) { vibrateEnabled = value }

    // ── Background Thread ────────────────────────────────────────────────────

    private fun startBackgroundThread() {
        backgroundThread = HandlerThread("CameraBackground").also { it.start() }
        backgroundHandler = Handler(backgroundThread.looper)
    }

    private fun stopBackgroundThread() {
        backgroundThread.quitSafely()
        try { backgroundThread.join() } catch (e: InterruptedException) { Log.e(TAG, "Thread join error", e) }
    }

    // ── Kamera ──────────────────────────────────────────────────────────────

    private fun openCamera() {
        try {
            val cameraId = getFrontOrBackCamera() ?: return
            if (!cameraOpenCloseLock.tryAcquire(2500, TimeUnit.MILLISECONDS))
                throw RuntimeException("Timeout waiting to lock camera")

            imageReader = ImageReader.newInstance(FRAME_W, FRAME_H, ImageFormat.YUV_420_888, 2).apply {
                setOnImageAvailableListener(onImageAvailable, backgroundHandler)
            }

            cameraManager?.openCamera(cameraId, cameraStateCallback, backgroundHandler)
        } catch (e: Exception) {
            Log.e(TAG, "openCamera error: ${e.message}")
            broadcastStatus("❌ Gagal buka kamera: ${e.message}")
        }
    }

    private fun getFrontOrBackCamera(): String? {
        val manager = cameraManager ?: return null
        // Utamakan kamera depan agar lebih tersembunyi
        for (id in manager.cameraIdList) {
            val chars = manager.getCameraCharacteristics(id)
            val facing = chars.get(CameraCharacteristics.LENS_FACING)
            if (facing == CameraCharacteristics.LENS_FACING_FRONT) return id
        }
        return manager.cameraIdList.firstOrNull()
    }

    private val cameraStateCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            cameraOpenCloseLock.release()
            cameraDevice = camera
            createCaptureSession()
        }
        override fun onDisconnected(camera: CameraDevice) {
            cameraOpenCloseLock.release()
            camera.close()
            cameraDevice = null
        }
        override fun onError(camera: CameraDevice, error: Int) {
            cameraOpenCloseLock.release()
            camera.close()
            cameraDevice = null
            broadcastStatus("❌ Error kamera: $error")
        }
    }

    private fun createCaptureSession() {
        val reader = imageReader ?: return
        val device = cameraDevice ?: return
        try {
            device.createCaptureSession(
                listOf(reader.surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        captureSession = session
                        startRepeatingCapture(session, device)
                    }
                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        broadcastStatus("❌ Konfigurasi kamera gagal")
                    }
                },
                backgroundHandler
            )
        } catch (e: Exception) {
            Log.e(TAG, "createCaptureSession error", e)
        }
    }

    private fun startRepeatingCapture(session: CameraCaptureSession, device: CameraDevice) {
        try {
            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(imageReader!!.surface)
                // Matikan flash & autofocus biar hemat & tidak ketahuan
                set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }
            session.setRepeatingRequest(request.build(), null, backgroundHandler)
        } catch (e: Exception) {
            Log.e(TAG, "startRepeatingCapture error", e)
        }
    }

    private fun closeCamera() {
        try {
            cameraOpenCloseLock.acquire()
            captureSession?.close(); captureSession = null
            cameraDevice?.close();   cameraDevice   = null
            imageReader?.close();    imageReader    = null
        } catch (e: InterruptedException) {
            Log.e(TAG, "Interrupted while closing camera", e)
        } finally {
            cameraOpenCloseLock.release()
        }
    }

    // ── Analisis Frame ───────────────────────────────────────────────────────

    private val onImageAvailable = ImageReader.OnImageAvailableListener { reader ->
        val image = reader.acquireLatestImage() ?: return@OnImageAvailableListener
        try {
            // Ambil channel Y (luminance) saja – cukup untuk deteksi gerak
            val yPlane  = image.planes[0]
            val yBuffer = yPlane.buffer
            val ySize   = yBuffer.remaining()
            val yData   = ByteArray(ySize)
            yBuffer.get(yData)

            // Downsample ke array int kecil
            val frameW   = image.width
            val frameH   = image.height
            val step     = yPlane.rowStride
            val sample   = 4   // ambil 1 piksel dari tiap 4
            val sampled  = IntArray((frameW / sample) * (frameH / sample))
            var idx = 0
            for (row in 0 until frameH step sample) {
                for (col in 0 until frameW step sample) {
                    val byteIdx = row * step + col
                    if (byteIdx < ySize && idx < sampled.size) {
                        sampled[idx++] = yData[byteIdx].toInt() and 0xFF
                    }
                }
            }

            analyzeMotion(sampled)
        } finally {
            image.close()
        }
    }

    private fun analyzeMotion(currentFrame: IntArray) {
        val prev = previousFrameData
        if (prev == null) {
            previousFrameData = currentFrame
            return
        }

        // Hitung perbedaan rata-rata antar frame
        val len = minOf(prev.size, currentFrame.size)
        var totalDiff = 0L
        for (i in 0 until len) {
            totalDiff += abs(currentFrame[i] - prev[i])
        }
        val avgDiff = (totalDiff / len).toInt()          // 0–255

        // Threshold berdasarkan sensitivitas (0–100)
        // sensitivity 0 → threshold tinggi (jarang trigger)
        // sensitivity 100 → threshold rendah (sering trigger)
        val threshold = (255 - (sensitivity * 2.0)).toInt().coerceIn(5, 250)

        previousFrameData = currentFrame

        if (avgDiff > threshold) {
            val now = System.currentTimeMillis()
            if (now - lastMotionTime > motionCooldownMs) {
                lastMotionTime = now
                val motionLevel = ((avgDiff.toFloat() / 255f) * 100).toInt().coerceIn(0, 100)
                onMotionDetected(motionLevel)
            }
        }
    }

    // ── Aksi ketika Gerakan Terdeteksi ───────────────────────────────────────

    private fun onMotionDetected(motionLevel: Int) {
        Log.d(TAG, "🚨 GERAKAN TERDETEKSI! Level: $motionLevel")

        // Getar
        if (vibrateEnabled) vibrateDevice(motionLevel)

        // Notifikasi
        showMotionNotification(motionLevel)

        // Broadcast ke Activity
        val intent = Intent(ACTION_MOTION_DETECTED).apply {
            putExtra("motion_level", motionLevel)
        }
        sendBroadcast(intent)
    }

    private fun vibrateDevice(motionLevel: Int) {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

        // Pola getar: pendek-pendek agar tidak terlalu mencolok
        val pattern = when {
            motionLevel > 70 -> longArrayOf(0, 300, 100, 300, 100, 300)   // kuat
            motionLevel > 40 -> longArrayOf(0, 200, 100, 200)              // sedang
            else             -> longArrayOf(0, 150, 80, 150)               // ringan
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(pattern, -1)
        }
    }

    // ── Notifikasi ──────────────────────────────────────────────────────────

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nmgr = getSystemService(NotificationManager::class.java)

            // Channel foreground (silent, persistent)
            NotificationChannel(CHANNEL_ONGOING, "Motion Guard Aktif",
                NotificationManager.IMPORTANCE_LOW).apply {
                description = "Notifikasi bahwa monitoring sedang berjalan"
                setSound(null, null)
                enableVibration(false)
            }.also { nmgr.createNotificationChannel(it) }

            // Channel alert (dengan bunyi/getar)
            NotificationChannel(CHANNEL_ALERT, "Peringatan Gerakan",
                NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Peringatan ketika gerakan terdeteksi"
                enableVibration(false) // getar ditangani manual
                setSound(null, null)
            }.also { nmgr.createNotificationChannel(it) }
        }
    }

    private fun buildForegroundNotification(): Notification {
        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ONGOING)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("🛡 Motion Guard Aktif")
            .setContentText("Memantau gerakan secara diam-diam...")
            .setContentIntent(pi)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private fun showMotionNotification(motionLevel: Int) {
        val levelStr = when {
            motionLevel > 70 -> "🔴 GERAKAN KUAT"
            motionLevel > 40 -> "🟡 GERAKAN SEDANG"
            else             -> "🟢 GERAKAN RINGAN"
        }

        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date())

        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notif = NotificationCompat.Builder(this, CHANNEL_ALERT)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("⚠️ Gerakan Terdeteksi!")
            .setContentText("$levelStr pada $time")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVibrate(null)   // getar ditangani manual di vibrateDevice()
            .build()

        if (NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            try {
                NotificationManagerCompat.from(this)
                    .notify(NOTIF_ID_ALERT, notif)
            } catch (e: SecurityException) {
                Log.e(TAG, "Notification permission missing", e)
            }
        }
    }

    private fun broadcastStatus(status: String) {
        sendBroadcast(Intent(ACTION_STATUS_UPDATE).apply {
            putExtra("status", status)
        })
    }

    // ── Constants ────────────────────────────────────────────────────────────

    companion object {
        const val ACTION_MOTION_DETECTED = "com.motionguard.MOTION_DETECTED"
        const val ACTION_STATUS_UPDATE   = "com.motionguard.STATUS_UPDATE"
        private const val TAG = "MotionDetectionService"
    }
}
