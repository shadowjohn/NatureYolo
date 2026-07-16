package tw.gis.natureapp.detector

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Size
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal data class FramePixels(val pixels: IntArray, val width: Int, val height: Int) {
    companion object {
        fun rotate(source: IntArray, width: Int, height: Int, degrees: Int): FramePixels {
            require(source.size == width * height)
            return when (degrees) {
                0 -> FramePixels(source, width, height)
                90 -> FramePixels(IntArray(source.size) { index ->
                    val x = index % height
                    val y = index / height
                    source[(height - 1 - x) * width + y]
                }, height, width)
                180 -> FramePixels(IntArray(source.size) { source[source.lastIndex - it] }, width, height)
                270 -> FramePixels(IntArray(source.size) { index ->
                    val x = index % height
                    val y = index / height
                    source[x * width + (width - 1 - y)]
                }, height, width)
                else -> throw IllegalArgumentException("不支援的相機旋轉角度：$degrees")
            }
        }
    }
}

class DetectorCameraView(
    context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val onCameraError: (String) -> Unit,
) : FrameLayout(context), DefaultLifecycleObserver {
    private val previewView = PreviewView(context).apply {
        layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)
        scaleType = PreviewView.ScaleType.FILL_CENTER
    }
    private val overlay = DetectorOverlayView(context).apply { layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT) }
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val inferenceExecutor = Executors.newSingleThreadExecutor()
    private val inferenceRunning = AtomicBoolean(false)
    private val bindRequested = AtomicBoolean(false)
    private val stopped = AtomicBoolean(false)
    @Volatile private var detector: YoloDetector? = null
    @Volatile private var enabled = false
    private var cameraProvider: ProcessCameraProvider? = null

    init {
        setBackgroundColor(Color.BLACK)
        addView(previewView)
        addView(overlay)
        lifecycleOwner.lifecycle.addObserver(this)
    }

    fun startCamera() {
        if (stopped.get()) return
        enabled = true
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) bindCamera()
    }

    fun replaceDetector(next: YoloDetector?, afterReplace: (() -> Unit)? = null) {
        if (stopped.get()) {
            next?.close()
            return
        }
        try {
            inferenceExecutor.execute {
                if (stopped.get()) {
                    next?.close()
                    return@execute
                }
                val previous = detector
                detector = next
                previous?.close()
                afterReplace?.let { post(it) }
            }
        } catch (error: RuntimeException) {
            next?.close()
            if (!stopped.get()) throw error
        }
    }

    fun setThreshold(value: Float) {
        detector?.threshold = value
    }

    override fun onStart(owner: LifecycleOwner) {
        if (enabled) bindCamera()
    }

    override fun onStop(owner: LifecycleOwner) {
        cameraProvider?.unbindAll()
    }

    override fun onDestroy(owner: LifecycleOwner) {
        shutdown()
    }

    fun shutdown() {
        if (!stopped.compareAndSet(false, true)) return
        enabled = false
        cameraProvider?.unbindAll()
        lifecycleOwner.lifecycle.removeObserver(this)
        inferenceExecutor.execute {
            detector?.close()
            detector = null
        }
        analysisExecutor.shutdown()
        inferenceExecutor.shutdown()
    }

    private fun bindCamera() {
        if (!bindRequested.compareAndSet(false, true)) return
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                if (!enabled || !lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return@addListener
                val provider = future.get()
                cameraProvider = provider
                val resolution = ResolutionSelector.Builder()
                    .setResolutionStrategy(ResolutionStrategy(Size(640, 640), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build()
                val preview = Preview.Builder()
                    .setResolutionSelector(resolution)
                    .build()
                    .also { it.surfaceProvider = previewView.surfaceProvider }
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolution)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { it.setAnalyzer(analysisExecutor, ::analyze) }
                provider.unbindAll()
                provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (error: Throwable) {
                onCameraError(error.message ?: "相機啟動失敗")
            } finally {
                bindRequested.set(false)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun analyze(image: ImageProxy) {
        try {
            if (!inferenceRunning.compareAndSet(false, true)) return
            if (detector == null) {
                inferenceRunning.set(false)
                return
            }
            val bitmap = image.toRotatedBitmap()
            try {
                inferenceExecutor.execute {
                    try {
                        val current = detector ?: return@execute
                        val detections = current.detect(bitmap)
                        val sourceWidth = bitmap.width
                        val sourceHeight = bitmap.height
                        overlay.post { overlay.show(detections, current.labels, sourceWidth, sourceHeight) }
                    } finally {
                        bitmap.recycle()
                        inferenceRunning.set(false)
                    }
                }
            } catch (error: RuntimeException) {
                bitmap.recycle()
                throw error
            }
        } catch (error: Throwable) {
            inferenceRunning.set(false)
        } finally {
            image.close()
        }
    }

    private fun ImageProxy.toRotatedBitmap(): Bitmap {
        // CameraX handles YUV rowStride/pixelStride; only the display rotation remains here.
        val raw = toBitmap()
        if (imageInfo.rotationDegrees == 0) return raw
        val argb = IntArray(raw.width * raw.height)
        raw.getPixels(argb, 0, raw.width, 0, 0, raw.width, raw.height)
        val rotated = FramePixels.rotate(argb, raw.width, raw.height, imageInfo.rotationDegrees)
        raw.recycle()
        return Bitmap.createBitmap(rotated.pixels, rotated.width, rotated.height, Bitmap.Config.ARGB_8888)
    }
}
