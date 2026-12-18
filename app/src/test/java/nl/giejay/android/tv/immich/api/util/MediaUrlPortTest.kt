package nl.giejay.android.tv.immich.api.util

import nl.giejay.android.tv.immich.BuildConfig
import org.junit.Assert.*
import org.junit.Test

class MediaUrlPortTest {
    private val server = "https://photos.example.test:8443/Immich"
    private val host = if (BuildConfig.AMAZON_BUILD) server else server.lowercase()
    private val suffix = if (BuildConfig.AMAZON_BUILD) "" else "?apiKey=synthetic"

    @Test fun videoPlayback() = assertEquals("$host/api/assets/asset/video/playback$suffix",
        ApiUtil.getFileUrl(server, "asset", "VIDEO", apiKey = "synthetic"))
    @Test fun originalVideo() = assertEquals("$host/api/assets/asset/original$suffix",
        ApiUtil.getFileUrl(server, "asset", "VIDEO", forceOriginal = true, apiKey = "synthetic"))
    @Test fun thumbnail() = assertEquals("$host/api/assets/asset/thumbnail?size=thumbnail&edited=true" +
        if (BuildConfig.AMAZON_BUILD) "" else "&apiKey=synthetic",
        ApiUtil.getThumbnailUrl(server, "asset", "thumbnail", true, "synthetic"))
    @Test fun photoOriginal() = assertEquals("$host/api/assets/asset/original?edited=true",
        ApiUtil.getFileUrl(server, "asset", "IMAGE", loadEdited = true, apiKey = "synthetic"))
    @Test fun personPath() = assertEquals("$host/api/people/person/thumbnail",
        ApiUtil.getPersonThumbnail(server, "person"))
    @Test fun absentAssetOrHost() {
        assertNull(ApiUtil.getFileUrl(server, null, "VIDEO"))
        assertNull(ApiUtil.getFileUrl("", "asset", "VIDEO"))
        assertNull(ApiUtil.getThumbnailUrl(server, "", "thumbnail"))
    }
}
