package tw.gis.natureapp.detector

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertFailsWith
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectorRuntimeStateTest {
    @Test
    fun phaseAModelUrlMustMatchProject11Exactly() {
        assertEquals(
            "https://3wa.tw/myyolo/?mode=downloadONNX&project_id=11",
            PHASE_A_MODEL_URL,
        )
        validatePhaseAModelUrl(PHASE_A_MODEL_URL)
        assertFailsWith<IllegalArgumentException> {
            validatePhaseAModelUrl("https://example.test/model.onnx")
        }
    }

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

    @Test
    fun replacementBecomesStaleBetweenSchedulingAndAtomicCommit() {
        val state = DetectorConfigState()
        val first = state.begin(config(.25f))
        val worker = QueuedExecutor()
        val callbacks = QueuedExecutor()
        val old = FakeDetector()
        val next = FakeDetector()
        var current = old
        val outcomes = mutableListOf<ReplacementOutcome>()

        DetectorRuntime.replace(
            worker,
            callbacks,
            stopped = { false },
            next = next,
            current = { current },
            assign = { current = it },
            commit = { install -> state.commitIfCurrent(first.generation) { install() } },
            completion = outcomes::add,
        )
        state.begin(config(.4f))
        worker.runNext()
        callbacks.runNext()

        assertEquals(listOf(ReplacementOutcome.Stale), outcomes)
        assertEquals(old, current)
        assertEquals(1, next.closeCount)
    }

    @Test
    fun newGenerationWaitsForAtomicDetectorAssignment() {
        val state = DetectorConfigState()
        val first = state.begin(config(.25f))
        val insideCommit = CountDownLatch(1)
        val releaseCommit = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        var assigned = false
        val commit = pool.submit<Boolean> {
            state.commitIfCurrent(first.generation) {
                insideCommit.countDown()
                releaseCommit.await()
                assigned = true
            }
        }
        assertTrue(insideCommit.await(2, TimeUnit.SECONDS))
        val nextStart = pool.submit<DetectorConfigSnapshot> { state.begin(config(.4f)) }

        assertFailsWith<TimeoutException> { nextStart.get(100, TimeUnit.MILLISECONDS) }
        releaseCommit.countDown()
        assertTrue(commit.get(2, TimeUnit.SECONDS))
        nextStart.get(2, TimeUnit.SECONDS)
        pool.shutdown()
        assertTrue(assigned)
    }

    @Test
    fun installedOutcomeDoesNotEmitAfterGenerationChangesBeforeMainCallback() {
        val state = DetectorConfigState()
        val first = state.begin(config(.25f))
        val worker = QueuedExecutor()
        val callbacks = QueuedExecutor()
        var current = FakeDetector()
        var emitted = false
        var completed = false

        DetectorRuntime.replace(
            worker,
            callbacks,
            stopped = { false },
            next = FakeDetector(),
            current = { current },
            assign = { current = it },
            commit = { install -> state.commitIfCurrent(first.generation) { install() } },
        ) { outcome ->
            if (outcome is ReplacementOutcome.Installed) {
                emitted = state.commitIfCurrent(first.generation) { }
            }
            completed = true
        }
        worker.runNext()
        state.begin(config(.4f))
        callbacks.runNext()

        assertFalse(emitted)
        assertTrue(completed)
    }

    @Test
    fun replacementCallbackRunsOnceForStoppedRejectedAndThrowingCommit() {
        fun run(executor: Executor, stopped: Boolean, commit: ((() -> Unit) -> Boolean)): Pair<List<ReplacementOutcome>, FakeDetector> {
            val next = FakeDetector()
            val outcomes = mutableListOf<ReplacementOutcome>()
            DetectorRuntime.replace(
                executor,
                DirectExecutor,
                stopped = { stopped },
                next = next,
                current = { null },
                assign = { },
                commit = commit,
                completion = outcomes::add,
            )
            return outcomes to next
        }

        val stopped = run(DirectExecutor, true) { true }
        val rejected = run(Executor { throw RejectedExecutionException("rejected") }, false) { true }
        val throwing = run(DirectExecutor, false) { throw IllegalStateException("prepare failed") }

        assertEquals(listOf(ReplacementOutcome.Stopped), stopped.first)
        assertTrue(rejected.first.single() is ReplacementOutcome.Failure)
        assertTrue(throwing.first.single() is ReplacementOutcome.Failure)
        assertEquals(1, stopped.second.closeCount)
        assertEquals(1, rejected.second.closeCount)
        assertEquals(1, throwing.second.closeCount)
    }

    @Test
    fun previousCloseFailureStillReportsInstalledExactlyOnce() {
        val previous = FakeDetector(throwOnClose = true)
        val next = FakeDetector()
        var current = previous
        val outcomes = mutableListOf<ReplacementOutcome>()

        DetectorRuntime.replace(
            DirectExecutor,
            DirectExecutor,
            stopped = { false },
            next = next,
            current = { current },
            assign = { current = it },
            commit = { install -> install(); true },
            completion = outcomes::add,
        )

        val installed = outcomes.single() as ReplacementOutcome.Installed
        assertTrue(installed.cleanupError is IOException)
        assertEquals(next, current)
        assertEquals(0, next.closeCount)
        assertEquals(1, previous.closeCount)
    }

    @Test
    fun commitFailureAfterAssignmentKeepsInstalledDetectorOwned() {
        val previous = FakeDetector()
        val next = FakeDetector()
        var current = previous
        val outcomes = mutableListOf<ReplacementOutcome>()

        DetectorRuntime.replace(
            DirectExecutor,
            DirectExecutor,
            stopped = { false },
            next = next,
            current = { current },
            assign = { current = it },
            commit = { install ->
                install()
                throw IllegalStateException("commit failed after assignment")
            },
            completion = outcomes::add,
        )

        val installed = outcomes.single() as ReplacementOutcome.Installed
        assertTrue(installed.cleanupError is IllegalStateException)
        assertEquals(next, current)
        assertEquals(0, next.closeCount)
        assertEquals(1, previous.closeCount)
    }

    @Test
    fun thresholdUpdateCompletesOnceOnStopAndSubmissionRejection() {
        fun run(executor: Executor, stopped: Boolean): List<UpdateOutcome> {
            val outcomes = mutableListOf<UpdateOutcome>()
            DetectorRuntime.update(
                executor,
                DirectExecutor,
                stopped = { stopped },
                update = {},
                commit = { update -> update(); true },
                completion = outcomes::add,
            )
            return outcomes
        }

        assertEquals(listOf(UpdateOutcome.Stopped), run(DirectExecutor, true))
        assertTrue(run(Executor { throw RejectedExecutionException("rejected") }, false).single() is UpdateOutcome.Failure)
    }

    @Test
    fun thresholdUpdateDoesNotMutateNewGeneration() {
        val state = DetectorConfigState()
        val first = state.begin(config(.25f))
        val worker = QueuedExecutor()
        val outcomes = mutableListOf<UpdateOutcome>()
        var updated = false
        DetectorRuntime.update(
            worker,
            DirectExecutor,
            stopped = { false },
            update = { updated = true },
            commit = { update -> state.commitIfCurrent(first.generation) { update() } },
            completion = outcomes::add,
        )

        state.begin(config(.4f))
        worker.runNext()

        assertFalse(updated)
        assertEquals(listOf(UpdateOutcome.Stale), outcomes)
    }

    @Test
    fun downloadFlagResetsWhenCompletionThrows() {
        val running = java.util.concurrent.atomic.AtomicBoolean(true)

        assertFailsWith<IllegalStateException> {
            completeDownload(running) { throw IllegalStateException("callback failed") }
        }

        assertFalse(running.get())
    }

    private fun config(threshold: Float) = DetectorStartConfig(
        modelUrl = "https://example.test/model.onnx",
        modelFilename = "project_11_onnx.onnx",
        labels = List(80) { "class-$it" },
        threshold = threshold,
    )

    private class FakeDetector(private val throwOnClose: Boolean = false) : AutoCloseable {
        var closeCount = 0
        override fun close() {
            closeCount += 1
            if (throwOnClose) throw IOException("close failed")
        }
    }

    private class QueuedExecutor : Executor {
        private val tasks = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) { tasks += command }
        fun runNext() = tasks.removeFirst().run()
    }

    private object DirectExecutor : Executor {
        override fun execute(command: Runnable) = command.run()
    }
}
