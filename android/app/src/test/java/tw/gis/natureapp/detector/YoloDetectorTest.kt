package tw.gis.natureapp.detector

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class YoloDetectorTest {
    private val inputShape = longArrayOf(1, 3, 640, 640)
    private val outputShape = longArrayOf(1, 84, 8400)
    private val labels = List(80) { "class-$it" }

    @Test
    fun rejectsUnexpectedInputShape() {
        assertThrows(IllegalArgumentException::class.java) {
            YoloDetector.validateModel(longArrayOf(1, 3, 320, 320), outputShape, labels)
        }
    }

    @Test
    fun rejectsUnexpectedOutputShape() {
        assertThrows(IllegalArgumentException::class.java) {
            YoloDetector.validateModel(inputShape, longArrayOf(1, 85, 8400), labels)
        }
    }

    @Test
    fun rejectsUnexpectedLabelCount() {
        assertThrows(IllegalArgumentException::class.java) {
            YoloDetector.validateModel(inputShape, outputShape, labels.dropLast(1))
        }
    }

    @Test
    fun writesRgbPixelsInNchwOrder() {
        val buffer = ByteBuffer.allocateDirect(2 * 3 * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()

        YoloDetector.fillNchw(intArrayOf(0xffff0000.toInt(), 0xff00ff00.toInt()), buffer)

        val actual = FloatArray(6)
        buffer.get(actual)
        assertArrayEquals(floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f), actual, .001f)
    }
}
