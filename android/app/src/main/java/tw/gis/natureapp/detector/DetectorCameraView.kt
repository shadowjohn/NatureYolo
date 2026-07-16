package tw.gis.natureapp.detector

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Size
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.doOnAttach
import androidx.core.view.doOnLayout
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal sealed interface ReplacementOutcome {
    data class Installed(val cleanupError: Throwable? = null) : ReplacementOutcome
    data object Stale : ReplacementOutcome
    data object Stopped : ReplacementOutcome
    data class Failure(val error: Throwable) : ReplacementOutcome
}

internal sealed interface UpdateOutcome {
    data object Updated : UpdateOutcome
    data object Stale : UpdateOutcome
    data object Stopped : UpdateOutcome
    data class Failure(val error: Throwable) : UpdateOutcome
}

internal object DetectorRuntime {
    fun <T : AutoCloseable> replace(
        worker: Executor,
        callbackExecutor: Executor,
        stopped: () -> Boolean,
        next: T,
        current: () -> T?,
        assign: (T) -> Unit,
        commit: ((install: () -> Unit) -> Boolean),
        completion: (ReplacementOutcome) -> Unit,
    ) {
        val complete = once(callbackExecutor, completion)
        if (stopped()) {
            complete(next.closeFailure()?.let(ReplacementOutcome::Failure) ?: ReplacementOutcome.Stopped)
            return
        }
        try {
            worker.execute {
                if (stopped()) {
                    complete(next.closeFailure()?.let(ReplacementOutcome::Failure) ?: ReplacementOutcome.Stopped)
                    return@execute
                }
                var previous: T? = null
                var installed = false
                try {
                    val committed = commit {
                        previous = current()
                        assign(next)
                        installed = true
                    }
                    if (!committed) {
                        if (installed) {
                            val error = IllegalStateException("Commit installed detector but reported stale")
                            previous.closeFailure()?.let(error::addSuppressed)
                            complete(ReplacementOutcome.Installed(error))
                        } else {
                            complete(next.closeFailure()?.let(ReplacementOutcome::Failure) ?: ReplacementOutcome.Stale)
                        }
                    } else if (!installed) {
                        val error = IllegalStateException("Commit completed without installing detector")
                        next.closeFailure()?.let(error::addSuppressed)
                        complete(ReplacementOutcome.Failure(error))
                    } else {
                        complete(ReplacementOutcome.Installed(previous.closeFailure()))
                    }
                } catch (error: Throwable) {
                    if (installed) {
                        previous.closeFailure()?.let(error::addSuppressed)
                        complete(ReplacementOutcome.Installed(error))
                    } else {
                        next.closeFailure()?.let(error::addSuppressed)
                        complete(ReplacementOutcome.Failure(error))
                    }
                }
            }
        } catch (error: Throwable) {
            next.closeFailure()?.let(error::addSuppressed)
            complete(ReplacementOutcome.Failure(error))
        }
    }

    fun update(
        worker: Executor,
        callbackExecutor: Executor,
        stopped: () -> Boolean,
        update: () -> Unit,
        commit: ((update: () -> Unit) -> Boolean),
        completion: (UpdateOutcome) -> Unit,
    ) {
        val complete = once(callbackExecutor, completion)
        if (stopped()) {
            complete(UpdateOutcome.Stopped)
            return
        }
        try {
            worker.execute {
                if (stopped()) {
                    complete(UpdateOutcome.Stopped)
                    return@execute
                }
                try {
                    complete(if (commit(update)) UpdateOutcome.Updated else UpdateOutcome.Stale)
                } catch (error: Throwable) {
                    complete(UpdateOutcome.Failure(error))
                }
            }
        } catch (error: Throwable) {
            complete(UpdateOutcome.Failure(error))
        }
    }

    private fun <T> once(executor: Executor, completion: (T) -> Unit): (T) -> Unit {
        val completed = AtomicBoolean(false)
        return { outcome ->
            if (completed.compareAndSet(false, true)) executor.execute { completion(outcome) }
        }
    }

    private fun AutoCloseable?.closeFailure(): Throwable? {
        if (this == null) return null
        return runCatching { close() }.exceptionOrNull()
    }
}

internal data class FramePixels(val pixels: IntArray, val width: Int, val height: Int) {
    fun crop(left: Int, top: Int, right: Int, bottom: Int): FramePixels {
        require(left in 0 until right && right <= width && top in 0 until bottom && bottom <= height)
        val croppedWidth = right - left
        val croppedHeight = bottom - top
        return FramePixels(IntArray(croppedWidth * croppedHeight) { index ->
            pixels[(top + index / croppedWidth) * width + left + index % croppedWidth]
        }, croppedWidth, croppedHeight)
    }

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

internal class InferenceFailureGate {
    private val value = AtomicBoolean(false)
    val failed: Boolean get() = value.get()
    fun failOnce(): Boolean = value.compareAndSet(false, true)
    fun reset() = value.set(false)
}

class DetectorCameraView(
    context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val onCameraError: (String) -> Unit,
    private val onPermissionDenied: () -> Unit,
) : FrameLayout(context), DefaultLifecycleObserver {
    private val previewView = PreviewView(context).apply {
        layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)
        scaleType = PreviewView.ScaleType.FILL_CENTER
    }
    private val overlay = DetectorOverlayView(context).apply { layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT) }
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val inferenceExecutor = Executors.newSingleThreadExecutor()
    private val mainExecutor: Executor = ContextCompat.getMainExecutor(context)
    private val inferenceRunning = AtomicBoolean(false)
    private val bindRequested = AtomicBoolean(false)
    private val stopped = AtomicBoolean(false)
    private val waitingForLayout = AtomicBoolean(false)
    private val permissionDeniedReported = AtomicBoolean(false)
    private val inferenceFailure = InferenceFailureGate()
    @Volatile private var detector: YoloDetector? = null
    @Volatile private var enabled = false
    private var cameraProvider: ProcessCameraProvider? = null

    init {
        setBackgroundColor(Color.BLACK)
        addView(previewView)
        addView(overlay)
        lifecycleOwner.lifecycle.addObserver(this)
    }

    fun startCamera(resetInferenceError: Boolean = true) {
        if (stopped.get()) return
        if (resetInferenceError) {
            inferenceFailure.reset()
            permissionDeniedReported.set(false)
        }
        enabled = true
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) bindCamera()
    }

    internal fun replaceDetector(
        next: YoloDetector,
        commit: ((install: () -> Unit) -> Boolean),
        completion: (ReplacementOutcome) -> Unit,
    ) {
        DetectorRuntime.replace(
            worker = inferenceExecutor,
            callbackExecutor = mainExecutor,
            stopped = stopped::get,
            next = next,
            current = { detector },
            assign = {
                detector = it
                inferenceFailure.reset()
            },
            commit = commit,
            completion = completion,
        )
    }

    internal fun setThreshold(
        value: Float,
        commit: ((update: () -> Unit) -> Boolean),
        completion: (UpdateOutcome) -> Unit,
    ) {
        DetectorRuntime.update(
            worker = inferenceExecutor,
            callbackExecutor = mainExecutor,
            stopped = stopped::get,
            update = { detector?.threshold = value },
            commit = commit,
            completion = completion,
        )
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
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            enabled = false
            reportPermissionDenied()
            return
        }
        if (!previewView.isAttachedToWindow) {
            if (waitingForLayout.compareAndSet(false, true)) {
                previewView.doOnAttach {
                    waitingForLayout.set(false)
                    bindCamera()
                }
            }
            return
        }
        if (!previewView.isLaidOut) {
            if (waitingForLayout.compareAndSet(false, true)) {
                previewView.doOnLayout {
                    waitingForLayout.set(false)
                    bindCamera()
                }
            }
            return
        }
        val viewPort = previewView.viewPort ?: run {
            onCameraError("相機預覽尚未完成配置")
            return
        }
        if (!bindRequested.compareAndSet(false, true)) return
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                if (!enabled || !lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return@addListener
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    enabled = false
                    reportPermissionDenied()
                    return@addListener
                }
                permissionDeniedReported.set(false)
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
                val group = UseCaseGroup.Builder()
                    .setViewPort(viewPort)
                    .addUseCase(preview)
                    .addUseCase(analysis)
                    .build()
                provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, group)
            } catch (_: SecurityException) {
                enabled = false
                reportPermissionDenied()
            } catch (error: Throwable) {
                onCameraError(error.message ?: "相機啟動失敗")
            } finally {
                bindRequested.set(false)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun analyze(image: ImageProxy) {
        try {
            if (inferenceFailure.failed) return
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
                    } catch (error: Throwable) {
                        reportInferenceFailure(error)
                    } finally {
                        bitmap.recycle()
                        inferenceRunning.set(false)
                    }
                }
            } catch (error: RuntimeException) {
                bitmap.recycle()
                reportInferenceFailure(error)
                throw error
            }
        } catch (error: Throwable) {
            inferenceRunning.set(false)
            reportInferenceFailure(error)
        } finally {
            image.close()
        }
    }

    private fun ImageProxy.toRotatedBitmap(): Bitmap {
        // CameraX handles YUV rowStride/pixelStride; ViewPort supplies the shared cropRect.
        val raw = toBitmap()
        val cropped = try {
            val argb = IntArray(raw.width * raw.height)
            raw.getPixels(argb, 0, raw.width, 0, 0, raw.width, raw.height)
            val rect = cropRect
            FramePixels(argb, raw.width, raw.height).crop(rect.left, rect.top, rect.right, rect.bottom)
        } finally {
            raw.recycle()
        }
        val rotated = FramePixels.rotate(cropped.pixels, cropped.width, cropped.height, imageInfo.rotationDegrees)
        return Bitmap.createBitmap(rotated.pixels, rotated.width, rotated.height, Bitmap.Config.ARGB_8888)
    }

    private fun reportInferenceFailure(error: Throwable) {
        if (!inferenceFailure.failOnce()) return
        post {
            overlay.clear()
            onCameraError(error.message ?: "即時辨識失敗")
        }
    }

    private fun reportPermissionDenied() {
        if (permissionDeniedReported.compareAndSet(false, true)) onPermissionDenied()
    }
}
