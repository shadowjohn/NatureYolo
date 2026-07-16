package tw.gis.natureapp.detector

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import kotlin.math.max
import kotlin.math.roundToInt

internal object OverlayMapping {
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float)

    fun map(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        sourceWidth: Int,
        sourceHeight: Int,
        previewWidth: Int,
        previewHeight: Int,
    ): Box {
        val scale = max(previewWidth.toFloat() / sourceWidth, previewHeight.toFloat() / sourceHeight)
        val offsetX = (previewWidth - sourceWidth * scale) / 2f
        val offsetY = (previewHeight - sourceHeight * scale) / 2f
        return Box(
            offsetX + left * sourceWidth * scale,
            offsetY + top * sourceHeight * scale,
            offsetX + right * sourceWidth * scale,
            offsetY + bottom * sourceHeight * scale,
        )
    }
}

class DetectorOverlayView(context: Context) : View(context) {
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.RED
        strokeWidth = 4f * resources.displayMetrics.density
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 16f * resources.displayMetrics.density * resources.configuration.fontScale
        style = Paint.Style.FILL
    }
    private val labelBackground = Paint().apply { color = Color.argb(210, 180, 0, 0) }
    private data class Frame(val detections: List<Detection>, val labels: List<String>, val width: Int, val height: Int)
    @Volatile private var frame = Frame(emptyList(), emptyList(), 640, 640)

    fun show(latest: List<Detection>, names: List<String>, sourceWidth: Int, sourceHeight: Int) {
        frame = Frame(latest.toList(), names.toList(), sourceWidth, sourceHeight)
        postInvalidateOnAnimation()
    }

    fun clear() {
        frame = Frame(emptyList(), emptyList(), 640, 640)
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val latest = frame
        for (detection in latest.detections) {
            val box = OverlayMapping.map(
                detection.left,
                detection.top,
                detection.right,
                detection.bottom,
                latest.width,
                latest.height,
                width,
                height,
            )
            canvas.drawRect(box.left, box.top, box.right, box.bottom, boxPaint)
            val name = latest.labels.getOrNull(detection.classIndex) ?: "類別 ${detection.classIndex}"
            val text = "$name ${(detection.confidence * 100).roundToInt()}%"
            val textWidth = textPaint.measureText(text)
            val baseline = max(box.top, textPaint.textSize) + textPaint.textSize
            canvas.drawRect(box.left, baseline - textPaint.textSize * 1.25f, box.left + textWidth + 12f, baseline + 6f, labelBackground)
            canvas.drawText(text, box.left + 6f, baseline, textPaint)
        }
    }
}
