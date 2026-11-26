package dev.swisscam.probe

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.CaptureRequest
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * M0 probe part C: CameraX + Camera2Interop manual control test.
 * Verifies whether ISO/exposure injection reaches the device through CameraX.
 */
@OptIn(ExperimentalCamera2Interop::class)
class InteropActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private val logBuf = StringBuilder()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val previewView = PreviewView(this)
        status = TextView(this).apply { textSize = 12f }
        val plainBtn = Button(this).apply { text = "Bind plain (control)" }
        val interopBtn = Button(this).apply { text = "Bind with Camera2Interop (ISO=400, 20ms, AE=OFF)" }
        val shareBtn = Button(this).apply { text = "Share log" }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(previewView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 600))
        root.addView(plainBtn)
        root.addView(interopBtn)
        root.addView(shareBtn)
        root.addView(status)
        setContentView(ScrollView(this).apply { addView(root) })

        shareBtn.setOnClickListener {
            val i = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_TEXT, logBuf.toString())
            }
            startActivity(android.content.Intent.createChooser(i, "Share log"))
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 1)
        }

        plainBtn.setOnClickListener { bind(previewView, withInterop = false) }
        interopBtn.setOnClickListener { bind(previewView, withInterop = true) }
    }

    private fun bind(previewView: PreviewView, withInterop: Boolean) {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()

                val previewBuilder = Preview.Builder()
                if (withInterop) {
                    val ext = Camera2Interop.Extender(previewBuilder)
                    ext.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                    ext.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, 400)
                    ext.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, 20_000_000L)
                }
                val preview = previewBuilder.build().also { it.setSurfaceProvider(previewView.surfaceProvider) }

                provider.unbindAll()
                provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview
                )
                log(if (withInterop) "Bound OK (with Camera2Interop) - check preview brightness change" else "Bound OK (plain)")
            } catch (t: Throwable) {
                log((if (withInterop) "Interop" else "Plain") + " bind FAILED: ${t.javaClass.simpleName}: ${t.message}")
                t.cause?.let { log("cause: ${it.javaClass.simpleName}: ${it.message}") }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun log(s: String) {
        runOnUiThread {
            logBuf.appendLine(s)
            status.text = logBuf.toString()
        }
    }
}