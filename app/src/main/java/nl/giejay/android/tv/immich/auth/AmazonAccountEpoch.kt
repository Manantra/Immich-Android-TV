package nl.giejay.android.tv.immich.auth

/**
 * Process-local ordering of account intents. Only the newest reservation may save.
 * The lock covers the storage callback, never the network verifier.
 * The caller must route every credential mutation through this gate.
 */
internal class AmazonAccountEpoch {
    private val lock = Any()
    private var current: Any? = null

    fun reserve(): Any = synchronized(lock) { Any().also { current = it } }

    fun isCurrent(ticket: Any): Boolean = synchronized(lock) { current === ticket }

    fun commit(ticket: Any, save: () -> Boolean): Boolean = synchronized(lock) {
        if (current !== ticket) return@synchronized false
        current = null
        save()
    }

    fun invalidateAndClear(clear: () -> Boolean): Boolean = synchronized(lock) {
        current = null
        clear()
    }
}

internal object AmazonAccountOrdering {
    val epoch = AmazonAccountEpoch()
}
