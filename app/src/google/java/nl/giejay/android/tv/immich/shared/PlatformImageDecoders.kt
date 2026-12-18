package nl.giejay.android.tv.immich.shared

import com.bumptech.glide.Glide
import com.bumptech.glide.Registry
import android.graphics.Bitmap
import java.io.InputStream
import java.nio.ByteBuffer
import nl.giejay.android.tv.immich.shared.jxl.JxlBitmapDecoder

internal fun registerPlatformImageDecoders(glide: Glide, registry: Registry) {
    val decoder = JxlBitmapDecoder(glide.bitmapPool)
    registry.prepend(ByteBuffer::class.java, Bitmap::class.java, decoder)
    registry.prepend(InputStream::class.java, Bitmap::class.java, JxlBitmapDecoder.Stream(decoder))
}
