package tw.gis.natureapp.detector

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.provider.Settings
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
                    downloadRunning.set(false)
                    call.reject("辨識設定已更新")
                    return@execute
                }
                val detector = YoloDetector(file.absolutePath, latest.labels, latest.threshold)
                activity.runOnUiThread {
                    cameraView.replaceDetector(
                        detector,
                        prepare = { candidate ->
                            val current = config.current(request.generation) ?: return@replaceDetector false
                            candidate.threshold = current.threshold
                            true
                        },
                    ) { installed ->
                        downloadRunning.set(false)
                        if (installed) {
                            emitState("model-ready")
                            call.resolve()
                        } else {
                            call.reject("辨識設定已更新")
                        }
                    }
                }
            } catch (error: Throwable) {
                downloadRunning.set(false)
                if (config.current(request.generation) == null) {
                    call.reject("辨識設定已更新")
                    return@execute
                }
                val message = error.message ?: "模型下載失敗"
                emitState("error", message)
                call.reject(message, error as? Exception)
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
        if (config.setThreshold(value) == null) {
            call.reject("請先啟動辨識器")
            return
        }
        activity.runOnUiThread {
            cameraView.setThreshold(value) { call.resolve() }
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
        ioExecutor.execute {
            try {
                ModelStore.validateLength(EXPECTED_MODEL_LENGTH, file.length())
                val latest = config.current(generation)
                if (latest == null) {
                    call.reject("辨識設定已更新")
                    return@execute
                }
                val detector = YoloDetector(file.absolutePath, latest.labels, latest.threshold)
                activity.runOnUiThread {
                    cameraView.replaceDetector(
                        detector,
                        prepare = { candidate ->
                            val current = config.current(generation) ?: return@replaceDetector false
                            candidate.threshold = current.threshold
                            true
                        },
                    ) { installed ->
                        if (installed) {
                            emitState("model-ready")
                            call.resolve(JSObject().put("modelReady", true))
                        } else {
                            call.reject("辨識設定已更新")
                        }
                    }
                }
            } catch (error: Throwable) {
                if (config.current(generation) == null) {
                    call.reject("辨識設定已更新")
                    return@execute
                }
                val message = error.message ?: "模型無法開啟"
                emitState("error", message)
                call.reject(message, error as? Exception)
            }
        }
    }

    private fun parseConfig(call: PluginCall): DetectorStartConfig {
        val url = requireNotNull(call.getString("modelUrl")) { "缺少模型網址" }
        val filename = requireNotNull(call.getString("modelFilename")) { "缺少模型檔名" }
        val labels = requireNotNull(call.getArray("labels")) { "缺少模型標籤" }.toList<String>()
        val threshold = requireNotNull(call.getFloat("threshold")) { "缺少信心度" }
        require(url.startsWith("https://")) { "模型網址必須使用 HTTPS" }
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
                    cameraView.replaceDetector(
                        detector,
                        prepare = { candidate ->
                            val current = config.current(request.generation) ?: return@replaceDetector false
                            candidate.threshold = current.threshold
                            true
                        },
                    ) { installed ->
                        if (installed) emitState("model-ready")
                    }
                }
            } catch (error: Throwable) {
                if (config.current(request.generation) == null) return@execute
                emitState("error", error.message ?: "模型無法開啟")
            }
        }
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
        private const val MODEL_FILENAME = "project_11_onnx.onnx"
        private const val EXPECTED_MODEL_LENGTH = 10_788_809L
        private const val CONFIG_GENERATION = "_natureGeneration"
    }
}
