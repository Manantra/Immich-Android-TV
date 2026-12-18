package nl.giejay.android.tv.immich.settings

import android.app.AlertDialog
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.R
import nl.giejay.android.tv.immich.auth.AccountTransitionResult
import nl.giejay.android.tv.immich.auth.amazonAccountTransition
import nl.giejay.android.tv.immich.auth.restartAmazonAccountUi
import androidx.navigation.NavController
import nl.giejay.android.tv.immich.album.AlbumFragmentDirections
import nl.giejay.android.tv.immich.album.SelectionType
import nl.giejay.android.tv.immich.home.HomeFragmentDirections
import nl.giejay.android.tv.immich.people.PeopleFragmentDirections
import nl.giejay.android.tv.immich.shared.prefs.CHANNEL_ALBUMS
import nl.giejay.android.tv.immich.shared.prefs.EXCLUDE_ASSETS_IN_ALBUM
import nl.giejay.android.tv.immich.shared.prefs.Pref
import nl.giejay.android.tv.immich.shared.prefs.SCREENSAVER_ALBUMS
import nl.giejay.android.tv.immich.shared.prefs.SCREENSAVER_PEOPLE

/** Opens what lives outside the settings hub: other screens and the prefs' own click actions. */
class SettingsHubNavigator(
    private val context: FragmentActivity,
    private val navController: NavController,
) {
    fun launch(category: SettingsCategory) {
        when (category) {
            SettingsCategory.SERVER -> navController.navigate(HomeFragmentDirections.actionGlobalSignInFragment())
            SettingsCategory.OVERLAY -> navController.navigate(
                HomeFragmentDirections.actionGlobalOverlayEditor(),
            )
            SettingsCategory.DONATE -> if (!BuildConfig.AMAZON_BUILD) navController.navigate(HomeFragmentDirections.actionHomeToDonate()) else Unit
            SettingsCategory.LEGAL -> if (BuildConfig.AMAZON_BUILD) nl.giejay.android.tv.immich.legal.AmazonLegalDialog.show(context) else Unit
            SettingsCategory.SIGN_OUT -> if (BuildConfig.AMAZON_BUILD) confirmSignOut() else Unit
            else -> Unit
        }
    }

    private fun confirmSignOut() {
        val activity = context
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.sign_out)
            .setMessage(R.string.amazon_sign_out_confirmation)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.sign_out, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                dialog.setCancelable(false)
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = false
                activity.lifecycleScope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) { amazonAccountTransition().signOut() }
                        if (result == AccountTransitionResult.Changed) restartAmazonAccountUi(activity)
                        else Toast.makeText(activity, R.string.amazon_sign_out_failed, Toast.LENGTH_LONG).show()
                    } finally {
                        dialog.dismiss()
                    }
                }
            }
        }
        dialog.show()
    }

    fun runPrefAction(pref: Pref<*, *, *>?) {
        when (pref) {
            SCREENSAVER_ALBUMS -> openAlbumPicker(SelectionType.SET_SCREENSAVER)
            CHANNEL_ALBUMS -> openAlbumPicker(SelectionType.SET_CHANNEL_ALBUMS)
            EXCLUDE_ASSETS_IN_ALBUM -> openAlbumPicker(SelectionType.EXCLUDED_ALBUMS)
            SCREENSAVER_PEOPLE -> navController.navigate(
                PeopleFragmentDirections.actionGlobalPeopleFragment(
                    selectionMode = true,
                    selectionType = SelectionType.SET_SCREENSAVER.name,
                ),
            )
            else -> pref?.onClick(context, navController)
        }
    }

    private fun openAlbumPicker(selectionType: SelectionType) {
        navController.navigate(
            AlbumFragmentDirections.actionGlobalAlbumFragment(
                selectionMode = true,
                selectionType = selectionType.name,
            ),
        )
    }
}
