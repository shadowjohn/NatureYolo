package tw.gis.natureapp.detector

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.view.ViewGroup
import com.getcapacitor.JSObject
import com.getcapacitor.PermissionState
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import com.getcapacitor.annotation.Permission
import com.getcapacitor.annotation.PermissionCallback
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal const val PHASE_A_MODEL_URL = "https://3wa.tw/myyolo/?mode=downloadONNX&project_id=11"

internal fun validatePhaseAModelUrl(url: String) {
    require(url == PHASE_A_MODEL_URL) { "不支援的模型網址" }
}

internal data class DetectorStartConfig(
    val modelUrl: String,
    val modelFilename: String,
    val labels: List<String>,
    val threshold: Float,
)

internal data class DetectorConfigSnapshot(val generation: Long, val config: DetectorStartConfig)

internal class DetectorConfigState {
    private var generation = 0L
    private var config: DetectorStartConfig? = null

    @Synchronized
    fun begin(next: DetectorStartConfig): DetectorConfigSnapshot {
        generation += 1
        config = next
        return DetectorConfigSnapshot(generation, next)
    }

    @Synchronized
    fun current(): DetectorConfigSnapshot? = config?.let { DetectorConfigSnapshot(generation, it) }

    @Synchronized
    fun current(expectedGeneration: Long): DetectorStartConfig? = config?.takeIf { generation == expectedGeneration }

    @Synchronized
    fun setThreshold(value: Float): DetectorConfigSnapshot? {
        val updated = config?.copy(threshold = value) ?: return null
        config = updated
        return DetectorConfigSnapshot(generation, updated)
    }

    @Synchronized
    fun commitIfCurrent(expectedGeneration: Long, commit: (DetectorStartConfig) -> Unit): Boolean {
        val current = config?.takeIf { generation == expectedGeneration } ?: return false
        commit(current)
        return true
    }
}

internal inline fun completeDownload(running: AtomicBoolean, completion: () -> Unit) {
    try {
        completion()
    } finally {
        running.set(false)
    }
}

@CapacitorPlugin(
    name = "NatureDetector",
    permissions = [Permission(alias = "camera", strings = [Manifest.permission.CAMERA])],
)
class NatureDetectorPlugin : Plugin() {
    private lateinit var cameraView: DetectorCameraView
    private lateinit var modelStore: ModelStore
    private val ioExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val downloadRunning = AtomicBoolean(false)
    private val returningFromSettings = AtomicBoolean(false)
    private val config = DetectorConfigState()

    override fun load() {
        modelStore = ModelStore(context)
        activity.runOnUiThread {
            cameraView = DetectorCameraView(
                activity,
                activity,
                onCameraError = { emitState("error", it) },
                onPermissionDenied = { emitPermissionDenied() },
            )
            val webView = bridge.webView
            val parent = webView.parent as ViewGroup
            parent.addView(cameraView, parent.indexOfChild(webView), ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            webView.setBackgroundColor(Color.TRANSPARENT)
            webView.background?.alpha = 0
        }
    }

    @PluginMethod
    fun start(call: PluginCall) {
        val parsed = try {
            parseConfig(call)
        } catch (error: Exception) {
            call.reject(error.message ?: "啟動參數無效", error)
            return
        }
        val request = config.begin(parsed)
        call.data.put(CONFIG_GENERATION, request.generation)
        if (getPermissionState("camera") == PermissionState.GRANTED) {
            completeStart(call, request.generation)
        } else {
            requestPermissionForAlias("camera", call, "cameraPermissionResult")
        }
    }

    @PermissionCallback
    private fun cameraPermissionResult(call: PluginCall) {
        val generation = call.getLong(CONFIG_GENERATION) ?: run {
            call.reject("啟動狀態遺失")
            return
        }
        if (config.current(generation) == null) {
            call.reject("辨識設定已更新")
            return
        }
        if (getPermissionState("camera") == PermissionState.GRANTED) {
            completeStart(call, generation)
        } else {
            emitPermissionDenied()
            call.resolve(JSObject().put("modelReady", false))
        }
    }

    @PluginMethod
    fun downloadModel(call: PluginCall) {
        val request = config.current()
        if (request == null) {
            call.reject("請先啟動辨識器")
            return
        }
        val active = request.config
        if (!downloadRunning.compareAndSet(false, true)) {
            call.reject("模型正在下載中")
            return
        }
        emitState("downloading")
        try {
            ioExecutor.execute {
                try {
                    val file = modelStore.download(
                        active.modelUrl,
                        active.modelFilename,
                        EXPECTED_MODEL_LENGTH,
                        active.labels,
                    ) { received, total ->
                        val event = JSObject()
                            .put("received", received)
                            .put("total", total)
                            .put("percent", received * 100.0 / total)
                        activity.runOnUiThread { notifyListeners("downloadProgress", event) }
                    }
                    val latest = config.current(request.generation)
                    if (latest == null) {
                        completeDownload(downloadRunning) { call.reject(SUPERSEDED) }
                        return@execute
                    }
                    val detector = YoloDetector(file.absolutePath, latest.labels, latest.threshold)
                    activity.runOnUiThread {
                        replaceForGeneration(detector, request.generation) { outcome ->
                            completeDownload(downloadRunning) {
                                finishInstall(call, request.generation, outcome) { call.resolve() }
                            }
                        }
                    }
                } catch (error: Throwable) {
                    completeDownload(downloadRunning) {
                        rejectIfCurrent(call, request.generation, error.message ?: "模型下載失敗", error)
                    }
                }
            }
        } catch (error: Throwable) {
            completeDownload(downloadRunning) {
                rejectIfCurrent(call, request.generation, error.message ?: "模型下載失敗", error)
            }
        }
    }

    @PluginMethod
    fun setThreshold(call: PluginCall) {
        val value = call.getFloat("value")
        if (value == null || !value.isFinite() || value !in .05f..0.9f) {
            call.reject("信心度必須介於 0.05 與 0.90")
            return
        }
        val request = config.setThreshold(value)
        if (request == null) {
            call.reject("請先啟動辨識器")
            return
        }
        activity.runOnUiThread {
            cameraView.setThreshold(
                value,
                commit = { update -> config.commitIfCurrent(request.generation) { update() } },
            ) { outcome ->
                when (outcome) {
                    UpdateOutcome.Updated -> {
                        if (!config.commitIfCurrent(request.generation) { call.resolve() }) call.reject(SUPERSEDED)
                    }
                    UpdateOutcome.Stale -> call.reject(SUPERSEDED)
                    UpdateOutcome.Stopped -> call.reject(DETECTOR_STOPPED)
                    is UpdateOutcome.Failure -> rejectIfCurrent(
                        call,
                        request.generation,
                        outcome.error.message ?: "信心度更新失敗",
                        outcome.error,
                    )
                }
            }
        }
    }

    @PluginMethod
    fun openSettings(call: PluginCall) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        activity.runOnUiThread {
            returningFromSettings.set(true)
            activity.startActivity(intent)
            call.resolve()
        }
    }

    override fun handleOnResume() {
        super.handleOnResume()
        if (::cameraView.isInitialized && config.current() != null) {
            activity.runOnUiThread { cameraView.startCamera(resetInferenceError = false) }
            if (getPermissionState("camera") == PermissionState.GRANTED && returningFromSettings.compareAndSet(true, false)) {
                resumeAfterSettings()
            }
        }
    }

    override fun handleOnDestroy() {
        if (::cameraView.isInitialized) activity.runOnUiThread { cameraView.shutdown() }
        ioExecutor.shutdownNow()
        super.handleOnDestroy()
    }

    private fun completeStart(call: PluginCall, generation: Long) {
        val active = config.current(generation) ?: run {
            call.reject("啟動參數遺失")
            return
        }
        activity.runOnUiThread {
            cameraView.startCamera()
            emitState("camera-ready")
        }
        val file = modelStore.model(active.modelFilename)
        if (!file.isFile) {
            if (config.current(generation) == null) {
                call.reject("辨識設定已更新")
                return
            }
            emitState("model-missing")
            call.resolve(JSObject().put("modelReady", false))
            return
        }
        try {
            ioExecutor.execute {
                try {
                    ModelStore.validateLength(EXPECTED_MODEL_LENGTH, file.length())
                    val latest = config.current(generation)
                    if (latest == null) {
                        call.reject(SUPERSEDED)
                        return@execute
                    }
                    val detector = YoloDetector(file.absolutePath, latest.labels, latest.threshold)
                    activity.runOnUiThread {
                        replaceForGeneration(detector, generation) { outcome ->
                            finishInstall(call, generation, outcome) {
                                call.resolve(JSObject().put("modelReady", true))
                            }
                        }
                    }
                } catch (error: Throwable) {
                    rejectIfCurrent(call, generation, error.message ?: "模型無法開啟", error)
                }
            }
        } catch (error: Throwable) {
            rejectIfCurrent(call, generation, error.message ?: "模型無法開啟", error)
        }
    }

    private fun parseConfig(call: PluginCall): DetectorStartConfig {
        val url = requireNotNull(call.getString("modelUrl")) { "缺少模型網址" }
        val filename = requireNotNull(call.getString("modelFilename")) { "缺少模型檔名" }
        val labels = requireNotNull(call.getArray("labels")) { "缺少模型標籤" }.toList<String>()
        val threshold = requireNotNull(call.getFloat("threshold")) { "缺少信心度" }
        validatePhaseAModelUrl(url)
        require(filename == MODEL_FILENAME) { "不支援的模型檔名" }
        require(labels.size == 80 && labels.all { it.isNotBlank() }) { "模型標籤必須為 80 個非空字串" }
        require(threshold.isFinite() && threshold in .05f..0.9f) { "信心度必須介於 0.05 與 0.90" }
        return DetectorStartConfig(url, filename, labels, threshold)
    }

    private fun resumeAfterSettings() {
        val request = config.current() ?: return
        val active = request.config
        emitState("camera-ready")
        val file = modelStore.model(active.modelFilename)
        if (!file.isFile) {
            emitState("model-missing")
            return
        }
        ioExecutor.execute {
            try {
                ModelStore.validateLength(EXPECTED_MODEL_LENGTH, file.length())
                val latest = config.current(request.generation) ?: return@execute
                val detector = YoloDetector(file.absolutePath, latest.labels, latest.threshold)
                activity.runOnUiThread {
                    replaceForGeneration(detector, request.generation) { outcome ->
                        when (outcome) {
                            is ReplacementOutcome.Installed -> {
                                outcome.cleanupError?.let { Log.w(TAG, "舊辨識器關閉失敗", it) }
                                config.commitIfCurrent(request.generation) { emitState("model-ready") }
                            }
                            is ReplacementOutcome.Failure -> config.commitIfCurrent(request.generation) {
                                emitState("error", outcome.error.message ?: "模型無法開啟")
                            }
                            ReplacementOutcome.Stale, ReplacementOutcome.Stopped -> Unit
                        }
                    }
                }
            } catch (error: Throwable) {
                if (config.current(request.generation) == null) return@execute
                emitState("error", error.message ?: "模型無法開啟")
            }
        }
    }

    private fun replaceForGeneration(
        detector: YoloDetector,
        generation: Long,
        completion: (ReplacementOutcome) -> Unit,
    ) {
        cameraView.replaceDetector(
            detector,
            commit = { install ->
                config.commitIfCurrent(generation) { current ->
                    detector.threshold = current.threshold
                    install()
                }
            },
            completion = completion,
        )
    }

    private fun finishInstall(
        call: PluginCall,
        generation: Long,
        outcome: ReplacementOutcome,
        resolve: () -> Unit,
    ) {
        when (outcome) {
            is ReplacementOutcome.Installed -> {
                outcome.cleanupError?.let { Log.w(TAG, "舊辨識器關閉失敗", it) }
                if (!config.commitIfCurrent(generation) {
                        emitStateSafely("model-ready")
                        resolve()
                    }
                ) {
                    call.reject(SUPERSEDED)
                }
            }
            ReplacementOutcome.Stale -> call.reject(SUPERSEDED)
            ReplacementOutcome.Stopped -> call.reject(DETECTOR_STOPPED)
            is ReplacementOutcome.Failure -> rejectIfCurrent(
                call,
                generation,
                outcome.error.message ?: "辨識器安裝失敗",
                outcome.error,
            )
        }
    }

    private fun rejectIfCurrent(call: PluginCall, generation: Long, message: String, error: Throwable) {
        if (!config.commitIfCurrent(generation) {
                emitStateSafely("error", message)
                call.reject(message, error as? Exception)
            }
        ) {
            call.reject(SUPERSEDED)
        }
    }

    private fun emitStateSafely(state: String, message: String? = null) {
        runCatching { emitState(state, message) }
            .onFailure { Log.e(TAG, "狀態通知失敗：$state", it) }
    }

    private fun emitState(state: String, message: String? = null) {
        val event = JSObject().put("state", state)
        if (message != null) event.put("message", message)
        activity.runOnUiThread { notifyListeners("state", event) }
    }

    private fun emitPermissionDenied() {
        emitState("permission-denied", "需要相機權限才能即時辨識")
    }

    companion object {
        private const val TAG = "NatureDetector"
        private const val MODEL_FILENAME = "project_11_onnx.onnx"
        private const val EXPECTED_MODEL_LENGTH = 10_788_809L
        private const val CONFIG_GENERATION = "_natureGeneration"
        private const val SUPERSEDED = "辨識設定已更新"
        private const val DETECTOR_STOPPED = "辨識器已停止"
    }
}
