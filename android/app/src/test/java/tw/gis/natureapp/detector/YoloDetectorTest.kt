package tw.gis.natureapp.detector

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun landscapeLetterboxRemovesVerticalPadding() {
        val geometry = LetterboxGeometry(640, 480)
        val output = arrayOf(
            floatArrayOf(.5f), floatArrayOf(.5f), floatArrayOf(.5f), floatArrayOf(.375f),
            floatArrayOf(.9f),
        )

        val detection = YoloPostprocessor.parse(output, .25f, .45f, geometry).single()

        assertEquals(640, geometry.contentWidth)
        assertEquals(480, geometry.contentHeight)
        assertEquals(80, geometry.padTop)
        assertEquals(.25f, detection.left, .001f)
        assertEquals(.25f, detection.top, .001f)
        assertEquals(.75f, detection.right, .001f)
        assertEquals(.75f, detection.bottom, .001f)
    }

    @Test
    fun portraitLetterboxRemovesHorizontalPadding() {
        val geometry = LetterboxGeometry(480, 640)
        val output = arrayOf(
            floatArrayOf(.5f), floatArrayOf(.5f), floatArrayOf(.375f), floatArrayOf(.5f),
            floatArrayOf(.9f),
        )

        val detection = YoloPostprocessor.parse(output, .25f, .45f, geometry).single()

        assertEquals(480, geometry.contentWidth)
        assertEquals(640, geometry.contentHeight)
        assertEquals(80, geometry.padLeft)
        assertEquals(.25f, detection.left, .001f)
        assertEquals(.25f, detection.top, .001f)
        assertEquals(.75f, detection.right, .001f)
        assertEquals(.75f, detection.bottom, .001f)
    }

    @Test
    fun letterboxClampsPartialPaddingAndDropsPaddingOnlyBoxes() {
        val geometry = LetterboxGeometry(480, 640)
        val output = arrayOf(
            floatArrayOf(.125f, .05f), floatArrayOf(.5f, .5f),
            floatArrayOf(.15f, .05f), floatArrayOf(.5f, .2f),
            floatArrayOf(.9f, .8f),
        )

        val detections = YoloPostprocessor.parse(output, .25f, .45f, geometry)

        assertEquals(1, detections.size)
        assertEquals(0f, detections.single().left, .001f)
        assertTrue(detections.single().right > 0f)
    }
}
