package nl.giejay.android.tv.immich.security

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.preference.PreferenceManager as AndroidPrefs
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.shared.prefs.HOST_NAME
import nl.giejay.android.tv.immich.shared.prefs.API_KEY
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LegalSettingsDeviceTest {
    @Test fun seedOfflineSyntheticAccount() {
        assertTrue(BuildConfig.AMAZON_BUILD && BuildConfig.DEBUG)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = AmazonCredentialStore(AndroidPrefs.getDefaultSharedPreferences(context), HOST_NAME.key(), API_KEY.key())
        assertTrue(store.save("https://127.0.0.1:65534", "SyntheticLegalKey_0123456789"))
        assertTrue(store.readKey() == "SyntheticLegalKey_0123456789")
    }
}
