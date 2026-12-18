package nl.giejay.android.tv.immich.ui

import nl.giejay.android.tv.immich.BuildConfig
import java.io.File

/** Local, provisional Fire OS comparison candidates; upstream references remain unchanged. */
internal fun distributionScreenshot(name: String): File =
    File(if (BuildConfig.AMAZON_BUILD) "src/test/screenshots-fire-os-candidates" else "src/test/screenshots", name)
