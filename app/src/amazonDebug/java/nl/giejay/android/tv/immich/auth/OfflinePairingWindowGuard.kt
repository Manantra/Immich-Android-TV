package nl.giejay.android.tv.immich.auth

import android.view.Window
import android.view.WindowManager

/** Own only the flag we add. Keep the whole pairing view protected until teardown. */
internal class OfflinePairingWindowGuard(private val window: Window) {
    private val flag = WindowManager.LayoutParams.FLAG_SECURE
    private val added = window.attributes.flags and flag == 0
    private var closed = false
    init {
        if (added) window.addFlags(flag)
        check(window.attributes.flags and flag != 0)
    }
    fun close() {
        if (closed) return
        closed = true
        if (added) window.clearFlags(flag)
    }
}
