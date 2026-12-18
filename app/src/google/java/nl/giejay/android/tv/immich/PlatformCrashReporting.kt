package nl.giejay.android.tv.immich

import android.util.Log
import com.google.firebase.crashlytics.FirebaseCrashlytics
import nl.giejay.android.tv.immich.shared.prefs.DEBUG_MODE
import nl.giejay.android.tv.immich.shared.prefs.PreferenceManager
import timber.log.Timber

internal object PlatformCrashReporting {
    fun install() = Timber.plant(CrashReportingTree())
    fun setUserId(userId: String) = FirebaseCrashlytics.getInstance().setUserId(userId)
}

private class CrashReportingTree : Timber.Tree() {
    val instance = FirebaseCrashlytics.getInstance()

    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        if (priority == Log.VERBOSE || (priority == Log.DEBUG && !PreferenceManager.get(DEBUG_MODE))) {
            return
        }
        instance.log("$tag : $message")
        if (t != null) {
            instance.recordException(t)
        } else if (priority == Log.ERROR) {
            instance.recordException(UnknownError(message))
        }
    }
}
