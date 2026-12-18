package nl.giejay.android.tv.immich.slider

/** Do not pop a newer destination; close the host if the dead viewer cannot be popped. */
internal fun exitDestroyedViewer(isCurrentViewer: Boolean, pop: () -> Boolean, finish: () -> Unit) {
    if (isCurrentViewer && !pop()) finish()
}
