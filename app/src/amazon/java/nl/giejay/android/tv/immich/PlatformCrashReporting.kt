package nl.giejay.android.tv.immich

/** The Amazon distribution deliberately has no remote crash-reporting service. */
internal object PlatformCrashReporting {
    fun install() = Unit

    @Suppress("UNUSED_PARAMETER")
    fun setUserId(userId: String) = Unit
}
