package nl.giejay.android.tv.immich.api

import okhttp3.Call
import okhttp3.EventListener

/** Track calls through response-body completion, not just dispatcher execution. */
internal class SessionCallRegistry {
    private val active = mutableMapOf<Call, () -> Boolean>()

    fun listener(current: () -> Boolean): EventListener = object : EventListener() {
        override fun callStart(call: Call) {
            val cancel = synchronized(active) {
                if (isCurrent(current)) {
                    active[call] = current
                    false
                } else true
            }
            if (cancel) call.cancel()
        }

        override fun callEnd(call: Call) = forget(call)
        override fun callFailed(call: Call, ioe: java.io.IOException) = forget(call)
    }

    private fun forget(call: Call) {
        synchronized(active) { active.remove(call) }
    }

    fun cancelObsolete() {
        val obsolete = synchronized(active) {
            active.filterValues { !isCurrent(it) }.keys.toList().also { calls ->
                calls.forEach { active.remove(it) }
            }
        }
        obsolete.forEach { it.cancel() }
    }

    private fun isCurrent(current: () -> Boolean): Boolean =
        runCatching { current() }.getOrDefault(false)
}
