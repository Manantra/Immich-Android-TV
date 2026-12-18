package nl.giejay.android.tv.immich.auth

import nl.giejay.android.tv.immich.BuildConfig
import android.app.AlertDialog
import android.view.View
import androidx.activity.OnBackPressedCallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.giejay.android.tv.immich.api.LoginVerification
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.InputType
import android.widget.Toast
import androidx.leanback.app.GuidedStepSupportFragment
import androidx.leanback.widget.GuidanceStylist
import androidx.leanback.widget.GuidedAction
import androidx.leanback.widget.GuidedActionEditText
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavOptions
import androidx.navigation.fragment.findNavController
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import nl.giejay.android.tv.immich.R
import nl.giejay.android.tv.immich.shared.guidedstep.GuidedStepUtil.addAction
import nl.giejay.android.tv.immich.shared.guidedstep.GuidedStepUtil.addCheckedAction
import nl.giejay.android.tv.immich.shared.guidedstep.GuidedStepUtil.addEditableAction
import nl.giejay.android.tv.immich.shared.prefs.API_KEY
import nl.giejay.android.tv.immich.shared.prefs.DEBUG_MODE
import nl.giejay.android.tv.immich.shared.prefs.DISABLE_SSL_VERIFICATION
import nl.giejay.android.tv.immich.shared.prefs.HOST_NAME
import nl.giejay.android.tv.immich.shared.prefs.PreferenceManager
import nl.giejay.android.tv.immich.shared.prefs.SCREENSAVER_ALBUMS
import nl.giejay.android.tv.immich.shared.prefs.SCREENSAVER_PEOPLE
import nl.giejay.android.tv.immich.shared.prefs.normalizeHostName
import timber.log.Timber
import kotlin.collections.emptySet


data class AuthSettings(val hostName: String, val apiKey: String) {
    fun isValid(): Boolean {
        return PreferenceManager.isValid(hostName, apiKey)
    }
}

class AuthFragmentStep2 : GuidedStepSupportFragment() {
    private val ACTION_NAME = 0L
    private val ACTION_API_KEY = 1L
    private val ACTION_CHECK_CERTS = 2L
    private val ACTION_DEBUG_MODE = 3L
    private val ACTION_CONTINUE = 4L
    private val ACTION_LEGAL = 5L
    private var verificationDialog: AlertDialog? = null
    private val blockBackWhileSaving = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = Unit
    }
    private val pinger = ServerPinger()
    private var serverCheck: Job? = null

    override fun onCreateGuidance(savedInstanceState: Bundle?): GuidanceStylist.Guidance {
        val icon: Drawable = requireContext().getDrawable(R.drawable.icon)!!
        return GuidanceStylist.Guidance(
            getString(R.string.app_name),
            if (BuildConfig.AMAZON_BUILD) amazonSignInGuidance() else getString(R.string.login_immich_description),
            "",
            icon
        )
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (BuildConfig.AMAZON_BUILD) {
            requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, blockBackWhileSaving)
        }
    }

    override fun onCreateActions(actions: MutableList<GuidedAction>, savedInstanceState: Bundle?) {
        addEditableAction(
            actions,
            ACTION_NAME,
            getString(R.string.server_url_hint),
            if (BuildConfig.AMAZON_BUILD && !PreferenceManager.isLoggedId()) "" else PreferenceManager.hostName,
            InputType.TYPE_CLASS_TEXT
        )
        if (BuildConfig.AMAZON_BUILD) {
            val passwordType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            actions.add(
                GuidedAction.Builder(requireContext())
                    .id(ACTION_API_KEY)
                    .title(getString(R.string.api_key_text))
                    .description("")
                    .descriptionEditable(true)
                    .descriptionInputType(passwordType)
                    .descriptionEditInputType(passwordType)
                    .autoSaveRestoreEnabled(false)
                    .build()
            )
        } else {
            addEditableAction(
                actions, ACTION_API_KEY, getString(R.string.api_key_text),
                PreferenceManager.get(API_KEY), InputType.TYPE_CLASS_TEXT
            )
        }
        if (!BuildConfig.AMAZON_BUILD) {
            addCheckedAction(
                actions,
                ACTION_CHECK_CERTS,
                getString(R.string.disable_ssl_verification),
                getString(R.string.disable_ssl_verification_desc),
                PreferenceManager.get(DISABLE_SSL_VERIFICATION)
            )
            addCheckedAction(
                actions,
                ACTION_DEBUG_MODE,
                getString(R.string.debug_mode),
                getString(R.string.debug_mode_desc),
                PreferenceManager.get(DEBUG_MODE)
            )
        }
    }

    override fun onCreateButtonActions(
        actions: MutableList<GuidedAction>,
        savedInstanceState: Bundle?
    ) {
        super.onCreateButtonActions(actions, savedInstanceState)
        addAction(actions, ACTION_CONTINUE, getString(R.string.submit), "")
        if (BuildConfig.AMAZON_BUILD) addAction(actions, ACTION_LEGAL, getString(R.string.amazon_legal_title), "")
    }

    override fun onGuidedActionClicked(action: GuidedAction) {
        super.onGuidedActionClicked(action)
        if (serverCheck?.isActive == true) return
        if (BuildConfig.AMAZON_BUILD && action.id == ACTION_LEGAL) {
            nl.giejay.android.tv.immich.legal.AmazonLegalDialog.show(requireActivity())
            return
        }
        if (action.id != ACTION_CONTINUE) return
        val entry = AuthSettings(getState(ACTION_NAME), getState(ACTION_API_KEY))
        if (BuildConfig.AMAZON_BUILD) {
            val error = amazonSignInInputError(entry.hostName, entry.apiKey)
            if (error != null) {
                showMessage(getString(error))
            } else if (nl.giejay.android.tv.immich.api.ImmichHttpsPolicy.validatedServer(entry.hostName)?.scheme == "http") {
                AlertDialog.Builder(requireActivity())
                    .setTitle(R.string.amazon_http_warning_title)
                    .setMessage(R.string.amazon_http_warning)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.amazon_http_continue) { _, _ -> checkAmazonAccount(entry) }
                    .show()
            } else checkAmazonAccount(entry)
            return
        }
        if (!BuildConfig.AMAZON_BUILD) Timber.i("Sign-in input valid: ${entry.isValid()}")
        if (action.id == ACTION_CONTINUE) {
            if (entry.isValid()) {
                checkServerThenSignIn(entry)
            } else if (entry.hostName.isEmpty()) {
                Toast.makeText(activity, getString(R.string.enter_server_url), Toast.LENGTH_SHORT)
                    .show()
            } else if (entry.apiKey.isEmpty()) {
                Toast.makeText(
                    activity,
                    getString(R.string.enter_api_key),
                    Toast.LENGTH_LONG
                ).show()
            } else {
                Toast.makeText(activity, getString(R.string.enter_valid_server_url), Toast.LENGTH_SHORT)
                    .show()
            }
        }
    }

    private fun checkAmazonAccount(entry: AuthSettings) {
        if (serverCheck?.isActive == true) return
        blockBackWhileSaving.isEnabled = true
        verificationDialog = AlertDialog.Builder(requireActivity())
            .setMessage(R.string.amazon_login_checking)
            .setCancelable(false)
            .show()
        serverCheck = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    amazonAccountTransition().signIn(entry.hostName, entry.apiKey)
                }
                when (result) {
                    AccountTransitionResult.Changed -> restartAmazonAccountUi(requireActivity())
                    AccountTransitionResult.StorageFailed -> showMessage(getString(R.string.secure_storage_failed))
                    is AccountTransitionResult.Rejected -> showMessage(getString(loginErrorMessage(result.reason)))
                }
            } finally {
                verificationDialog?.dismiss()
                verificationDialog = null
                blockBackWhileSaving.isEnabled = false
            }
        }
    }

    override fun onDestroyView() {
        verificationDialog?.dismiss()
        verificationDialog = null
        blockBackWhileSaving.isEnabled = false
        super.onDestroyView()
    }

    private fun loginErrorMessage(result: LoginVerification): Int = when (result) {
        LoginVerification.ACCEPTED -> R.string.secure_storage_failed
        LoginVerification.INVALID_INPUT -> R.string.enter_valid_server_url
        LoginVerification.UNAUTHORIZED -> R.string.amazon_login_unauthorized
        LoginVerification.FORBIDDEN -> R.string.amazon_login_forbidden
        LoginVerification.TLS_ERROR -> R.string.amazon_login_tls
        LoginVerification.NETWORK_ERROR -> R.string.amazon_login_network
        LoginVerification.INVALID_RESPONSE -> R.string.amazon_login_response
        LoginVerification.SERVER_ERROR -> R.string.amazon_login_server
    }

    private fun checkServerThenSignIn(entry: AuthSettings) {
        if (serverCheck?.isActive == true) return
        val disableSsl = findActionById(ACTION_CHECK_CERTS)?.isChecked == true
        val debugMode = findActionById(ACTION_DEBUG_MODE)?.isChecked == true
        val hostName = normalizeHostName(entry.hostName)
        showMessage(getString(R.string.server_check_in_progress))
        serverCheck = viewLifecycleOwner.lifecycleScope.launch {
            when (val result = pinger.check(hostName, disableSsl)) {
                ServerCheck.Reachable -> signIn(entry.copy(hostName = hostName), disableSsl, debugMode)
                is ServerCheck.Failed -> showMessage(serverCheckMessage(result))
            }
        }
    }

    // The guidance text stays on screen until the next attempt; a toast is easy to miss on a TV.
    private fun showMessage(message: String) {
        guidanceStylist.descriptionView?.text = message
    }

    private fun serverCheckMessage(result: ServerCheck.Failed): String = when (result) {
        ServerCheck.InvalidAddress -> getString(R.string.enter_valid_server_url)
        ServerCheck.NotImmich -> getString(R.string.server_check_not_immich)
        is ServerCheck.HttpError -> getString(R.string.server_check_http_error, result.code)
        ServerCheck.Unreachable -> getString(R.string.server_check_unreachable)
    }

    private fun signIn(entry: AuthSettings, disableSsl: Boolean, debugMode: Boolean) {
        PreferenceManager.save(SCREENSAVER_ALBUMS, emptySet())
        PreferenceManager.save(SCREENSAVER_PEOPLE, emptySet())
        PreferenceManager.save(API_KEY, entry.apiKey)
        PreferenceManager.save(HOST_NAME, entry.hostName)
        PreferenceManager.save(DISABLE_SSL_VERIFICATION, disableSsl)
        PreferenceManager.save(DEBUG_MODE, debugMode)
        findNavController().navigate(
            AuthFragmentStep2Directions.actionGlobalHomeFragment(),
            NavOptions.Builder().setPopUpTo(R.id.authFragment, true).build(),
        )
    }

    private fun getState(actionId: Long): String {
        // there really does not seem to be a better way to handle hardware keyboard input or for example: adb shell input text myText
        // https://github.com/giejay/Immich-Android-TV/issues/4
        val position = findActionPositionById(actionId)
        return getActionItemView(position)?.findViewById<GuidedActionEditText>(R.id.guidedactions_item_description)?.text?.toString().orEmpty()
    }
}
