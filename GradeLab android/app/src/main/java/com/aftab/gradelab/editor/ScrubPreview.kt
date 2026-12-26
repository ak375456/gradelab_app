package com.aftab.gradelab.editor

/**
 * One seek at a time. CompositionPlayer flushes its video graph on each seek,
 * even when a sequence decoder would otherwise discard the request.
 * All calls and scheduled work run on the player's application thread.
 */
internal class ScrubPreview(
    private val durationMs: Long,
    private val fps: Double?,
    private val schedule: (Runnable, Long) -> Unit,
    private val cancel: (Runnable) -> Unit,
    private val seek: (Long) -> Unit,
) {
    private var pending: Long? = null
    private var posted = false
    private var waiting = false
    private var lastPosition: Long? = null
    private val timeout = Runnable { frameRendered() }
    private val dispatch = Runnable {
        posted = false
        val target = pending ?: return@Runnable
        pending = null
        val previous = lastPosition
        if (previous == target || (previous != null && fps != null &&
                timelineFrameAt(previous, fps) == timelineFrameAt(target, fps))) return@Runnable
        lastPosition = target
        waiting = true
        // Gaps, end of stream and no-op seeks may not produce a frame callback.
        schedule(timeout, 300L)
        seek(target)
    }

    fun request(positionMs: Long) {
        pending = positionMs.coerceIn(0L, (durationMs - 1).coerceAtLeast(0L))
        postIfReady()
    }

    fun frameRendered() {
        if (!waiting) return
        cancel(timeout)
        waiting = false
        postIfReady()
    }

    private fun postIfReady() {
        if (posted || waiting || pending == null) return
        // Leave the current input/listener callback before asking Media3 to seek.
        posted = true
        schedule(dispatch, 0L)
    }

    fun discardPending() {
        if (posted) cancel(dispatch)
        pending = null
        posted = false
    }

    fun stop() {
        discardPending()
        cancel(timeout)
        waiting = false
        lastPosition = null
    }
}
