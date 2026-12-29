package dev.johnrinehart.fsend

import android.app.Activity
import android.app.Dialog
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import dev.johnrinehart.fsend.core.NativeBridge
import dev.johnrinehart.fsend.core.QrCodec
import dev.johnrinehart.fsend.core.QrShareTarget
import dev.johnrinehart.fsend.core.nativeDecodeQrGrayscale
import java.util.concurrent.atomic.AtomicBoolean

internal class QrScannerDialog(
    private val activity: Activity,
    private val palette: ThemePalette,
    private val onDecoded: (QrShareTarget) -> Unit,
) {
    private val resolved = AtomicBoolean(false)
    private var dialog: Dialog? = null
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var imageReader: ImageReader? = null
    private var captureSession: CameraCaptureSession? = null
    private var cameraDevice: CameraDevice? = null

    fun show() {
        val dlg = Dialog(activity)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(
            UiComponents.roundedBg(activity, palette.surface, SHEET_RADIUS_DP, palette.outline)
        )
        dlg.setOnDismissListener { stopCamera() }
        dlg.setContentView(buildContentView(dlg))
        dialog = dlg
        val thread = HandlerThread("fsend-qr-camera").apply { start() }
        cameraThread = thread
        cameraHandler = Handler(thread.looper)
        dlg.show()
    }

    private fun buildContentView(dlg: Dialog): LinearLayout {
        val pad = UiComponents.dp(activity, DIALOG_PAD_DP)
        val previewBoxPx = UiComponents.dp(activity, PREVIEW_SIZE_DP)
        val frame =
            FrameLayout(activity).apply {
                background =
                    UiComponents.roundedBg(
                        activity,
                        palette.surfaceHigh,
                        PREVIEW_RADIUS_DP,
                        palette.primary,
                    )
                clipToOutline = true
                addView(
                    createScannerTextureView(),
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }

        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(pad, pad, pad, pad)
            addView(
                UiLayout.boldLabel(
                    activity,
                    palette,
                    activity.getString(R.string.scan_qr_title),
                    TITLE_SP,
                )
            )
            addView(
                UiLayout.bodyLabel(
                        activity,
                        palette,
                        activity.getString(R.string.scan_qr_subtitle),
                        SUBTITLE_SP,
                        muted = true,
                    )
                    .apply { setPadding(0, pad / QUARTER_DIV, 0, pad / HALF_DIV) }
            )
            addView(frame, LinearLayout.LayoutParams(previewBoxPx, previewBoxPx))
            addView(
                UiButtons.outlined(activity, palette, activity.getString(R.string.cancel_action)) {
                        dlg.dismiss()
                    }
                    .apply { layoutParams = UiLayout.topGapParams(activity) }
            )
        }
    }

    private fun createScannerTextureView(): TextureView =
        TextureView(activity).apply {
            surfaceTextureListener =
                object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        openRearCamera(st)
                    }

                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) =
                        Unit

                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true

                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                }
        }

    private fun openRearCamera(surfaceTexture: SurfaceTexture) {
        val manager = activity.getSystemService(CameraManager::class.java)
        val camId = manager?.let(::pickCameraId)
        val handler = cameraHandler
        if (manager == null || camId == null || handler == null) {
            return
        }

        val scanSize = pickAnalysisSize(manager, camId)
        surfaceTexture.setDefaultBufferSize(scanSize.first, scanSize.second)
        val reader =
            ImageReader.newInstance(
                scanSize.first,
                scanSize.second,
                ImageFormat.YUV_420_888,
                MAX_IMAGES,
            )
        reader.setOnImageAvailableListener({ r -> inspectNextFrame(r) }, handler)
        imageReader = reader

        try {
            manager.openCamera(
                camId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        cameraDevice = camera
                        createPreviewSession(camera, Surface(surfaceTexture), reader.surface)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                    }
                },
                handler,
            )
        } catch (_: CameraAccessException) {
            dialog?.dismiss()
        } catch (_: SecurityException) {
            dialog?.dismiss()
        }
    }

    @Suppress("DEPRECATION")
    private fun createPreviewSession(
        camera: CameraDevice,
        previewSurface: Surface,
        analysisSurface: Surface,
    ) {
        val handler = cameraHandler ?: return
        try {
            val reqBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            reqBuilder.addTarget(previewSurface)
            reqBuilder.addTarget(analysisSurface)
            reqBuilder.set(
                CaptureRequest.CONTROL_AF_MODE,
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
            )
            camera.createCaptureSession(
                listOf(previewSurface, analysisSurface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        captureSession = session
                        runCatching {
                            session.setRepeatingRequest(reqBuilder.build(), null, handler)
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) = Unit
                },
                handler,
            )
        } catch (_: CameraAccessException) {
            dialog?.dismiss()
        }
    }

    private fun inspectNextFrame(reader: ImageReader) {
        val image = reader.acquireLatestImage() ?: return
        try {
            if (!resolved.get()) {
                val w = image.width
                val h = image.height
                val luma = extractLumaPlane(image, w, h)
                val raw = NativeBridge.nativeDecodeQrGrayscale(luma, w, h)
                val target = QrCodec.parsePayload(raw)
                if (target != null && resolved.compareAndSet(false, true)) {
                    activity.runOnUiThread {
                        dialog?.dismiss()
                        onDecoded(target)
                    }
                }
            }
        } finally {
            image.close()
        }
    }

    private fun extractLumaPlane(image: Image, width: Int, height: Int): ByteArray {
        val plane = image.planes[0]
        val buf = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val out = ByteArray(width * height)
        if (pixelStride == 1 && rowStride == width) {
            buf.get(out, 0, out.size)
        } else {
            val rowBuf = ByteArray(rowStride)
            for (y in 0 until height) {
                buf.position(y * rowStride)
                buf.get(rowBuf, 0, minOf(rowStride, buf.remaining()))
                val base = y * width
                for (x in 0 until width) {
                    out[base + x] = rowBuf[x * pixelStride]
                }
            }
        }
        return out
    }

    private fun pickCameraId(manager: CameraManager): String? {
        val ids = runCatching { manager.cameraIdList }.getOrNull().orEmpty()
        val back = ids.firstOrNull { id ->
            val facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            facing == CameraCharacteristics.LENS_FACING_BACK
        }
        return back ?: ids.firstOrNull()
    }

    private fun pickAnalysisSize(manager: CameraManager, camId: String): Pair<Int, Int> {
        val map =
            runCatching {
                    manager
                        .getCameraCharacteristics(camId)
                        .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                }
                .getOrNull()
        val sizes = map?.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
        val hd = sizes.firstOrNull { it.width == HD_SCAN_WIDTH && it.height == HD_SCAN_HEIGHT }
        return if (hd != null) {
            hd.width to hd.height
        } else {
            SCAN_WIDTH to SCAN_HEIGHT
        }
    }

    private fun stopCamera() {
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
    }

    companion object {
        private const val HD_SCAN_WIDTH = 1280
        private const val HD_SCAN_HEIGHT = 720
        private const val SCAN_WIDTH = 640
        private const val SCAN_HEIGHT = 480
        private const val MAX_IMAGES = 2
        private const val PREVIEW_SIZE_DP = 260
        private const val DIALOG_PAD_DP = 22
        private const val SHEET_RADIUS_DP = 26f
        private const val PREVIEW_RADIUS_DP = 20f
        private const val TITLE_SP = 19f
        private const val SUBTITLE_SP = 13.5f
        private const val HALF_DIV = 2
        private const val QUARTER_DIV = 4
    }
}
