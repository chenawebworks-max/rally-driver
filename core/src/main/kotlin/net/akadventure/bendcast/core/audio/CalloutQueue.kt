package net.akadventure.bendcast.core.audio

import net.akadventure.bendcast.core.model.SpokenCallout

class CalloutQueue {
    private val queue = ArrayDeque<SpokenCallout>()
    private var speaking: SpokenCallout? = null

    fun enqueue(callouts: List<SpokenCallout>) {
        for (callout in callouts) {
            if (queue.any { it.id == callout.id } || speaking?.id == callout.id) continue
            queue.addLast(callout)
        }
    }

    fun dropStale(remainingDistance: (SpokenCallout) -> Double?) {
        queue.removeAll { callout ->
            val left = remainingDistance(callout) ?: return@removeAll false
            left < -callout.staleAfterM
        }
        val current = speaking
        if (current != null) {
            val left = remainingDistance(current)
            if (left != null && left < -current.staleAfterM) {
                speaking = null
            }
        }
    }

    fun poll(): SpokenCallout? {
        if (speaking != null) return null
        val next = queue.removeFirstOrNull() ?: return null
        speaking = next
        return next
    }

    fun finished() {
        speaking = null
    }

    fun clear() {
        queue.clear()
        speaking = null
    }

    fun peekSpeaking(): SpokenCallout? = speaking

    fun size(): Int = queue.size + if (speaking != null) 1 else 0
}
