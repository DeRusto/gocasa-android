package io.github.derusto.gocasa.display.camerawake

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import io.github.derusto.gocasa.display.WallDisplayActivity
import io.github.derusto.gocasa.display.DisplayMode
import io.github.derusto.gocasa.display.WallSettings

/**
 * Camera wake: a `camera` foreground service that runs the front camera through Camera2 into the
 * [CameraWakeDetector] and, on motion, brings the Wall Activity up, which turns the screen on.
 * The Wall Activity starts it (Android allows that only while the Wall is visible) and stops it
 * when the page turns Camera wake off. All camera work runs on one background thread.
 */
class CameraWakeService : Service() {
    private lateinit var thread: HandlerThread
    private lateinit var camera: Handler
    private lateinit var cpuWakeLock: PowerManager.WakeLock
    private val recovery = CameraRecovery()
    private val settings by lazy { WallSettings(this) }
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var stopping = false

    // Touched only on the camera thread.
    private var pendingOpens = 0
    private val closingCameras = mutableSetOf<CameraDevice>()
    private var cameraCleanupStarted = false
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var detector: CameraWakeDetector? = null
    private var gate = FrameRateGate()
    private val reopenCamera = Runnable { openCamera() }
    private val checkForStall = Runnable { watchForStall() }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout") // Held until the service stops, which releases it.
    override fun onCreate() {
        super.onCreate()
        if (settings.displayMode != DisplayMode.WALL) return
        activeServices++
        thread = HandlerThread("camera-wake").apply { start() }
        camera = Handler(thread.looper)
        // A foreground service keeps the process alive but not the CPU awake once lockNow() has
        // put the screen off, so hold the CPU for as long as the camera runs, as VACA does.
        cpuWakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "gocasa:camera-wake")
            .apply { setReferenceCounted(false); acquire() }
        camera.post(reopenCamera)
        camera.post(checkForStall)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!::camera.isInitialized || settings.displayMode != DisplayMode.WALL) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            goForeground()
        } catch (e: RuntimeException) {
            // A restart by the system while the Wall is hidden may not be allowed a camera
            // service. The Wall starts it again next time it is shown.
            Log.w(TAG, "Camera wake can't run in the foreground now", e)
            stopSelf()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (::camera.isInitialized) {
            stopping = true
            camera.post {
                cameraCleanupStarted = true
                camera.removeCallbacks(checkForStall)
                releaseCamera()
                finishCameraCleanup()
            }
            cpuWakeLock.release()
        }
        super.onDestroy()
    }

    // The last camera open may still be delivering its callback on this thread.
    private fun finishCameraCleanup() {
        if (!cameraCleanupStarted || pendingOpens != 0 || closingCameras.isNotEmpty()) return
        cameraCleanupStarted = false
        thread.quitSafely()
        main.post {
            activeServices--
            if (activeServices == 0) {
                CameraWakeStatusBoard.publish(CameraWakeStatus(CameraWakeState.OFF))
                val listeners = releaseListeners.toList()
                releaseListeners.clear()
                listeners.forEach { it() }
            }
        }
    }

    private fun goForeground() {
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Camera wake", NotificationManager.IMPORTANCE_MIN),
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Camera wake is on")
            .setContentText("Nothing is recorded and no frames leave this device.")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) { // The camera type is Android 11's.
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun openCamera() {
        if (stopping || settings.displayMode != DisplayMode.WALL) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "Camera wake has no camera permission")
            stopSelf()
            return
        }
        val manager = getSystemService(CameraManager::class.java)
        val cameraId: String
        val size: CaptureSize
        try {
            cameraId = chooseCamera(manager.cameraIdList.map { CameraInfo(it, facingOf(manager, it)) })
                ?: return retryLater(CameraWakeState.NO_CAMERA, "no front camera and not just one camera")
            val sizes = manager.getCameraCharacteristics(cameraId)
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
                .map { CaptureSize(it.width, it.height) }
            size = chooseCaptureSize(sizes)
                ?: return retryLater(CameraWakeState.NO_CAMERA, "camera $cameraId has no YUV output")
        } catch (e: Exception) {
            return retryLater(CameraWakeState.NO_CAMERA, "can't read the cameras: $e")
        }

        publish(CameraWakeStatus(CameraWakeState.STARTING))
        recovery.onCameraOpened(SystemClock.elapsedRealtime())
        val frames = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
        frames.setOnImageAvailableListener({ onImage(it) }, camera)
        reader = frames
        val callback = object : CameraDevice.StateCallback() {
            private var openPending = true

            fun openCompleted() {
                if (!openPending) return
                openPending = false
                pendingOpens--
            }

            override fun onOpened(opened: CameraDevice) {
                openCompleted()
                // A stalled open can finish after its reader was replaced by a retry.
                if (stopping || settings.displayMode != DisplayMode.WALL || frames !== reader) {
                    closeCamera(opened)
                } else {
                    device = opened
                    startCapture(opened, frames)
                }
                finishCameraCleanup()
            }

            override fun onDisconnected(closed: CameraDevice) {
                openCompleted()
                onCameraLost(closed, "disconnected")
            }

            override fun onError(closed: CameraDevice, error: Int) {
                openCompleted()
                onCameraLost(closed, "error $error")
            }

            override fun onClosed(closed: CameraDevice) {
                closingCameras.remove(closed)
                finishCameraCleanup()
            }
        }
        pendingOpens++
        try {
            manager.openCamera(cameraId, callback, camera)
        } catch (e: Exception) {
            // CameraAccessException, or SecurityException if the permission was taken away.
            callback.openCompleted()
            retryLater(CameraWakeState.NOT_SENDING_FRAMES, "can't open camera $cameraId: $e")
        }
    }

    private fun startCapture(opened: CameraDevice, frames: ImageReader) {
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(configured: CameraCaptureSession) {
                if (stopping || settings.displayMode != DisplayMode.WALL || device !== opened) return configured.close()
                session = configured
                try {
                    val request = opened.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(frames.surface)
                    }
                    configured.setRepeatingRequest(request.build(), null, camera)
                } catch (e: Exception) {
                    retryLater(CameraWakeState.NOT_SENDING_FRAMES, "can't start frames: $e")
                }
            }

            override fun onConfigureFailed(failed: CameraCaptureSession) {
                if (device === opened) retryLater(CameraWakeState.NOT_SENDING_FRAMES, "capture session failed")
            }
        }
        try {
            opened.createCaptureSession(
                SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    listOf(OutputConfiguration(frames.surface)),
                    { camera.post(it) },
                    callback,
                ),
            )
        } catch (e: Exception) {
            retryLater(CameraWakeState.NOT_SENDING_FRAMES, "can't create the capture session: $e")
        }
    }

    private fun onCameraLost(closed: CameraDevice, why: String) {
        if (stopping) {
            closeCamera(closed)
            finishCameraCleanup()
        } else if (device === closed) {
            retryLater(CameraWakeState.NOT_SENDING_FRAMES, "camera $why")
        } else {
            closeCamera(closed)
        }
    }

    private fun onImage(frames: ImageReader) {
        if (stopping || settings.displayMode != DisplayMode.WALL || frames !== reader) return
        val image = frames.acquireLatestImage() ?: return
        image.use {
            val now = SystemClock.elapsedRealtime()
            recovery.onFrame(now)
            if (!gate.accept(now)) return
            val luma = image.planes[0]
            val buffer = luma.buffer
            val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
            val frame = downscaleLuma(bytes, image.width, image.height, luma.rowStride, luma.pixelStride)

            val frameDetector = detector ?: CameraWakeDetector(now).also { detector = it }
            frameDetector.wakeSensitivity = settings.wakeSensitivity
            val result = frameDetector.onFrame(frame, now)
            // For on-device checks: adb shell setprop log.tag.CameraWake DEBUG
            if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "frame score ${result.score}")
            publish(CameraWakeStatus(CameraWakeState.RUNNING, result.score))
            if (result.wake) wakeWall()
        }
    }

    /** Turns the screen on by launching the Wall, and has the Wall send `wake` to the page. */
    private fun wakeWall() {
        if (stopping || settings.displayMode != DisplayMode.WALL) return
        Log.i(TAG, "Camera wake")
        // Android may refuse this launch from the background (an Android 16 emulator does, once
        // the Wall has been hidden for 10 s). The wake lock below then lights the screen, and the
        // Wall, still on top, shows; the listener tells it either way.
        startActivity(
            Intent(this, WallDisplayActivity::class.java)
                .setAction(WallDisplayActivity.ACTION_CAMERA_WAKE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        // A backup in case the launch alone doesn't turn the screen on.
        @Suppress("DEPRECATION") // The only way to light the screen from a service.
        getSystemService(PowerManager::class.java)
            .newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "gocasa:camera-wake-screen",
            )
            .acquire(SCREEN_WAKE_LOCK_MILLIS)
        main.post { wallListener?.invoke() }
    }

    private fun watchForStall() {
        if (stopping) return
        if (recovery.isStalled(SystemClock.elapsedRealtime())) {
            retryLater(CameraWakeState.NOT_SENDING_FRAMES, "no frames for 10 s")
        }
        camera.postDelayed(checkForStall, STALL_CHECK_MILLIS)
    }

    /** Releases the camera and opens it again after the next recovery delay. */
    private fun retryLater(state: CameraWakeState, why: String) {
        releaseCamera()
        val delay = recovery.onCameraFailed()
        Log.w(TAG, "Camera wake: $why; retrying in ${delay / 1000} s")
        publish(CameraWakeStatus(state))
        camera.postDelayed(reopenCamera, delay)
    }

    private fun publish(status: CameraWakeStatus) {
        if (stopping) return
        if (status.state != CameraWakeStatusBoard.status.state) Log.i(TAG, "Camera wake is ${status.state}")
        CameraWakeStatusBoard.publish(status)
    }

    private fun releaseCamera() {
        camera.removeCallbacks(reopenCamera)
        session?.close()
        device?.let(::closeCamera)
        reader?.close()
        session = null
        device = null
        reader = null
        detector = null
        gate = FrameRateGate()
    }

    private fun closeCamera(camera: CameraDevice) {
        // The release signal is onClosed, delivered later on the camera thread.
        if (closingCameras.add(camera)) camera.close()
    }

    private fun facingOf(manager: CameraManager, id: String): CameraFacing =
        when (manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)) {
            CameraCharacteristics.LENS_FACING_FRONT -> CameraFacing.FRONT
            CameraCharacteristics.LENS_FACING_BACK -> CameraFacing.BACK
            else -> CameraFacing.EXTERNAL
        }

    companion object {
        private const val TAG = "CameraWake"
        private const val CHANNEL = "camera-wake"
        private const val NOTIFICATION_ID = 1
        private const val STALL_CHECK_MILLIS = 1_000L
        private const val SCREEN_WAKE_LOCK_MILLIS = 3_000L

        /** The Wall Activity's handler for a Camera wake. Main thread only. */
        internal var wallListener: (() -> Unit)? = null

        // Main thread. A stopped service still counts until Camera2 has been closed.
        private var activeServices = 0
        private val releaseListeners = mutableSetOf<() -> Unit>()

        fun whenReleased(listener: () -> Unit) {
            if (activeServices == 0) listener() else releaseListeners += listener
        }

        fun forgetReleaseListener(listener: () -> Unit) {
            releaseListeners -= listener
        }

        fun start(context: Context) {
            if (WallSettings(context).displayMode != DisplayMode.WALL) return
            context.startForegroundService(Intent(context, CameraWakeService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CameraWakeService::class.java))
        }
    }
}
