package tw.gis.natureapp.detector

import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlin.test.assertFailsWith
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelStoreTest {
    @Test(expected = IOException::class)
    fun rejectsWrongLength() {
        ModelStore.validateLength(10_788_809, 10_000_000)
    }

    @Test
    fun keepsFinalModelWhenPartValidationFails() {
        val directory = createTempDirectory("nature-yolo-test").toFile()
        val final = directory.resolve("model.onnx").apply { writeText("working") }

        val error = assertFailsWith<IOException> {
            ModelStore.replaceAtomically(final) { part ->
                part.writeText("broken")
                throw IOException("invalid model")
            }
        }

        assertEquals("invalid model", error.message)
        assertEquals("working", final.readText())
        assertTrue(!directory.resolve("model.onnx.part").exists())
        directory.deleteRecursively()
    }

    @Test
    fun rejectsDotPathSegmentsAsModelFilenames() {
        assertFailsWith<IOException> { ModelStore.validateFilename(".") }
        assertFailsWith<IOException> { ModelStore.validateFilename("..") }
    }

    @Test
    fun rotatesArgbPixelsWithoutAssumingCameraOrientation() {
        val source = intArrayOf(1, 2, 3, 4, 5, 6)

        assertArrayEquals(intArrayOf(4, 1, 5, 2, 6, 3), FramePixels.rotate(source, 3, 2, 90).pixels)
        assertArrayEquals(intArrayOf(6, 5, 4, 3, 2, 1), FramePixels.rotate(source, 3, 2, 180).pixels)
        assertArrayEquals(intArrayOf(3, 6, 2, 5, 1, 4), FramePixels.rotate(source, 3, 2, 270).pixels)
    }

    @Test
    fun mapsNormalizedDetectionToCenterCropPreview() {
        val mapped = OverlayMapping.map(
            left = .25f,
            top = .25f,
            right = .75f,
            bottom = .75f,
            sourceWidth = 640,
            sourceHeight = 640,
            previewWidth = 1080,
            previewHeight = 1920,
        )

        assertEquals(60f, mapped.left, .001f)
        assertEquals(480f, mapped.top, .001f)
        assertEquals(1020f, mapped.right, .001f)
        assertEquals(1440f, mapped.bottom, .001f)
    }

    @Test
    fun cropsNonFullImageBeforeRotation() {
        val source = FramePixels(IntArray(12) { it + 1 }, width = 4, height = 3)
        val cropped = source.crop(left = 1, top = 1, right = 4, bottom = 3)

        assertEquals(3, cropped.width)
        assertEquals(2, cropped.height)
        assertArrayEquals(intArrayOf(6, 7, 8, 10, 11, 12), cropped.pixels)
        val rotated = FramePixels.rotate(cropped.pixels, cropped.width, cropped.height, 90)
        assertArrayEquals(intArrayOf(10, 6, 11, 7, 12, 8), rotated.pixels)

        val mapped = OverlayMapping.map(.25f, .25f, .75f, .75f, rotated.width, rotated.height, 1080, 1920)
        assertEquals(220f, mapped.left, .001f)
        assertEquals(480f, mapped.top, .001f)
        assertEquals(860f, mapped.right, .001f)
        assertEquals(1440f, mapped.bottom, .001f)
    }
}
