package dev.swisscam.probe

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * M0 probe part B: manual controls + JPEG/DNG capture + burst, Camera2 direct.
 *
 * Writes output files into app-private dir:
 *   /sdcard/Android/data/dev.swisscam.probe/files/
 */
class ManualActivity : AppCompatActivity() {

    private val logBuf = StringBuilder()
    private lateinit var status: TextView
    private lateinit var preview: SurfaceView

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var rawReader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    private var iso = 400
    private var exposureNs = 20_000_000L // 20ms
    private var focusDiopter = 0.0f // 0 = infinity (previous 10.0f = macro, wrong default)

    private var manualMode = true
    private var zslUsed: Boolean? = null

    private val savedCount = AtomicInteger(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        preview = SurfaceView(this)
        status = TextView(this).apply { textSize = 12f }
        val manualCb = CheckBox(this).apply { text = "Manual mode (AE off)"; isChecked = true }
        val isoBar = SeekBar(this).apply { max = 6400; progress = 400 }
        val expoBar = SeekBar(this).apply { max = 100; progress = 20 }
        val focusBar = SeekBar(this).apply { max = 100; progress = 0 }
        val captureBtn = Button(this).apply { text = "Capture JPEG" }
        val rawBtn = Button(this).apply { text = "Capture RAW (DNG)" }
        val burstBtn = Button(this).apply { text = "Burst x20" }
        val shareBtn = Button(this).apply { text = "Share log" }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(preview, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 600))
        root.addView(manualCb)
        root.addView(TextView(this).apply { text = "ISO (100..6400)"; })
        root.addView(isoBar)
        root.addView(TextView(this).apply { text = "Exposure (1..100 ms)" })
        root.addView(expoBar)
        root.addView(TextView(this).apply { text = "Focus (0..100 diopter)" })
        root.addView(focusBar)
        root.addView(captureBtn)
        root.addView(rawBtn)
        root.addView(burstBtn)
        root.addView(shareBtn)
        root.addView(status)
        setContentView(ScrollView(this).apply { addView(root) })

        isoBar.setOnSeekBarChangeListener(simple { _, _, _ -> iso = isoBar.progress.coerceAtLeast(100) })
        expoBar.setOnSeekBarChangeListener(simple { _, _, _ -> exposureNs = expoBar.progress.coerceAtLeast(1) * 1_000_000L })
        focusBar.setOnSeekBarChangeListener(simple { _, _, _ -> focusDiopter = focusBar.progress / 5f })

        manualCb.setOnCheckedChangeListener { _, checked -> manualMode = checked }

        captureBtn.setOnClickListener { capture(ImageFormat.JPEG) }
        rawBtn.setOnClickListener { capture(ImageFormat.RAW_SENSOR) }
        burstBtn.setOnClickListener { burst(20) }
        shareBtn.setOnClickListener {
            val i = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_TEXT, logBuf.toString())
            }
            startActivity(android.content.Intent.createChooser(i, "Share log"))
        }

        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 1)
        } else {
            openCamera()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) openCamera() else log("camera permission denied")
    }

    private fun simple(f: (SeekBar, Int, Boolean) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) = f(sb, p, fromUser)
        override fun onStartTrackingTouch(sb: SeekBar) {}
        override fun onStopTrackingTouch(sb: SeekBar) {}
    }

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        thread = HandlerThread("probe-cam").also { it.start() }
        handler = Handler(thread!!.looper)
        val cm = getSystemService(CAMERA_SERVICE) as CameraManager
        log("cameras=${cm.cameraIdList.joinToString(",")}")

        preview.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) {
                cm.openCamera("0", object : CameraDevice.StateCallback() {
                    override fun onOpened(d: CameraDevice) {
                        device = d
                        createSession()
                    }

                    override fun onDisconnected(d: CameraDevice) { log("camera disconnected"); d.close() }
                    override fun onError(d: CameraDevice, e: Int) { log("camera error $e"); d.close() }
                }, handler)
            }

            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) {}
            override fun surfaceDestroyed(h: SurfaceHolder) {}
        })
    }

    private fun pickSize(format: Int, cap: android.util.Size?): android.util.Size {
        val cm = getSystemService(CAMERA_SERVICE) as CameraManager
        val chars = cm.getCameraCharacteristics("0")
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return cap ?: android.util.Size(1920, 1080)
        val sizes = map.getOutputSizes(format) ?: return cap ?: android.util.Size(1920, 1080)
        if (cap != null && sizes.contains(cap)) return cap
        // prefer largest available for RAW; for JPEG prefer a balanced ~12MP
        return if (format == ImageFormat.RAW_SENSOR) sizes.maxByOrNull { it.width.toLong() * it.height } ?: sizes.first()
        else sizes.filter { it.width.toLong() * it.height <= 16_000_000 }.maxByOrNull { it.width.toLong() * it.height } ?: sizes.first()
    }

    private fun createSession() {
        val d = device ?: return
        val map = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)

        val jpegSize = pickSize(ImageFormat.JPEG, null)
        val rawSize = pickSize(ImageFormat.RAW_SENSOR, null)
        log("sizes: jpeg=${jpegSize.width}x${jpegSize.height} raw=${rawSize.width}x${rawSize.height}")

        imageReader = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2).also { r ->
            r.setOnImageAvailableListener({ reader ->
                val img = reader.acquireNextImage() ?: return@setOnImageAvailableListener
                val buf = img.planes[0].buffer
                val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
                img.close()
                val f = File(filesDir, "probe_jpeg_${System.currentTimeMillis()}.jpg")
                FileOutputStream(f).use { it.write(bytes) }
                log("JPEG saved ${f.absolutePath} (${bytes.size / 1024} KB) zsl=$zslUsed")
            }, handler)
        }
        try {
            rawReader = ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 1).also { r ->
                r.setOnImageAvailableListener({ reader ->
                    val img = reader.acquireNextImage() ?: return@setOnImageAvailableListener
                    val buf = img.planes[0].buffer
                    val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
                    img.close()
                    val f = File(filesDir, "probe_raw_${System.currentTimeMillis()}.dng")
                    FileOutputStream(f).use { it.write(bytes) }
                    log("DNG saved ${f.absolutePath} (${bytes.size / 1024} KB) - raw bytes only, not processed DNG")
                }, handler)
            }
        } catch (t: Throwable) {
            log("RAW reader unavailable: ${t.message}")
        }

        // Repeating (preview) request must target ONLY the preview surface.
        // Previously the JPEG/RAW ImageReaders were also added here, which made every
        // preview frame fire onImageAvailable and write a new file continuously
        // (the "endless saving" bug). Still captures target the readers instead
        // (see capture() / burst()).
        map.addTarget(preview.holder.surface)
        if (manualMode) applyManual(map)

        val surfaces = mutableListOf(preview.holder.surface)
        imageReader?.let { surfaces.add(it.surface) }
        rawReader?.let { surfaces.add(it.surface) }

        val outConfigs = surfaces.map { OutputConfiguration(it) }
        val exec = Executors.newSingleThreadExecutor()
        val config = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outConfigs, exec, object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                session = s
                s.setRepeatingRequest(map.build(), null, handler)
                log("preview session OK (manual=$manualMode iso=$iso expo=${exposureNs / 1_000_000}ms focus=$focusDiopter)")
            }

            override fun onConfigureFailed(s: CameraCaptureSession) { log("session FAILED") }
        })
        try {
            d.createCaptureSession(config)
        } catch (t: Throwable) {
            log("session config error: ${t.message}")
        }
    }

    private fun applyManual(req: CaptureRequest.Builder) {
        // Enter "manual" by keeping CONTROL_MODE = AUTO and only turning AE/AF OFF.
        // Setting CONTROL_MODE = OFF bypasses the ISP 3A pipeline and yields a BLACK
        // preview/capture on this device (LEVEL_3). AE_OFF + SENSOR_* still gives
        // manual exposure, AF_OFF + LENS_FOCUS_DISTANCE gives manual focus.
        req.set(CaptureRequest.CONTROL_MODE, android.hardware.camera2.CameraMetadata.CONTROL_MODE_AUTO)
        req.set(CaptureRequest.CONTROL_AE_MODE, android.hardware.camera2.CameraMetadata.CONTROL_AE_MODE_OFF)
        req.set(CaptureRequest.CONTROL_AF_MODE, android.hardware.camera2.CameraMetadata.CONTROL_AF_MODE_OFF)
        req.set(CaptureRequest.SENSOR_SENSITIVITY, iso)
        req.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposureNs)
        req.set(CaptureRequest.LENS_FOCUS_DISTANCE, focusDiopter)
    }

    private fun capture(format: Int) {
        val d = device ?: return log("no device")
        val s = session ?: return log("no session")
        val target = if (format == ImageFormat.JPEG) imageReader else rawReader
        if (target == null) return log("no reader for format $format")
        try {
            val req = d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            // Still capture targets ONLY the reader. Do NOT add the preview surface
            // (preview already runs its own repeating request) and do NOT force ZSL:
            // with manual AE=OFF (CONTROL_MODE_OFF) on this device (camera.disable_zsl_mode=1)
            // the forced-ZSL still request never delivers the frame.
            req.addTarget(target.surface)
            if (manualMode) applyManual(req)
            s.capture(req.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureStarted(session: CameraCaptureSession, request: CaptureRequest, timestamp: Long, frameNumber: Long) {
                    log("capture started format=$format frame=$frameNumber")
                }
                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                    zslUsed = result.get(CaptureResult.CONTROL_ENABLE_ZSL)
                    log("capture completed format=$format zsl=$zslUsed")
                }
                override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                    log("capture FAILED format=$format reason=${failure.reason} frame=${failure.frameNumber}")
                }
            }, handler)
        } catch (t: Throwable) {
            log("capture error: ${t.message}")
        }
    }

    private fun burst(n: Int) {
        val d = device ?: return log("no device")
        val s = session ?: return log("no session")
        val reader = imageReader ?: return log("no reader")
        savedCount.set(0)
        val t0 = System.currentTimeMillis()
        try {
            for (i in 1..n) {
                val req = d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                req.addTarget(reader.surface)
                if (manualMode) applyManual(req)
                s.capture(req.build(), object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                        val c = savedCount.incrementAndGet()
                        if (c == n || c % 5 == 0) log("burst $c/$n ${System.currentTimeMillis() - t0}ms")
                        if (c == n) log("burst done: $n/$n in ${System.currentTimeMillis() - t0}ms")
                    }
                    override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                        log("burst frame FAILED reason=${failure.reason}")
                    }
                }, handler)
            }
        } catch (t: Throwable) {
            log("burst error: ${t.message}")
        }
    }

    private fun log(s: String) {
        runOnUiThread {
            logBuf.appendLine(s)
            status.text = logBuf.toString()
        }
    }

    override fun onDestroy() {
        session?.close(); device?.close(); imageReader?.close(); rawReader?.close()
        thread?.quitSafely()
        super.onDestroy()
    }
}