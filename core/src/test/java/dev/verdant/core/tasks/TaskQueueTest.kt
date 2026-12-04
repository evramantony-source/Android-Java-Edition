package dev.verdant.core.tasks

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskQueueTest {
    private suspend fun TaskQueue.await(id: Long, status: TaskItem.Status) = withTimeout(5000) { tasks.first { l -> l.any { it.id == id && it.status == status } } }

    @Test fun runReportsSuccess() = runBlocking {
        val q = TaskQueue()
        val h = q.run("Install") { it.update("half", 0.5f); "Done!" }
        val item = q.await(h.id, TaskItem.Status.DONE).single()
        assertEquals("Done!", item.detail)
        assertEquals(1f, item.progress)
    }

    @Test fun runReportsFailure() = runBlocking {
        val q = TaskQueue()
        val h = q.run("Install") { error("disk full") }
        assertEquals("disk full", q.await(h.id, TaskItem.Status.FAILED).single().error)
    }

    @Test fun cancelStopsWork() = runBlocking {
        val q = TaskQueue()
        val never = CompletableDeferred<String>()
        val h = q.run("Long") { never.await() }
        assertTrue(q.canCancel(h.id))
        q.cancel(h.id)
        q.await(h.id, TaskItem.Status.CANCELLED)
        q.clearFinished()
        assertEquals(0, q.tasks.value.size)
    }
}
