package tw.gis.natureapp.detector

import kotlin.math.min
import kotlin.math.roundToInt

internal data class LetterboxGeometry(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val inputSize: Int = 640,
) {
    init {
        require(sourceWidth > 0 && sourceHeight > 0 && inputSize > 0)
    }

    val scale = min(inputSize.toFloat() / sourceWidth, inputSize.toFloat() / sourceHeight)
    val contentWidth = (sourceWidth * scale).roundToInt().coerceIn(1, inputSize)
    val contentHeight = (sourceHeight * scale).roundToInt().coerceIn(1, inputSize)
    val padLeft = (inputSize - contentWidth) / 2
    val padTop = (inputSize - contentHeight) / 2

    fun restore(detection: Detection): Detection? {
        val left = ((detection.left * inputSize - padLeft) / contentWidth).coerceIn(0f, 1f)
        val top = ((detection.top * inputSize - padTop) / contentHeight).coerceIn(0f, 1f)
        val right = ((detection.right * inputSize - padLeft) / contentWidth).coerceIn(0f, 1f)
        val bottom = ((detection.bottom * inputSize - padTop) / contentHeight).coerceIn(0f, 1f)
        if (left >= right || top >= bottom) return null
        return detection.copy(left = left, top = top, right = right, bottom = bottom)
    }
}

internal object YoloPostprocessor {
    fun parse(
        output: Array<FloatArray>,
        threshold: Float,
        iouThreshold: Float,
        geometry: LetterboxGeometry? = null,
    ): List<Detection> {
        require(output.size >= 5)
        val candidateCount = output.first().size
        val classCount = output.size - 4
        require(output.all { it.size == candidateCount })

        val detections = ArrayList<Detection>()
        for (candidate in 0 until candidateCount) {
            val x = output[0][candidate]
            val y = output[1][candidate]
            val width = output[2][candidate]
            val height = output[3][candidate]
            if (!x.isFinite() || !y.isFinite() || !width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) continue

            var classIndex = 0
            var confidence = output[4][candidate]
            for (nextClass in 1 until classCount) {
                if (output[nextClass + 4][candidate] > confidence) {
                    confidence = output[nextClass + 4][candidate]
                    classIndex = nextClass
                }
            }
            if (!confidence.isFinite() || confidence < threshold) continue

            val left = (x - width / 2f).coerceIn(0f, 1f)
            val top = (y - height / 2f).coerceIn(0f, 1f)
            val right = (x + width / 2f).coerceIn(0f, 1f)
            val bottom = (y + height / 2f).coerceIn(0f, 1f)
            if (left >= right || top >= bottom) continue
            val detection = Detection(left, top, right, bottom, classIndex, confidence)
            val restored = geometry?.restore(detection)
            if (geometry != null && restored == null) continue
            detections += restored ?: detection
        }

        val kept = ArrayList<Detection>()
        // ponytail: O(n²) NMS is fine for YOLO11n candidates above threshold; replace only if profiling proves it hot.
        for (detection in detections.sortedByDescending { it.confidence }) {
            if (kept.none { it.classIndex == detection.classIndex && iou(it, detection) >= iouThreshold }) {
                kept += detection
            }
        }
        return kept
    }

    private fun iou(a: Detection, b: Detection): Float {
        val intersectionWidth = (minOf(a.right, b.right) - maxOf(a.left, b.left)).coerceAtLeast(0f)
        val intersectionHeight = (minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)).coerceAtLeast(0f)
        val intersection = intersectionWidth * intersectionHeight
        val union = (a.right - a.left) * (a.bottom - a.top) +
            (b.right - b.left) * (b.bottom - b.top) - intersection
        return if (union > 0f) intersection / union else 0f
    }
}
