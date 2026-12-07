package com.timestamp.pro

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan
import kotlin.random.Random

class MainActivity : AppCompatActivity() {

    private lateinit var executor: ExecutorService
    private lateinit var tvGpsBadge: TextView
    private lateinit var cameraTextureView: TextureView
    private lateinit var galleryImageView: ImageView
    private lateinit var ivMapTile: ImageView
    private lateinit var tvTimestampOverlay: TextView
    private lateinit var tvStatusBar: TextView
    private lateinit var btnToggleCamera: Button
    private lateinit var btnSwitchCamera: Button
    private lateinit var btnToggleTorch: Button
    private lateinit var btnPickGallery: Button
    private lateinit var btnToggleGallery: Button
    private lateinit var btnFakeSettings: Button
    private lateinit var btnSavePhoto: Button
    private lateinit var btnProcessVideo: Button

    private var isLicenseVerified: Boolean = false
    private var isCameraOn: Boolean = false
    private var isGalleryOn: Boolean = false
    private var isFrontCamera: Boolean = false
    private var isTorchOn: Boolean = false
    private val activeTorchIds = mutableSetOf<String>()

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var mediaRecorder: MediaRecorder? = null
    private var currentVideoFile: File? = null
    private var isRecordingVideo: Boolean = false
    private var isBusyRecording: Boolean = false

    private var locationManager: LocationManager? = null
    private var useFakeGps: Boolean = false
    private var moveFakeGps: Boolean = false
    private var fakeLat: Double = -6.4062
    private var fakeLng: Double = 107.4631
    private var fakeAlt: Double = 70.3
    private var fakeSpeedKmh: Double = 0.0
    private var realLat: Double = -6.4062
    private var realLng: Double = 107.4631
    private var realAlt: Double = 70.3
    private var realSpeedKmh: Double = 0.0
    private var accuracyMeters: Float = 14.64f
    private var addressLine: String = "Jl. Raya Cikampek\nCikampek"
    private var fullNameLine: String = "Nama Lengkap Anda"
    private var lastMapKey: String = ""
    @Volatile private var currentMapBitmap: Bitmap? = null

    private var useFakeTime: Boolean = false
    private var runManualClock: Boolean = true
    private var fakeBaseMillis: Long = System.currentTimeMillis()
    private var fakeAnchorMillis: Long = System.currentTimeMillis()

    private val uiHandler = Handler(Looper.getMainLooper())
    private val prefsName = "timestamp_license_prefs"
    private val keyLicenseCode = "saved_license_key"
    private val licenseScriptUrl = "MASUKKAN_URL_WEB_APP_APPS_SCRIPT_KAMU_DI_SINI"

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            realLat = location.latitude
            realLng = location.longitude
            if (location.hasAltitude()) realAlt = location.altitude
            if (location.hasSpeed()) realSpeedKmh = (location.speed * 3.6).toDouble()
            if (location.hasAccuracy()) accuracyMeters = location.accuracy
            updateGpsBadgeAndOverlay()
        }

        @Deprecated("Deprecated in API")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    private val clockTicker = object : Runnable {
        override fun run() {
            if (useFakeGps && moveFakeGps) {
                fakeLat -= 0.000045 + (Random.nextDouble() - 0.5) * 0.00003
                fakeLng += 0.000055 + (Random.nextDouble() - 0.5) * 0.00003
                fakeSpeedKmh = (fakeSpeedKmh + (Random.nextDouble() - 0.48) * 5.0).coerceIn(5.0, 65.0)
                fakeAlt = (fakeAlt + (Random.nextDouble() - 0.5) * 1.4).coerceIn(5.0, 500.0)
                accuracyMeters = (2.5f + Random.nextFloat() * 3.0f)
            }
            updateGpsBadgeAndOverlay()
            uiHandler.postDelayed(this, 1000L)
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val camOk = result[Manifest.permission.CAMERA] == true
        val micOk = result[Manifest.permission.RECORD_AUDIO] == true
        val locOk = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true

        if (locOk) startLocationUpdates()
        if (camOk && micOk) {
            setStatus("Izin kamera & mikrofon aktif.")
            turnCameraOn()
        } else if (camOk) {
            setStatus("Kamera aktif. Aktifkan izin mikrofon agar rekaman ada suaranya.")
            turnCameraOn()
        } else {
            setStatus("Izin kamera belum diberikan.")
        }
    }

    private val galleryPickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        handlePickedGalleryUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        executor = Executors.newSingleThreadExecutor()
        startCameraThread()
        bindViews()
        setupListeners()
        updateGpsBadgeAndOverlay()

        val deviceId = getUniqueDeviceId()
        val savedKey = getSavedLicenseKey()
        if (savedKey.isNotEmpty() && verifyLicenseLocally(deviceId, savedKey)) {
            isLicenseVerified = true
            ensurePermissionsAndStart()
        } else {
            showLicenseDialog(deviceId, savedKey)
        }
    }

    private fun bindViews() {
        tvGpsBadge = findViewById(R.id.tvGpsBadge)
        cameraTextureView = findViewById(R.id.cameraTextureView)
        galleryImageView = findViewById(R.id.galleryImageView)
        ivMapTile = findViewById(R.id.ivMapTile)
        tvTimestampOverlay = findViewById(R.id.tvTimestampOverlay)
        tvStatusBar = findViewById(R.id.tvStatusBar)
        btnToggleCamera = findViewById(R.id.btnToggleCamera)
        btnSwitchCamera = findViewById(R.id.btnSwitchCamera)
        btnToggleTorch = findViewById(R.id.btnToggleTorch)
        btnPickGallery = findViewById(R.id.btnPickGallery)
        btnToggleGallery = findViewById(R.id.btnToggleGallery)
        btnFakeSettings = findViewById(R.id.btnFakeSettings)
        btnSavePhoto = findViewById(R.id.btnSavePhoto)
        btnProcessVideo = findViewById(R.id.btnProcessVideo)
    }

    private fun setupListeners() {
        btnToggleCamera.setOnClickListener {
            if (isCameraOn) turnCameraOff() else turnCameraOn()
        }
        btnSwitchCamera.setOnClickListener {
            if (isRecordingVideo || isBusyRecording) {
                Toast.makeText(this, "Hentikan rekaman dulu sebelum balik kamera", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (isTorchOn) setTorch(false)
            isFrontCamera = !isFrontCamera
            if (isCameraOn) openCameraSession(recordingSurface = null)
            setStatus(if (isFrontCamera) "Kamera depan dipilih." else "Kamera belakang dipilih.")
        }
        btnToggleTorch.setOnClickListener {
            setTorch(!isTorchOn)
        }
        btnPickGallery.setOnClickListener {
            galleryPickerLauncher.launch("*/*")
        }
        btnToggleGallery.setOnClickListener {
            if (isGalleryOn) {
                isGalleryOn = false
                galleryImageView.visibility = View.GONE
                btnToggleGallery.text = "Galeri: OFF"
                btnToggleGallery.setBackgroundResource(R.drawable.bg_pill_dark)
                setStatus("Galeri: OFF.")
            } else if (galleryImageView.drawable != null) {
                turnCameraOff()
                isGalleryOn = true
                galleryImageView.visibility = View.VISIBLE
                btnToggleGallery.text = "Galeri: ON"
                btnToggleGallery.setBackgroundResource(R.drawable.bg_pill_blue)
                setStatus("Galeri: ON.")
            } else {
                galleryPickerLauncher.launch("*/*")
            }
        }
        btnFakeSettings.setOnClickListener {
            showFakeSettingsDialog()
        }
        btnSavePhoto.setOnClickListener {
            saveCurrentSnapshotToGallery()
        }
        btnProcessVideo.setOnClickListener {
            if (!isRecordingVideo) startVideoRecording() else stopVideoRecordingAndSave()
        }
    }
    private fun startCameraThread() {
        if (cameraThread != null) return
        val th = HandlerThread("TimestampCameraThread").apply { start() }
        cameraThread = th
        cameraHandler = Handler(th.looper)
        uiHandler.post(clockTicker)
    }

    private fun stopCameraThread() {
        uiHandler.removeCallbacks(clockTicker)
        try {
            cameraThread?.quitSafely()
            cameraThread?.join(500)
        } catch (_: Exception) {
        }
        cameraThread = null
        cameraHandler = null
    }

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun hasAudioPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun ensurePermissionsAndStart() {
        val needed = mutableListOf<String>()
        if (!hasCameraPermission()) needed.add(Manifest.permission.CAMERA)
        if (!hasAudioPermission()) needed.add(Manifest.permission.RECORD_AUDIO)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES)
                != PackageManager.PERMISSION_GRANTED
            ) {
                needed.add(Manifest.permission.READ_MEDIA_IMAGES)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO)
                != PackageManager.PERMISSION_GRANTED
            ) {
                needed.add(Manifest.permission.READ_MEDIA_VIDEO)
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED
            ) {
                needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }

        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        } else {
            startLocationUpdates()
            turnCameraOn()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        try {
            val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
            locationManager = lm
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1500L, 1f, locationListener)
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 2f, locationListener)
            }
            val last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (last != null) {
                realLat = last.latitude
                realLng = last.longitude
                if (last.hasAltitude()) realAlt = last.altitude
                if (last.hasSpeed()) realSpeedKmh = (last.speed * 3.6).toDouble()
                if (last.hasAccuracy()) accuracyMeters = last.accuracy
                updateGpsBadgeAndOverlay()
            }
        } catch (ex: Exception) {
            Log.w("MainActivity", "Gagal ambil lokasi", ex)
        }
    }

    private fun turnCameraOn() {
        if (!hasCameraPermission()) {
            ensurePermissionsAndStart()
            return
        }
        isGalleryOn = false
        galleryImageView.visibility = View.GONE
        btnToggleGallery.text = "Galeri: OFF"
        btnToggleGallery.setBackgroundResource(R.drawable.bg_pill_dark)

        isCameraOn = true
        btnToggleCamera.text = "Kamera: ON"
        btnToggleCamera.setBackgroundResource(R.drawable.bg_pill_green)

        if (cameraTextureView.isAvailable) {
            openCameraSession(recordingSurface = null)
        } else {
            cameraTextureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    surface.setDefaultBufferSize(1280, 720)
                    if (isCameraOn) openCameraSession(recordingSurface = null)
                }

                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
            }
        }
    }

    private fun turnCameraOff() {
        isCameraOn = false
        closeCameraSessionOnly()
        btnToggleCamera.text = "Kamera: OFF"
        btnToggleCamera.setBackgroundResource(R.drawable.bg_pill_blue)
        setStatus("Kamera: OFF.")
    }

    private fun closeCameraSessionOnly() {
        try {
            captureSession?.stopRepeating()
        } catch (_: Exception) {
        }
        try {
            captureSession?.close()
        } catch (_: Exception) {
        }
        captureSession = null

        try {
            cameraDevice?.close()
        } catch (_: Exception) {
        }
        cameraDevice = null
    }

    private fun findCameraId(front: Boolean): String? {
        val manager = getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return null
        val target = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        return try {
            val ids = manager.cameraIdList
            ids.firstOrNull { id ->
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == target
            } ?: ids.firstOrNull()
        } catch (_: Exception) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun openCameraSession(recordingSurface: Surface?) {
        if (!hasCameraPermission()) return
        val st = cameraTextureView.surfaceTexture ?: return
        st.setDefaultBufferSize(1280, 720)
        val previewSurface = Surface(st)

        val manager = getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        val camId = findCameraId(isFrontCamera) ?: return
        closeCameraSessionOnly()

        try {
            manager.openCamera(camId, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    cameraDevice = device
                    try {
                        val targets = if (recordingSurface != null) {
                            listOf(previewSurface, recordingSurface)
                        } else {
                            listOf(previewSurface)
                        }
                        device.createCaptureSession(targets, object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(session: CameraCaptureSession) {
                                captureSession = session
                                try {
                                    val template = if (recordingSurface != null) {
                                        CameraDevice.TEMPLATE_RECORD
                                    } else {
                                        CameraDevice.TEMPLATE_PREVIEW
                                    }
                                    val req = device.createCaptureRequest(template).apply {
                                        addTarget(previewSurface)
                                        if (recordingSurface != null) addTarget(recordingSurface)
                                        set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                                    }
                                    session.setRepeatingRequest(req.build(), null, cameraHandler)

                                    if (recordingSurface != null && mediaRecorder != null && !isRecordingVideo) {
                                        mediaRecorder?.start()
                                        isRecordingVideo = true
                                        runOnUiThread {
                                            btnProcessVideo.text = "Stop & Simpan"
                                            setStatus("Merekam video + suara mikrofon...")
                                        }
                                    } else if (recordingSurface == null) {
                                        setStatus("Kamera ${if (isFrontCamera) "Depan" else "Belakang"} aktif.")
                                    }
                                } catch (ex: Exception) {
                                    setStatus("Gagal menjalankan kamera: ${ex.message}")
                                }
                            }

                            override fun onConfigureFailed(session: CameraCaptureSession) {
                                setStatus("Gagal konfigurasi sesi kamera.")
                            }
                        }, cameraHandler)
                    } catch (ex: Exception) {
                        setStatus("Error sesi kamera: ${ex.message}")
                    }
                }

                override fun onDisconnected(device: CameraDevice) {
                    device.close()
                    cameraDevice = null
                }

                override fun onError(device: CameraDevice, error: Int) {
                    device.close()
                    cameraDevice = null
                    setStatus("Error kamera ($error).")
                }
            }, cameraHandler)
        } catch (ex: Exception) {
            setStatus("Gagal membuka kamera: ${ex.message}")
        }
    }
    private fun setTorch(enable: Boolean) {
        val manager = getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        try {
            if (enable) {
                val facingTarget = if (isFrontCamera) {
                    CameraCharacteristics.LENS_FACING_FRONT
                } else {
                    CameraCharacteristics.LENS_FACING_BACK
                }
                val ids = manager.cameraIdList.filter { id ->
                    val chars = manager.getCameraCharacteristics(id)
                    chars.get(CameraCharacteristics.LENS_FACING) == facingTarget &&
                        chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                }.ifEmpty {
                    manager.cameraIdList.filter { id ->
                        manager.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                    }
                }
                for (id in ids) {
                    try {
                        manager.setTorchMode(id, true)
                        activeTorchIds.add(id)
                    } catch (_: Exception) {
                    }
                }
                isTorchOn = activeTorchIds.isNotEmpty()
            } else {
                for (id in activeTorchIds.toList()) {
                    try {
                        manager.setTorchMode(id, false)
                    } catch (_: Exception) {
                    }
                }
                activeTorchIds.clear()
                isTorchOn = false
            }
            runOnUiThread {
                btnToggleTorch.text = if (isTorchOn) "⚡ Lampu: ON" else "⚡ Lampu: OFF"
                setStatus(if (isTorchOn) "Lampu menyala." else "Lampu mati.")
            }
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun startVideoRecording() {
        if (isRecordingVideo || isBusyRecording) return
        if (!hasCameraPermission() || !hasAudioPermission()) {
            ensurePermissionsAndStart()
            return
        }
        if (!isCameraOn) turnCameraOn()

        isBusyRecording = true
        try {
            val outFile = File(cacheDir, "rec_${System.currentTimeMillis()}.mp4")
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                MediaRecorder()
            }
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            recorder.setAudioSamplingRate(44100)
            recorder.setAudioEncodingBitRate(128000)
            recorder.setVideoEncodingBitRate(4_500_000)
            recorder.setVideoFrameRate(30)
            recorder.setVideoSize(1280, 720)
            recorder.setOrientationHint(if (isFrontCamera) 270 else 90)
            recorder.setOutputFile(outFile.absolutePath)
            recorder.prepare()

            mediaRecorder = recorder
            currentVideoFile = outFile
            openCameraSession(recordingSurface = recorder.surface)
        } catch (ex: Exception) {
            releaseRecorder(deleteFile = true)
            setStatus("Gagal mulai rekam: ${ex.message}")
        } finally {
            isBusyRecording = false
        }
    }

    private fun releaseRecorder(deleteFile: Boolean) {
        val rec = mediaRecorder
        mediaRecorder = null
        val wasRec = isRecordingVideo
        isRecordingVideo = false
        if (rec != null) {
            try {
                if (wasRec) rec.stop()
            } catch (_: Exception) {
            }
            try {
                rec.reset()
                rec.release()
            } catch (_: Exception) {
            }
        }
        if (deleteFile) {
            currentVideoFile?.delete()
            currentVideoFile = null
        }
    }

    private fun stopVideoRecordingAndSave() {
        if (isBusyRecording) return
        isBusyRecording = true
        releaseRecorder(deleteFile = false)
        val finishedFile = currentVideoFile
        currentVideoFile = null

        runOnUiThread {
            btnProcessVideo.text = "Proses Video"
            btnProcessVideo.isEnabled = false
            setStatus("Menyimpan video bersuara ke Galeri...")
        }

        if (isCameraOn) openCameraSession(recordingSurface = null)

        if (finishedFile != null && finishedFile.exists() && finishedFile.length() > 0L) {
            executor.execute {
                try {
                    val name = "Timestamp_Video_${System.currentTimeMillis()}.mp4"
                    saveFileToMediaStore(finishedFile, name, "video/mp4", Environment.DIRECTORY_MOVIES, isVideo = true)
                    runOnUiThread {
                        Toast.makeText(this, "Video tersimpan: $name", Toast.LENGTH_SHORT).show()
                        setStatus("Video bersuara tersimpan di Movies/TimestampCamera: $name")
                    }
                } catch (ex: Exception) {
                    Log.e("MainActivity", "Gagal menyimpan video", ex)
                    setStatus("Gagal menyimpan video: ${ex.message}")
                } finally {
                    finishedFile.delete()
                    runOnUiThread {
                        btnProcessVideo.isEnabled = true
                        isBusyRecording = false
                    }
                }
            }
        } else {
            finishedFile?.delete()
            runOnUiThread {
                btnProcessVideo.isEnabled = true
                isBusyRecording = false
            }
        }
    }

    private fun saveCurrentSnapshotToGallery() {
        val rawBmp: Bitmap? = when {
            isCameraOn && cameraTextureView.isAvailable -> cameraTextureView.bitmap
            isGalleryOn && galleryImageView.drawable != null -> {
                val w = galleryImageView.width.coerceAtLeast(1)
                val h = galleryImageView.height.coerceAtLeast(1)
                val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(b)
                galleryImageView.draw(canvas)
                b
            }
            else -> null
        }

        if (rawBmp == null) {
            setStatus("Aktifkan Kamera atau pilih Foto Galeri dulu.")
            return
        }

        val overlayLines = getCurrentOverlayText().split("\n")
        val mapTileSnap = currentMapBitmap?.let {
            if (!it.isRecycled) it.copy(Bitmap.Config.ARGB_8888, false) else null
        }

        executor.execute {
            val stampedBmp = drawTimestampOverlayOnPhoto(rawBmp, mapTileSnap, overlayLines)
            val tmpFile = File(cacheDir, "snap_${System.currentTimeMillis()}.jpg")
            try {
                FileOutputStream(tmpFile).use { fos ->
                    stampedBmp.compress(Bitmap.CompressFormat.JPEG, 92, fos)
                    fos.flush()
                }
                val fileName = "Timestamp_Foto_${System.currentTimeMillis()}.jpg"
                saveFileToMediaStore(tmpFile, fileName, "image/jpeg", Environment.DIRECTORY_PICTURES, isVideo = false)
                runOnUiThread {
                    Toast.makeText(this, "Foto + timestamp tersimpan: $fileName", Toast.LENGTH_SHORT).show()
                    setStatus("Foto + timestamp tersimpan di Pictures/TimestampCamera: $fileName")
                }
            } catch (ex: Exception) {
                setStatus("Gagal menyimpan foto: ${ex.message}")
            } finally {
                tmpFile.delete()
                if (stampedBmp !== rawBmp && !stampedBmp.isRecycled) stampedBmp.recycle()
                if (!rawBmp.isRecycled) rawBmp.recycle()
                if (mapTileSnap != null && !mapTileSnap.isRecycled) mapTileSnap.recycle()
            }
        }
    }

    private fun drawTimestampOverlayOnPhoto(
        source: Bitmap,
        mapTile: Bitmap?,
        lines: List<String>
    ): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val w = out.width.toFloat()
        val h = out.height.toFloat()
        val minDim = minOf(w, h)
        val pad = (minDim * 0.03f).coerceAtLeast(18f)

        val mapSize = (minDim * 0.24f).coerceIn(110f, 260f)
        val mapLeft = pad
        val mapTop = h - pad - mapSize
        val mapRect = Rect(
            mapLeft.toInt(),
            mapTop.toInt(),
            (mapLeft + mapSize).toInt(),
            (mapTop + mapSize).toInt()
        )
        val mapPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        if (mapTile != null && !mapTile.isRecycled) {
            canvas.drawBitmap(mapTile, null, mapRect, mapPaint)
        } else {
            mapPaint.color = Color.parseColor("#E2E8F0")
            canvas.drawRect(mapRect, mapPaint)
        }
        val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EF4444") }
        val pinSize = (mapSize * 0.16f).coerceAtLeast(14f)
        canvas.drawRect(
            mapRect.centerX() - pinSize / 2f,
            mapRect.centerY() - pinSize / 2f,
            mapRect.centerX() + pinSize / 2f,
            mapRect.centerY() + pinSize / 2f,
            pinPaint
        )

        val textSize = (minDim * 0.028f).coerceIn(18f, 36f)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            this.textSize = textSize
            textAlign = Paint.Align.RIGHT
            setShadowLayer(4f, 1f, 1f, Color.BLACK)
        }
        val lineStep = textSize * 1.28f
        val blockH = lines.size * lineStep + pad * 0.8f
        val bgRect = RectF(
            w * 0.28f,
            h - pad - blockH,
            w - pad * 0.5f,
            h - pad * 0.5f
        )
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#990F172A") }
        canvas.drawRoundRect(bgRect, 12f, 12f, bgPaint)

        var y = h - pad - (lines.size - 1) * lineStep
        val x = w - pad
        for (line in lines) {
            canvas.drawText(line, x, y, textPaint)
            y += lineStep
        }
        return out
    }

    private fun saveFileToMediaStore(
        sourceFile: File,
        fileName: String,
        mimeType: String,
        baseDirType: String,
        isVideo: Boolean
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = if (isVideo) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$baseDirType/TimestampCamera")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(collection, values)
            if (uri != null) {
                contentResolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { inp -> inp.copyTo(out) }
                    out.flush()
                }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(baseDirType), "TimestampCamera").apply { mkdirs() }
            val dest = File(dir, fileName)
            FileInputStream(sourceFile).use { inp ->
                FileOutputStream(dest).use { out ->
                    inp.copyTo(out)
                    out.flush()
                }
            }
            @Suppress("DEPRECATION")
            sendBroadcast(Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(dest)))
        }
    }
    private fun handlePickedGalleryUri(uri: Uri) {
        val mime = contentResolver.getType(uri).orEmpty().lowercase(Locale.ROOT)
        val raw = uri.toString().lowercase(Locale.ROOT)
        val isVid = mime.startsWith("video/") || raw.endsWith(".mp4") || raw.endsWith(".3gp") || raw.endsWith(".mkv")

        if (isVid) {
            val playIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, if (mime.startsWith("video/")) mime else "video/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                startActivity(playIntent)
                setStatus("Membuka video galeri di pemutar video.")
            } catch (_: Exception) {
                setStatus("Tidak ada aplikasi pemutar video untuk file ini.")
            }
            return
        }

        executor.execute {
            try {
                contentResolver.openInputStream(uri)?.use { inp ->
                    val bmp = BitmapFactory.decodeStream(inp)
                    if (bmp != null) {
                        runOnUiThread {
                            turnCameraOff()
                            galleryImageView.setImageBitmap(bmp)
                            galleryImageView.visibility = View.VISIBLE
                            isGalleryOn = true
                            btnToggleGallery.text = "Galeri: ON"
                            btnToggleGallery.setBackgroundResource(R.drawable.bg_pill_blue)
                            setStatus("Foto galeri dimuat.")
                        }
                    }
                }
            } catch (ex: Exception) {
                setStatus("Gagal memuat foto galeri: ${ex.message}")
            }
        }
    }

    private fun getEffectiveMillis(): Long {
        if (!useFakeTime) return System.currentTimeMillis()
        if (!runManualClock) return fakeBaseMillis
        val diff = (System.currentTimeMillis() - fakeAnchorMillis).coerceAtLeast(0L)
        return fakeBaseMillis + diff
    }

    private fun formatIndonesianDateTime(millis: Long): String {
        val days = arrayOf("Minggu", "Senin", "Selasa", "Rabu", "Kamis", "Jumat", "Sabtu")
        val months = arrayOf(
            "Januari", "Februari", "Maret", "April", "Mei", "Juni",
            "Juli", "Agustus", "September", "Oktober", "November", "Desember"
        )
        val cal = Calendar.getInstance(Locale("id", "ID")).apply { timeInMillis = millis }
        val dName = days.getOrElse(cal.get(Calendar.DAY_OF_WEEK) - 1) { "" }
        val dNum = cal.get(Calendar.DAY_OF_MONTH)
        val mName = months.getOrElse(cal.get(Calendar.MONTH)) { "" }
        val yNum = cal.get(Calendar.YEAR)
        val hhmmss = SimpleDateFormat("HH:mm:ss", Locale("id", "ID")).format(Date(millis))
        return "$dName, $dNum $mName $yNum $hhmmss"
    }

    private fun formatCoordCompact(lat: Double, lng: Double, acc: Float): String {
        val latH = if (lat < 0) "S" else "N"
        val lngH = if (lng < 0) "W" else "E"
        val latFmt = String.format(Locale.US, "%.4f", abs(lat)).replace('.', ',')
        val lngFmt = String.format(Locale.US, "%.4f", abs(lng)).replace('.', ',')
        val accFmt = String.format(Locale.US, "%.2f", acc).replace('.', ',')
        return "$latFmt$latH ${lngFmt}${lngH} ±${accFmt}m"
    }

    private fun getCurrentOverlayText(): String {
        val lat = if (useFakeGps) fakeLat else realLat
        val lng = if (useFakeGps) fakeLng else realLng
        val alt = if (useFakeGps) fakeAlt else realAlt
        val spd = if (useFakeGps) fakeSpeedKmh else realSpeedKmh

        val dtStr = formatIndonesianDateTime(getEffectiveMillis())
        val coordStr = formatCoordCompact(lat, lng, accuracyMeters)
        val altStr = String.format(Locale.US, "Altitude:%.1fmsnm", alt)
        val spdStr = String.format(Locale.US, "Speed:%.1fkm/h", spd)
        val addrStr = addressLine.trim().ifEmpty { "-" }
        val nameStr = fullNameLine.trim().ifEmpty { "-" }

        return "$dtStr\n$coordStr\n$addrStr\n$altStr\n$spdStr\n$nameStr"
    }

    private fun updateGpsBadgeAndOverlay() {
        val lat = if (useFakeGps) fakeLat else realLat
        val lng = if (useFakeGps) fakeLng else realLng
        val fullOverlay = getCurrentOverlayText()

        runOnUiThread {
            if (useFakeGps) {
                tvGpsBadge.text = if (moveFakeGps) "GPS: Fake Gerak" else "GPS: Fake"
                tvGpsBadge.setBackgroundResource(R.drawable.bg_pill_blue)
            } else {
                tvGpsBadge.text = "GPS: Aktif"
                tvGpsBadge.setBackgroundResource(R.drawable.bg_pill_green)
            }
            tvTimestampOverlay.text = fullOverlay
        }

        fetchOsmMapTileIfNeeded(lat, lng)
    }

    private fun fetchOsmMapTileIfNeeded(lat: Double, lng: Double) {
        val zoom = 16
        val n = 2.0.pow(zoom)
        val xTile = floor(((lng + 180.0) / 360.0) * n).toInt()
        val latRad = Math.toRadians(lat)
        val yTile = floor(((1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / Math.PI) / 2.0) * n).toInt()
        val key = "$zoom/$xTile/$yTile"
        if (key == lastMapKey) return
        lastMapKey = key

        executor.execute {
            try {
                val url = URL("https://tile.openstreetmap.org/$key.png")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", "TimestampCameraPro/1.0")
                    connectTimeout = 6000
                    readTimeout = 6000
                }
                if (conn.responseCode in 200..299) {
                    val bmp = conn.inputStream.use { BitmapFactory.decodeStream(it) }
                    if (bmp != null) {
                        currentMapBitmap = bmp
                        runOnUiThread { ivMapTile.setImageBitmap(bmp) }
                    }
                }
                conn.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    private fun showFakeSettingsDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_fake_settings, null)
        val cbFakeGps = view.findViewById<CheckBox>(R.id.cbUseFakeGps)
        val cbMoveFake = view.findViewById<CheckBox>(R.id.cbMoveFakeGps)
        val etLat = view.findViewById<EditText>(R.id.etFakeLat)
        val etLng = view.findViewById<EditText>(R.id.etFakeLng)
        val etAlt = view.findViewById<EditText>(R.id.etFakeAlt)
        val etSpd = view.findViewById<EditText>(R.id.etFakeSpeed)
        val cbFakeTime = view.findViewById<CheckBox>(R.id.cbUseFakeTime)
        val cbRunClock = view.findViewById<CheckBox>(R.id.cbRunManualClock)
        val etDate = view.findViewById<EditText>(R.id.etManualDate)
        val etTime = view.findViewById<EditText>(R.id.etManualTime)
        val etAddr = view.findViewById<EditText>(R.id.etAddress)
        val etName = view.findViewById<EditText>(R.id.etFullName)

        cbFakeGps.isChecked = useFakeGps
        cbMoveFake.isChecked = moveFakeGps
        etLat.setText(String.format(Locale.US, "%.6f", if (useFakeGps) fakeLat else realLat))
        etLng.setText(String.format(Locale.US, "%.6f", if (useFakeGps) fakeLng else realLng))
        etAlt.setText(String.format(Locale.US, "%.1f", if (useFakeGps) fakeAlt else realAlt))
        etSpd.setText(String.format(Locale.US, "%.1f", if (useFakeGps) fakeSpeedKmh else realSpeedKmh))

        cbFakeTime.isChecked = useFakeTime
        cbRunClock.isChecked = runManualClock
        val cal = Calendar.getInstance(Locale("id", "ID")).apply { timeInMillis = getEffectiveMillis() }
        etDate.setText(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time))
        etTime.setText(SimpleDateFormat("HH:mm:ss", Locale.US).format(cal.time))
        etAddr.setText(addressLine)
        etName.setText(fullNameLine)

        AlertDialog.Builder(this)
            .setTitle("Fake GPS & Waktu")
            .setView(view)
            .setPositiveButton("Terapkan") { _, _ ->
                useFakeGps = cbFakeGps.isChecked
                moveFakeGps = cbMoveFake.isChecked
                etLat.text.toString().trim().replace(',', '.').toDoubleOrNull()?.let { fakeLat = it }
                etLng.text.toString().trim().replace(',', '.').toDoubleOrNull()?.let { fakeLng = it }
                etAlt.text.toString().trim().replace(',', '.').toDoubleOrNull()?.let { fakeAlt = it }
                etSpd.text.toString().trim().replace(',', '.').toDoubleOrNull()?.let { fakeSpeedKmh = it }

                useFakeTime = cbFakeTime.isChecked
                runManualClock = cbRunClock.isChecked
                if (useFakeTime) {
                    val dStr = etDate.text.toString().trim()
                    val tStr = etTime.text.toString().trim()
                    val parsed = parseDateTime("$dStr $tStr")
                    if (parsed != null) {
                        fakeBaseMillis = parsed
                        fakeAnchorMillis = System.currentTimeMillis()
                    } else {
                        Toast.makeText(this, "Format: YYYY-MM-DD dan HH:mm:ss", Toast.LENGTH_SHORT).show()
                    }
                }

                addressLine = etAddr.text.toString().trim()
                fullNameLine = etName.text.toString().trim()
                lastMapKey = ""
                updateGpsBadgeAndOverlay()
                setStatus("Pengaturan Fake GPS & Waktu diterapkan.")
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun parseDateTime(raw: String): Long? {
        for (pattern in listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm")) {
            try {
                val sdf = SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }
                sdf.parse(raw)?.let { return it.time }
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun setStatus(msg: String) {
        runOnUiThread {
            if (::tvStatusBar.isInitialized) tvStatusBar.text = msg
        }
    }

    private fun getUniqueDeviceId(): String {
        val id = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
        return if (id.isNullOrBlank()) "UNKNOWN-DEVICE" else id.uppercase(Locale.ROOT)
    }

    private fun getSavedLicenseKey(): String {
        return getSharedPreferences(prefsName, Context.MODE_PRIVATE).getString(keyLicenseCode, "").orEmpty()
    }

    private fun storeLicenseKey(key: String) {
        getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().putString(keyLicenseCode, key).apply()
    }

    private fun verifyLicenseLocally(deviceId: String, key: String): Boolean {
        val clean = key.trim().uppercase(Locale.ROOT)
        if (clean.isEmpty()) return false
        val suffix = deviceId.takeLast(4)
        return clean == "TS-BUDI-001" || (clean.startsWith("TS-") && clean.endsWith(suffix))
    }

    private fun runLicenseVerification(inputKey: String, onResult: (Boolean, String) -> Unit) {
        executor.execute {
            val devId = getUniqueDeviceId()
            val url = licenseScriptUrl.trim()
            if (url.startsWith("http://") || url.startsWith("https://")) {
                try {
                    val encKey = URLEncoder.encode(inputKey.trim(), "UTF-8")
                    val encDev = URLEncoder.encode(devId, "UTF-8")
                    val sep = if (url.contains("?")) "&" else "?"
                    val fullUrl = "$url${sep}key=$encKey&license_key=$encKey&deviceId=$encDev&device_id=$encDev"
                    val conn = (URL(fullUrl).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 10000
                        readTimeout = 10000
                    }
                    val code = conn.responseCode
                    val body = if (code in 200..299) {
                        conn.inputStream.bufferedReader().use { it.readText() }
                    } else {
                        conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    }
                    conn.disconnect()
                    val lower = body.trim().lowercase(Locale.ROOT)
                    val ok = code in 200..299 && (
                        lower.contains("\"valid\":true") ||
                            lower.contains("\"valid\": true") ||
                            lower.contains("\"status\":\"active\"") ||
                            lower.contains("\"status\": \"active\"") ||
                            lower == "valid" || lower == "active" || lower == "ok"
                        )
                    if (ok) {
                        onResult(true, "Lisensi aktif")
                        return@execute
                    }
                } catch (ex: Exception) {
                    Log.w("MainActivity", "Cek lisensi online gagal", ex)
                }
            }
            if (verifyLicenseLocally(devId, inputKey)) {
                onResult(true, "Lisensi valid")
            } else {
                onResult(false, "Kode lisensi tidak valid untuk perangkat ini")
            }
        }
    }

    private fun showLicenseDialog(deviceId: String, currentKey: String) {
        val v = layoutInflater.inflate(R.layout.dialog_license, null)
        val tvDev = v.findViewById<TextView>(R.id.tvDeviceIdInfo)
        val etKey = v.findViewById<EditText>(R.id.etLicenseKey)
        val tvStat = v.findViewById<TextView>(R.id.tvLicenseStatus)
        val btnAct = v.findViewById<Button>(R.id.btnVerifyLicense)

        tvDev.text = "Device ID: $deviceId"
        etKey.setText(currentKey)

        val dlg = AlertDialog.Builder(this)
            .setTitle("Aktivasi Lisensi")
            .setView(v)
            .setCancelable(false)
            .create()

        btnAct.setOnClickListener {
            val key = etKey.text.toString().trim()
            if (key.isEmpty()) {
                tvStat.text = "Masukkan kode lisensi terlebih dahulu"
                return@setOnClickListener
            }
            btnAct.isEnabled = false
            btnAct.text = "Memeriksa..."
            runLicenseVerification(key) { valid, msg ->
                runOnUiThread {
                    btnAct.isEnabled = true
                    btnAct.text = "Aktifkan"
                    if (valid) {
                        storeLicenseKey(key)
                        isLicenseVerified = true
                        dlg.dismiss()
                        ensurePermissionsAndStart()
                    } else {
                        tvStat.text = msg
                    }
                }
            }
        }
        dlg.show()
    }

    override fun onPause() {
        super.onPause()
        try {
            locationManager?.removeUpdates(locationListener)
        } catch (_: Exception) {
        }
        if (isRecordingVideo) stopVideoRecordingAndSave()
        else closeCameraSessionOnly()
        if (isTorchOn) setTorch(false)
    }

    override fun onDestroy() {
        releaseRecorder(deleteFile = true)
        closeCameraSessionOnly()
        stopCameraThread()
        super.onDestroy()
        executor.shutdown()
    }
}
