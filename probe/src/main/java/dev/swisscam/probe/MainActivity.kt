package dev.swisscam.probe

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * M0 probe part A: static Camera2 capability report for all cameras.
 * No camera permission required for reading characteristics.
 */
class MainActivity : AppCompatActivity() {

    private val report = StringBuilder()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        val reportView = TextView(this).apply { textSize = 12f }
        val copyBtn = Button(this).apply { text = "Copy report" }
        val shareBtn = Button(this).apply { text = "Share report" }
        val manualBtn = Button(this).apply { text = "Manual control test (part B) >" }
        val interopBtn = Button(this).apply { text = "CameraX Interop test (part C) >" }

        root.addView(TextView(this).apply { text = "SwissCam Probe - Camera2 capability report"; textSize = 18f })
        root.addView(reportView)
        root.addView(copyBtn)
        root.addView(shareBtn)
        root.addView(manualBtn)
        root.addView(interopBtn)
        setContentView(ScrollView(this).apply { addView(root) })

        buildReport()
        reportView.text = report.toString()

        copyBtn.setOnClickListener {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("probe", report.toString()))
        }
        shareBtn.setOnClickListener {
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, report.toString())
            }
            startActivity(Intent.createChooser(i, "Share probe report"))
        }
        manualBtn.setOnClickListener { startActivity(Intent(this, ManualActivity::class.java)) }
        interopBtn.setOnClickListener { startActivity(Intent(this, InteropActivity::class.java)) }
    }

    private fun buildReport() {
        val cm = getSystemService(CAMERA_SERVICE) as CameraManager
        report.appendLine("== SwissCam M0 probe ==")
        report.appendLine("device=${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} sdk=${android.os.Build.VERSION.SDK_INT} abi=${android.os.Build.SUPPORTED_ABIS.firstOrNull()}")
        report.appendLine()

        for (id in cm.cameraIdList) {
            val c = cm.getCameraCharacteristics(id)
            report.appendLine("--- camera $id ---")
            report.appendLine("hwLevel=${levelName(c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL))}")
            val facing = c.get(CameraCharacteristics.LENS_FACING)
            report.appendLine("facing=${when (facing) {
                CameraCharacteristics.LENS_FACING_BACK -> "back"
                CameraCharacteristics.LENS_FACING_FRONT -> "front"
                else -> "external/unknown"
            }}")

            val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
            report.appendLine("capabilities=[${caps.joinToString(", ") { capName(it) }}]")

            val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            if (map != null) {
                report.appendLine("rawSizes=${fmtSizes(map.getOutputSizes(ImageFormat.RAW_SENSOR))}")
                report.appendLine("jpegSizes(top8)=${fmtSizes(map.getOutputSizes(ImageFormat.JPEG)?.take(8)?.toTypedArray())}")
            }

            val sens = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            report.appendLine("sensitivityRange=$sens")
            val expo = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            report.appendLine("exposureRangeNs=$expo")
            report.appendLine("minFocusDiopters=${c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)}")
            report.appendLine("hyperfocal=${c.get(CameraCharacteristics.LENS_INFO_HYPERFOCAL_DISTANCE)}")
            report.appendLine("focalLengths=${c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString(",")}")
            report.appendLine("aeCompRange=${c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)}")
            val zslKey = c.availableCaptureRequestKeys.contains(android.hardware.camera2.CaptureRequest.CONTROL_ENABLE_ZSL)
            report.appendLine("CONTROL_ENABLE_ZSL available=$zslKey")
            val afModes = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.joinToString(",")
            report.appendLine("afModes=$afModes")
            report.appendLine()
        }
        report.appendLine("(part B/C require camera permission; run them from the buttons below)")
    }

    private fun levelName(v: Int?): String = when (v) {
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY(0)"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED(1)"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL(2)"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3(3)"
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL(4)"
        else -> "?($v)"
    }

    private fun capName(v: Int): String = when (v) {
        0 -> "BACKWARD_COMPATIBLE"
        1 -> "MANUAL_SENSOR"
        2 -> "MANUAL_POST_PROCESSING"
        3 -> "RAW"
        4 -> "PRIVATE_REPROCESSING"
        5 -> "READ_SENSOR_SETTINGS"
        6 -> "BURST_CAPTURE"
        7 -> "YUV_REPROCESSING"
        8 -> "DEPTH_OUTPUT"
        9 -> "CONSTRAINED_HIGH_SPEED_VIDEO"
        10 -> "MOTION_TRACKING"
        11 -> "LOGICAL_MULTI_CAMERA"
        12 -> "MONOCHROME"
        13 -> "SECURE_IMAGE_DATA"
        14 -> "SYSTEM_CAMERA"
        15 -> "OFFLINE_PROCESSING"
        16 -> "ULTRA_HIGH_RESOLUTION_SENSOR"
        17 -> "REMOSAIC_REPROCESSING"
        else -> "cap($v)"
    }

    private fun fmtSizes(sizes: Array<android.util.Size>?): String =
        sizes?.joinToString(",") { "${it.width}x${it.height}" } ?: "-"
}