package nl.giejay.android.tv.immich.legal

import android.app.Dialog
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.R

/** Local documents only. No WebView, external intent, credentials or network. */
class AmazonLegalDialog : DialogFragment() {
    private var section = -1
    private val sections = listOf(
        R.string.amazon_legal_gpl to "project-gpl.txt",
        R.string.amazon_legal_apache to "apache.txt",
        R.string.amazon_legal_third_party to "third-party.txt",
        R.string.amazon_legal_information to ""
    )

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        section = savedInstanceState?.getInt("section", -1) ?: -1
        val dialog = Dialog(requireContext())
        dialog.setTitle(R.string.amazon_legal_title)
        render(dialog)
        return dialog
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("section", section)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.85).toInt(),
            (resources.displayMetrics.heightPixels * 0.88).toInt()
        )
    }

    private fun render(dialog: Dialog) {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        fun dp(n: Int) = (n * density).toInt()
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), dp(12))
        }
        val close = Button(ctx).apply {
            id = R.id.amazon_legal_close
            setText(android.R.string.cancel)
            text = getString(R.string.amazon_legal_close)
            setOnClickListener {
                if (section < 0) dismiss() else { section = -1; render(dialog) }
            }
        }
        if (section < 0) {
            sections.forEachIndexed { index, item ->
                root.addView(Button(ctx).apply {
                    id = listOf(R.id.amazon_legal_gpl_button, R.id.amazon_legal_apache_button,
                        R.id.amazon_legal_third_party_button, R.id.amazon_legal_information_button)[index]
                    setText(item.first)
                    setOnClickListener { section = index; render(dialog) }
                }, LinearLayout.LayoutParams(-1, 0, 1f))
            }
            root.addView(close, LinearLayout.LayoutParams(-1, -2))
            dialog.setContentView(root)
            root.getChildAt(0).requestFocus()
        } else {
            val item = sections[section]
            val title = TextView(ctx).apply {
                setText(item.first)
                textSize = 23f
                if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
            }
            root.addView(title)
            val body = TextView(ctx).apply {
                id = R.id.amazon_legal_body
                textSize = 16f
                setTextIsSelectable(false)
                text = if (item.second.isEmpty()) getString(R.string.amazon_legal_info_text)
                    else ctx.assets.open("amazon-legal/" + item.second).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
            val scroll = ScrollView(ctx).apply {
                id = R.id.amazon_legal_scroll
                isFocusable = true
                isFocusableInTouchMode = true
                isFillViewport = true
                descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                addView(body, android.widget.FrameLayout.LayoutParams(-1, -2))
                nextFocusDownId = close.id
                setOnKeyListener { _, code, event ->
                    if (event.action != KeyEvent.ACTION_DOWN) false
                    else when (code) {
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (canScrollVertically(1)) scrollBy(0, (height * 0.65).toInt()) else close.requestFocus()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> { scrollBy(0, -(height * 0.65).toInt()); true }
                        else -> false
                    }
                }
            }
            close.nextFocusUpId = scroll.id
            close.setOnKeyListener { _, code, event ->
                if (code == KeyEvent.KEYCODE_DPAD_UP && event.action == KeyEvent.ACTION_DOWN) {
                    scroll.requestFocus(); true
                } else false
            }
            root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            root.addView(close, LinearLayout.LayoutParams(-1, -2))
            dialog.setContentView(root)
            scroll.requestFocus()
        }
        dialog.setOnKeyListener { _, key, event ->
            if (key == KeyEvent.KEYCODE_BACK && section >= 0 && event.action == KeyEvent.ACTION_UP) {
                section = -1; render(dialog); true
            } else key == KeyEvent.KEYCODE_BACK && section >= 0
        }
    }

    companion object {
        internal fun show(activity: FragmentActivity) {
            if (!BuildConfig.AMAZON_BUILD || activity.supportFragmentManager.isStateSaved) return
            if (activity.supportFragmentManager.findFragmentByTag("amazon-legal") == null)
                AmazonLegalDialog().showNow(activity.supportFragmentManager, "amazon-legal")
        }
    }
}
