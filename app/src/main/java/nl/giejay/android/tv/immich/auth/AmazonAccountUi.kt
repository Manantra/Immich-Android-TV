package nl.giejay.android.tv.immich.auth

import android.app.Activity
import androidx.fragment.app.Fragment
import nl.giejay.android.tv.immich.R
import nl.giejay.android.tv.immich.security.AmazonRecoveryStatus
import android.content.Intent
import nl.giejay.android.tv.immich.MainActivity
import nl.giejay.android.tv.immich.api.AmazonLoginVerifier
import nl.giejay.android.tv.immich.shared.prefs.PreferenceManager
import nl.giejay.android.tv.immich.shared.refreshAmazonImageLoader

internal fun amazonAccountTransition() = AmazonAccountTransition(
    verify = AmazonLoginVerifier()::verify,
    save = PreferenceManager::saveAmazonCredentials,
    clear = PreferenceManager::clearAmazonCredentials,
    epoch = AmazonAccountOrdering.epoch,
)

internal fun restartAmazonAccountUi(activity: Activity) {
    refreshAmazonImageLoader(activity)
    activity.startActivity(Intent(activity, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
    })
}

internal fun Fragment.amazonSignInGuidance(): String = getString(when (PreferenceManager.amazonRecoveryStatus) {
    AmazonRecoveryStatus.NONE -> R.string.amazon_manual_sign_in
    AmazonRecoveryStatus.REAUTH_REQUIRED -> R.string.amazon_reauth_required
    AmazonRecoveryStatus.STORAGE_FAILED -> R.string.amazon_reauth_storage_failed
})
