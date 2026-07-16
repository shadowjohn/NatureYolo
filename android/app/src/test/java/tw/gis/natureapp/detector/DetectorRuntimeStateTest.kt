package tw.gis.natureapp.detector

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectorRuntimeStateTest {
    @Test
    fun pendingInstallUsesLatestThreshold() {
        val state = DetectorConfigState()
        val first = state.begin(config(.25f))
        val waiting = CountDownLatch(1)
        val release = CountDownLatch(1)
        val installedThreshold = AtomicReference<Float?>()
        val executor = Executors.newSingleThreadExecutor()
        executor.execute {
            waiting.countDown()
            release.await()
            installedThreshold.set(state.current(first.generation)?.threshold)
        }

        assertTrue(waiting.await(2, TimeUnit.SECONDS))
        state.setThreshold(.7f)
        release.countDown()
        executor.shutdown()
        assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS))
        assertEquals(.7f, installedThreshold.get())

    }

    @Test
    fun oldPendingCompletionCannotReadNewStartConfig() {
        val state = DetectorConfigState()
        val first = state.begin(config(.25f))
        val waiting = CountDownLatch(1)
        val release = CountDownLatch(1)
        val completedConfig = AtomicReference<DetectorStartConfig?>()
        val executor = Executors.newSingleThreadExecutor()
        executor.execute {
            waiting.countDown()
            release.await()
            completedConfig.set(state.current(first.generation))
        }

        assertTrue(waiting.await(2, TimeUnit.SECONDS))
        val second = state.begin(config(.4f))
        release.countDown()
        executor.shutdown()
        assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS))

        assertNull(completedConfig.get())
        assertEquals(.4f, state.current(second.generation)?.threshold)
    }

    @Test
    fun inferenceFailureReportsOnceUntilReset() {
        val state = InferenceFailureGate()

        assertTrue(state.failOnce())
        assertFalse(state.failOnce())
        assertTrue(state.failed)
        state.reset()
        assertFalse(state.failed)
        assertTrue(state.failOnce())
    }

    private fun config(threshold: Float) = DetectorStartConfig(
        modelUrl = "https://example.test/model.onnx",
        modelFilename = "project_11_onnx.onnx",
        labels = List(80) { "class-$it" },
        threshold = threshold,
    )
}
