package tw.gis.natureapp.detector

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YoloPostprocessorTest {
    @Test
    fun mapsNormalizedModelOutputWithoutScalingItAgain() {
        val output = arrayOf(
            floatArrayOf(.49956313f), floatArrayOf(.35524064f),
            floatArrayOf(.99660760f), floatArrayOf(.72931039f),
            floatArrayOf(.49976134f),
        )

        val result = YoloPostprocessor.parse(output, threshold = .25f, iouThreshold = .45f)

        assertEquals(1, result.size)
        assertEquals(.001259f, result.single().left, .000001f)
        assertEquals(0f, result.single().top, .000001f)
        assertEquals(.997867f, result.single().right, .000001f)
        assertEquals(.719896f, result.single().bottom, .000001f)
    }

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
            floatArrayOf(.25f, .75f), floatArrayOf(.25f, .75f),
            floatArrayOf(.10f, .10f), floatArrayOf(.10f, .10f),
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
            floatArrayOf(.50f, .50f), floatArrayOf(.50f, .50f),
            floatArrayOf(.40f, .40f), floatArrayOf(.40f, .40f),
            floatArrayOf(.90f, .10f), floatArrayOf(.10f, .80f),
        )

        val result = YoloPostprocessor.parse(output, threshold = .25f, iouThreshold = .45f)

        assertEquals(2, result.size)
        assertEquals(listOf(0, 1), result.map { it.classIndex })
    }

    @Test
    fun rejectsNonFiniteAndDegenerateBoxes() {
        val output = arrayOf(
            floatArrayOf(Float.NaN, .50f, .50f, .50f),
            floatArrayOf(.50f, Float.POSITIVE_INFINITY, .50f, .50f),
            floatArrayOf(.10f, .10f, 0f, -.10f),
            floatArrayOf(.10f, .10f, .10f, .10f),
            floatArrayOf(.90f, .90f, .90f, .90f),
        )

        val result = YoloPostprocessor.parse(output, threshold = .25f, iouThreshold = .45f)

        assertTrue(result.isEmpty())
    }
}
