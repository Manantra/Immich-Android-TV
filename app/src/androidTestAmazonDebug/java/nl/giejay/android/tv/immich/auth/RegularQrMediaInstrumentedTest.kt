package nl.giejay.android.tv.immich.auth

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bumptech.glide.Glide
import kotlinx.coroutines.runBlocking
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.api.ApiClient
import nl.giejay.android.tv.immich.api.ApiClientConfig
import nl.giejay.android.tv.immich.api.ApiClientFactory
import nl.giejay.android.tv.immich.api.util.ApiUtil
import nl.giejay.android.tv.immich.shared.prefs.ContentType
import nl.giejay.android.tv.immich.shared.prefs.PreferenceManager
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

/** Reads the ordinary account saved by the QR UI; never receives an API key from the runner. */
@RunWith(AndroidJUnit4::class)
class RegularQrMediaInstrumentedTest {
 @Test fun ordinaryPreferencesAndMedia() = runBlocking {
    val ins = InstrumentationRegistry.getInstrumentation()
    val ctx = ins.targetContext
    val args = InstrumentationRegistry.getArguments()
    val own = checkNotNull(args.getString("own"))
    val other = checkNotNull(args.getString("other"))
    assertTrue(own.matches(Regex("[0-9a-f-]{36}")) && other.matches(Regex("[0-9a-f-]{36}")) && own != other)
    assertTrue(BuildConfig.DEBUG && BuildConfig.AMAZON_BUILD)
    assertTrue(PreferenceManager.isLoggedId())
    val config = ApiClientConfig.fromPrefs()
    assertTrue(config.hostName.matches(Regex("https://127\\.0\\.0\\.1:[0-9]{4,5}")))
    val api = ApiClient.getClient(config)
    val result = api.listAssets(1,10,contentType=ContentType.ALL).getOrNull()
    assertNotNull("ordinary asset feed did not load",result)
    assertTrue("unexpected asset feed",result!!.assets.map{it.id} == listOf(own))
    assertEquals("IMAGE",api.getAsset(own).getOrNull()?.type)
    assertTrue("foreign metadata exposed",api.getAsset(other).isLeft())
    val http = ApiClientFactory.getClient(false,config.apiKey,false,config.hostName)
    val ownUrl = checkNotNull(ApiUtil.getThumbnailUrl(config.hostName,own,"preview"))
    val otherUrl = checkNotNull(ApiUtil.getThumbnailUrl(config.hostName,other,"preview"))
    http.newCall(Request.Builder().url(otherUrl).build()).execute().use {
        assertTrue("foreign preview exposed",it.code in setOf(400,403,404))
    }
    // Real app image loader, using the account guard and normal URL builder.
    val target = Glide.with(ctx).asBitmap().load(ownUrl).submit(320,180)
    try {
        val bitmap = target.get(25,TimeUnit.SECONDS)
        assertTrue(bitmap.width > 0 && bitmap.height > 0)
        assertNotEquals(bitmap.getPixel(0,0),bitmap.getPixel(bitmap.width/2,bitmap.height/2))
    } finally { ins.runOnMainSync { Glide.with(ctx).clear(target) } }
    // Exercise the same global account ordering and clear operation used by Settings.
    assertEquals(AccountTransitionResult.Changed,amazonAccountTransition().signOut())
    assertFalse(PreferenceManager.isLoggedId())
    assertTrue("old account client still usable",api.getAsset(own).isLeft())
    http.connectionPool.evictAll()
    Unit
 }
}
