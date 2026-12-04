package dev.verdant.core.tasks

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/** One download/install shown in the task panel. */
data class TaskItem(
    val id: Long,
    val title: String,
    val detail: String = "",
    /** 0..1, or null while the size isn't known. */
    val progress: Float? = null,
    val status: Status = Status.RUNNING,
    val error: String? = null,
) {
    enum class Status { RUNNING, DONE, FAILED, CANCELLED }
    val active get() = status == Status.RUNNING
}

/** Everything long-running the launcher is doing, for the top-bar task button and panel. */
@Singleton
class TaskQueue @Inject constructor() {
    private val ids = AtomicLong()
    private val _tasks = MutableStateFlow<List<TaskItem>>(emptyList())
    val tasks: StateFlow<List<TaskItem>> = _tasks.asStateFlow()
    private val cancels = HashMap<Long, () -> Unit>()

    inner class Handle internal constructor(val id: Long) {
        fun update(detail: String, progress: Float? = null) = edit { it.copy(detail = detail, progress = progress) }
        fun done(detail: String = "") = finish { it.copy(status = TaskItem.Status.DONE, detail = detail, progress = 1f) }
        fun fail(error: String) = finish { it.copy(status = TaskItem.Status.FAILED, error = error) }
        fun cancelled() = finish { it.copy(status = TaskItem.Status.CANCELLED) }
        private fun edit(f: (TaskItem) -> TaskItem) = _tasks.update { l -> l.map { if (it.id == id) f(it) else it } }
        /** Only a running task can finish, so a late cancel can't overwrite "done". */
        private fun finish(f: (TaskItem) -> TaskItem) {
            synchronized(cancels) { cancels.remove(id) }
            edit { if (it.status == TaskItem.Status.RUNNING) f(it) else it }
        }
    }

    fun start(title: String, onCancel: (() -> Unit)? = null): Handle {
        val id = ids.incrementAndGet()
        onCancel?.let { synchronized(cancels) { cancels[id] = it } }
        _tasks.update { (it + TaskItem(id, title)).takeLast(50) }
        return Handle(id)
    }

    /** Work that outlives the screen that started it (installs, repairs). */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Runs [block] as a cancellable task. Failures are shown on the task; [block] returns the
     * text shown when it finishes.
     */
    fun run(title: String, block: suspend (Handle) -> String): Handle {
        var job: Job? = null
        val handle = start(title) { job?.cancel() }
        job = scope.launch {
            try {
                handle.done(block(handle))
            } catch (e: CancellationException) {
                handle.cancelled()
            } catch (e: Exception) {
                handle.fail(e.message ?: e.toString())
            }
        }
        // A job cancelled before it started never runs its body.
        job.invokeOnCompletion { if (it is CancellationException) handle.cancelled() }
        return handle
    }

    fun cancel(id: Long) { synchronized(cancels) { cancels.remove(id) }?.invoke() }

    fun canCancel(id: Long) = synchronized(cancels) { id in cancels }

    fun clearFinished() = _tasks.update { l -> l.filter { it.active } }
}
