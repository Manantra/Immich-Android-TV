package nl.giejay.android.tv.immich.security

/** The publication lock is the same monitor used by credential transactions.
 * Do not perform network reads, cancellation or player callbacks under this lock.
 */
internal class AmazonSessionGuard(
    private val publicationLock: Any,
    private val current: () -> Boolean,
) : () -> Boolean {
    override fun invoke(): Boolean = current()

    fun publishIfCurrent(publish: () -> Unit): Boolean = synchronized(publicationLock) {
        if (!current()) false else {
            publish()
            true
        }
    }
}
