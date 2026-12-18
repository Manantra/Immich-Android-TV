package nl.giejay.android.tv.immich.auth

import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.R
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import java.util.UUID
import java.io.File

/** Debug-only, explicitly synthetic preview. No network client or real account binding. */
class OfflinePhonePreviewFragment : Fragment() {
    private var model: OfflinePhonePreviewModel? = null
    private var ticker: Job? = null
    private var network: OfflineNetworkPreviewController? = null
    private var render: (() -> Unit)? = null
    private var captureGuard: OfflinePairingWindowGuard? = null
    private var protectedQr: ImageView? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        check(BuildConfig.DEBUG && BuildConfig.AMAZON_BUILD)
        check(captureGuard == null)
        captureGuard = OfflinePairingWindowGuard(requireActivity().window)
        val c = requireContext()
        fun dp(n: Int) = (n * resources.displayMetrics.density + 0.5f).toInt()
        fun text(value: String, size: Float) = TextView(c).apply {
            this.text = value; textSize = size; setTextColor(Color.WHITE)
        }
        val m = OfflinePhonePreviewModel(UUID.randomUUID().toString(), SystemClock::elapsedRealtime)
        model = m
        val transport = OfflineNetworkPreviewController(m,File(c.cacheDir,"immich-local-https-ui"),c.applicationContext) { render?.invoke() }
        network = transport
        val root = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(40), dp(28), dp(40), dp(28))
            setBackgroundColor(Color.rgb(17, 20, 28))
        }
        val left = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(24), dp(8))
        }
        val qr = ImageView(c).apply {
            setBackgroundColor(Color.WHITE)
            setPadding(0, 0, 0, 0)
            contentDescription = "Offline test QR code, not a real login"
            scaleType = ImageView.ScaleType.FIT_XY
        }
        protectedQr = qr
        left.addView(qr, LinearLayout.LayoutParams(dp(300), dp(300)))
        val countdown = text("", 19f).apply { gravity = Gravity.CENTER }
        left.addView(countdown, LinearLayout.LayoutParams(-1, -2))
        root.addView(left, LinearLayout.LayoutParams(0, -1, 0.40f))
        val right = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        right.addView(text("PHONE PAIRING · LOCAL HTTPS TEST", 15f))
        right.addView(text("Connect your phone", 28f))
        right.addView(text("Local HTTPS fixture only. Disposable regular test account.", 17f))
        val status = text("", 19f)
        right.addView(status)
        val notice = text("", 15f)
        right.addView(notice)
        val serverLabel = text(getString(R.string.fixture_consent_server), 15f)
        val server = text("", 19f).apply {
            isSingleLine = false
            ellipsize = null
        }
        right.addView(serverLabel)
        right.addView(server)
        val code = text("", 30f)
        right.addView(code)
        val action = Button(c).apply { isFocusable = true; isFocusableInTouchMode = true }
        val cancel = Button(c).apply { text = "Cancel / Back"; isFocusable = true; isFocusableInTouchMode = true }
        action.id = View.generateViewId()
        cancel.id = View.generateViewId()
        action.nextFocusDownId = cancel.id
        cancel.nextFocusUpId = action.id
        right.addView(action, LinearLayout.LayoutParams(-1, dp(58)))
        right.addView(cancel, LinearLayout.LayoutParams(-1, dp(58)))
        root.addView(right, LinearLayout.LayoutParams(0, -1, 0.60f))
        var previous: State? = null
        var displayedPrompt: OfflinePhonePreviewModel.TargetPrompt? = null
        render = {
            val state = m.state()
            val active = state in setOf(State.WAITING,State.PENDING,State.VERIFYING)
            val payload = if (state == State.WAITING && qr.drawable == null) m.qrPayload else null
            if (payload != null) {
                try { qr.setImageDrawable(OfflineStandardQrDrawable(payload)) }
                catch (_: Exception) { m.cancel(); qr.setImageDrawable(null) }
            }
            if (state != State.WAITING) qr.setImageDrawable(null)
            qr.visibility = if (state == State.WAITING && qr.drawable != null) View.VISIBLE else View.INVISIBLE
            countdown.text = if (active) "Time remaining: " + m.secondsRemaining() + " s" else "Session closed"
            status.text = when (state) {
                State.WAITING -> if (qr.drawable == null) "Waiting for test registration" else "Waiting for phone (local HTTPS)"
                State.PENDING -> getString(R.string.fixture_consent_pending)
                State.VERIFYING -> "Verifying test account"
                State.COMMITTING -> "Saving encrypted test account"
                State.COMMITTED -> "Encrypted test account saved"
                State.REJECTED -> "Test account rejected"
                State.STORAGE_FAILED -> "Test account storage failed"
                State.CANCELLED -> "Session cancelled"
                State.EXPIRED -> "Session expired"
                else -> "Session closed"
            }
            val prompt = m.targetPrompt()
            displayedPrompt = prompt
            serverLabel.visibility = if (prompt != null) View.VISIBLE else View.GONE
            server.visibility = serverLabel.visibility
            server.text = prompt?.server.orEmpty()
            code.text = prompt?.code.orEmpty()
            notice.text = transport.notice
            action.text = getString(R.string.fixture_consent_confirm)
            action.isEnabled = prompt != null && !transport.closing
            cancel.text = if (transport.canOpenLibrary) "Open test library" else "Cancel / Back"
            cancel.isEnabled = state != State.COMMITTING && !transport.closing
            if (state == State.PENDING && previous != State.PENDING) cancel.requestFocus()
            if (!action.isEnabled && action.hasFocus()) cancel.requestFocus()
            previous = state
        }
        action.setOnClickListener {
            when (m.state()) {
                State.WAITING -> Unit
                State.PENDING -> transport.confirm(viewLifecycleOwner,displayedPrompt,server.text.toString(),code.text.toString())
                else -> Unit
            }
            render?.invoke()
        }
        cancel.setOnClickListener {
            val open = transport.canOpenLibrary
            transport.requestExit {
                if (isAdded && view != null) {
                    if (open) restartAmazonAccountUi(requireActivity())
                    else findNavController().popBackStack()
                }
            }
        }
        render?.invoke()
        cancel.requestFocus()
        return root
    }

    internal fun registrationId(): String? = model?.registrationId()

    internal fun provisionPhoneToken(sid: String, token: String): Boolean {
        val accepted = model?.provisionPhoneToken(sid, token) == true
        render?.invoke()
        return accepted
    }

    internal fun acceptSyntheticEnvelope(wire: String): Boolean {
        val accepted = model?.acceptSyntheticEnvelope(wire) == true
        render?.invoke()
        return accepted
    }

    internal fun syntheticReceipt(): String? = model?.syntheticReceipt()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycle.addObserver(checkNotNull(model))
        viewLifecycleOwner.lifecycle.addObserver(checkNotNull(network))
        ticker = viewLifecycleOwner.lifecycleScope.launch {
            while (true) { render?.invoke(); delay(250L) }
        }
    }

    override fun onStop() {
        // View observer owns cancellation; render closed state on return.
        super.onStop()
        render?.invoke()
    }

    override fun onDestroyView() {
        ticker?.cancel(); ticker = null
        protectedQr?.let { it.setImageDrawable(null); it.visibility = View.INVISIBLE }; protectedQr = null
        model?.let { viewLifecycleOwner.lifecycle.removeObserver(it); it.cancel() }
        network?.let { viewLifecycleOwner.lifecycle.removeObserver(it); it.onDestroy(viewLifecycleOwner) }
        network = null
        model = null; render = null
        super.onDestroyView()
        captureGuard?.close(); captureGuard = null
    }
}
