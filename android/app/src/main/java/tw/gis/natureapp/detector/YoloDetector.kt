package tw.gis.natureapp.detector

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

class YoloDetector(
    modelPath: String,
    val labels: List<String>,
    @Volatile var threshold: Float = .25f,
) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val inputName: String
    private val inputBuffer = ByteBuffer.allocateDirect(INPUT_FLOAT_COUNT * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)

    init {
        val createdSession = OrtSession.SessionOptions().use { environment.createSession(modelPath, it) }
        try {
            val input = createdSession.inputInfo.entries.single()
            val output = createdSession.outputInfo.entries.single()
            val inputShape = (input.value.info as TensorInfo).shape
            val outputShape = (output.value.info as TensorInfo).shape
            validateModel(inputShape, outputShape, labels)
            session = createdSession
            inputName = input.key
        } catch (error: Throwable) {
            createdSession.close()
            throw error
        }
    }

    // ponytail: Bitmap preprocessing is the Phase A ceiling; use direct pixel-buffer conversion only if measured latency requires it.
    fun detect(bitmap: Bitmap): List<Detection> {
        val scaled = Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)
        try {
            scaled.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
        fillNchw(pixels, inputBuffer)

        OnnxTensor.createTensor(environment, inputBuffer, INPUT_SHAPE).use { tensor ->
            session.run(mapOf(inputName to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val output = result[0].value as Array<Array<FloatArray>>
                return YoloPostprocessor.parse(output.single(), threshold, IOU_THRESHOLD)
            }
        }
    }

    override fun close() {
        session.close()
    }

    companion object {
        private const val INPUT_SIZE = 640
        private const val INPUT_FLOAT_COUNT = 3 * INPUT_SIZE * INPUT_SIZE
        private const val IOU_THRESHOLD = .45f
        private val INPUT_SHAPE = longArrayOf(1, 3, 640, 640)

        internal fun validateModel(inputShape: LongArray, outputShape: LongArray, labels: List<String>) {
            require(inputShape.contentEquals(longArrayOf(1, 3, 640, 640)))
            require(outputShape.contentEquals(longArrayOf(1, 84, 8400)))
            require(labels.size == 80)
        }

        internal fun fillNchw(pixels: IntArray, buffer: FloatBuffer) {
            buffer.clear()
            for (shift in intArrayOf(16, 8, 0)) {
                for (pixel in pixels) buffer.put(((pixel shr shift) and 0xff) / 255f)
            }
            buffer.rewind()
        }
    }
}
