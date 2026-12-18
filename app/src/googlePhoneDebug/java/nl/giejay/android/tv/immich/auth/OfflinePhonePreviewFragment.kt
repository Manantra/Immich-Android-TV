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
import com.github.alexzhirkevich.customqrgenerator.QrData
import com.github.alexzhirkevich.customqrgenerator.vector.QrCodeDrawable
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import java.util.UUID

/** Debug-only, explicitly synthetic preview. No network client or real account binding. */
class OfflinePhonePreviewFragment : Fragment() {
    private var model: OfflinePhonePreviewModel? = null
    private var ticker: Job? = null
    private var render: (() -> Unit)? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        check(BuildConfig.DEBUG && BuildConfig.AMAZON_BUILD)
        val c = requireContext()
        fun dp(n: Int) = (n * resources.displayMetrics.density + 0.5f).toInt()
        fun text(value: String, size: Float) = TextView(c).apply {
            this.text = value; textSize = size; setTextColor(Color.WHITE)
        }
        val m = OfflinePhonePreviewModel(UUID.randomUUID().toString(), SystemClock::elapsedRealtime)
        model = m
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
            setPadding(dp(12), dp(12), dp(12), dp(12))
            contentDescription = "Offline test QR code, not a real login"
            setImageDrawable(QrCodeDrawable(QrData.Url(m.qrPayload)))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        left.addView(qr, LinearLayout.LayoutParams(dp(220), dp(220)))
        val countdown = text("", 19f).apply { gravity = Gravity.CENTER }
        left.addView(countdown, LinearLayout.LayoutParams(-1, -2))
        root.addView(left, LinearLayout.LayoutParams(0, -1, 0.40f))
        val right = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        right.addView(text("PHONE PAIRING · OFFLINE TEST", 15f))
        right.addView(text("Connect your phone", 28f))
        right.addView(text("Synthetic preview only. QR does not open a real login. No account data is saved.", 17f))
        val status = text("", 19f)
        right.addView(status)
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
        render = {
            val state = m.state()
            val active = state == State.WAITING || state == State.PENDING
            qr.visibility = if (state == State.WAITING) View.VISIBLE else View.INVISIBLE
            if (state != State.WAITING) qr.setImageDrawable(null)
            countdown.text = if (active) "Time remaining: " + m.secondsRemaining() + " s" else "Session closed"
            status.text = when (state) {
                State.WAITING -> "Waiting for simulated phone"
                State.PENDING -> "HPKE fixture verified. Compare the synthetic code."
                State.COMMITTED -> "Simulation complete — no account saved"
                State.CANCELLED -> "Session cancelled"
                State.EXPIRED -> "Session expired"
                else -> "Session closed"
            }
            code.text = if (state == State.PENDING) m.comparisonCode else ""
            action.text = if (state == State.PENDING) "Confirm test code" else "Simulate phone transfer"
            action.isEnabled = active
            if (!active && action.hasFocus()) cancel.requestFocus()
        }
        action.setOnClickListener {
            when (m.state()) {
                State.WAITING -> m.simulate()
                State.PENDING -> m.confirm()
                else -> Unit
            }
            render?.invoke()
        }
        cancel.setOnClickListener {
            m.cancel(); render?.invoke()
            findNavController().popBackStack()
        }
        render?.invoke()
        action.requestFocus()
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        ticker = viewLifecycleOwner.lifecycleScope.launch {
            while (true) { render?.invoke(); delay(250L) }
        }
    }

    override fun onStop() {
        model?.cancel()
        render?.invoke()
        super.onStop()
    }

    override fun onDestroyView() {
        ticker?.cancel(); ticker = null
        model?.cancel(); model = null; render = null
        super.onDestroyView()
    }
}
