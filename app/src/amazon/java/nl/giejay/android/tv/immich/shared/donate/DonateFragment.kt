package nl.giejay.android.tv.immich.shared.donate

import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController

/** Retains the shared navigation graph destination without exposing Play Billing. */
class DonateFragment : Fragment() {
    override fun onResume() {
        super.onResume()
        findNavController().popBackStack()
    }
}
