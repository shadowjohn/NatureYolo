package tw.gis.natureapp.detector

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YoloPostprocessorTest {
    @Test
    fun keepsHighestOverlappingBox() {
        val output = arrayOf(
            floatArrayOf(.50f, .51f), floatArrayOf(.50f, .51f),
            floatArrayOf(.40f, .40f), floatArrayOf(.40f, .40f),
            floatArrayOf(.90f, .70f), floatArrayOf(.10f, .20f),
        )

        val result = YoloPostprocessor.parse(output, threshold = .25f, iouThreshold = .45f)

        assertEquals(1, result.size)
        assertEquals(.90f, result.single().confidence, .001f)
    }

    @Test
    fun rejectsConfidenceBelowThresholdButKeepsBoundary() {
        val output = arrayOf(
            floatArrayOf(160f, 480f), floatArrayOf(160f, 480f),
            floatArrayOf(64f, 64f), floatArrayOf(64f, 64f),
            floatArrayOf(.249f, .25f),
        )

        val result = YoloPostprocessor.parse(output, threshold = .25f, iouThreshold = .45f)

        assertEquals(1, result.size)
        assertEquals(.25f, result.single().confidence, .001f)
        assertEquals(.70f, result.single().left, .001f)
        assertEquals(.80f, result.single().right, .001f)
    }

    @Test
    fun doesNotSuppressOverlappingBoxesFromDifferentClasses() {
        val output = arrayOf(
            floatArrayOf(320f, 320f), floatArrayOf(320f, 320f),
            floatArrayOf(256f, 256f), floatArrayOf(256f, 256f),
            floatArrayOf(.90f, .10f), floatArrayOf(.10f, .80f),
        )

        val result = YoloPostprocessor.parse(output, threshold = .25f, iouThreshold = .45f)

        assertEquals(2, result.size)
        assertEquals(listOf(0, 1), result.map { it.classIndex })
    }

    @Test
    fun rejectsNonFiniteAndDegenerateBoxes() {
        val output = arrayOf(
            floatArrayOf(Float.NaN, 320f, 320f, 320f),
            floatArrayOf(320f, Float.POSITIVE_INFINITY, 320f, 320f),
            floatArrayOf(64f, 64f, 0f, -1f),
            floatArrayOf(64f, 64f, 64f, 64f),
            floatArrayOf(.90f, .90f, .90f, .90f),
        )

        val result = YoloPostprocessor.parse(output, threshold = .25f, iouThreshold = .45f)

        assertTrue(result.isEmpty())
    }
}
