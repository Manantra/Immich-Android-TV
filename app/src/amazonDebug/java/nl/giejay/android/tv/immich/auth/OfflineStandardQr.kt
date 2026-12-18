package nl.giejay.android.tv.immich.auth

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** Synthetic QR preview only. Never logs or persists the capability. */
internal object OfflineStandardQr {
    private val syntax = Regex("https://example\\.invalid/#pairing=IMTV2\\.[0-9a-f]{32}\\.04[0-9a-f]{128}\\.[0-9a-f]{64}&phone=[0-9a-f]{64}")
    fun matrix(payload: String): BitMatrix {
        require(payload.length <= 512 && syntax.matches(payload)) { "Invalid fixture QR" }
        // Try the encoder's standard penalty-selected mask first, then at most eight
        // standard mask alternatives. Keep the payload identical; fail closed if
        // the local image detector cannot decode the resulting raster at test sizes.
        for (mask in -1..7) {
            val hints = mutableMapOf<EncodeHintType,Any>(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 4
            )
            if (mask >= 0) hints[EncodeHintType.QR_MASK_PATTERN] = mask
            val candidate = QRCodeWriter().encode(payload,BarcodeFormat.QR_CODE,0,0,hints)
            if (intArrayOf(300,568,600).all { readable(candidate,it,payload) }) return candidate
        }
        throw IllegalArgumentException("Fixture QR readability check failed")
    }
    private fun readable(matrix: BitMatrix,side: Int,payload: String): Boolean {
        return try {
            val source=RGBLuminanceSource(side,side,raster(matrix,side))
            QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text == payload
        } catch (_: ReaderException) { false }
    }
    fun raster(matrix: BitMatrix, side: Int): IntArray {
        require(matrix.width == matrix.height && side in matrix.width * 2..2048)
        val scale = side / matrix.width
        val margin = (side - scale * matrix.width) / 2
        val pixels = IntArray(side * side) { -1 }
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (!matrix[x,y]) continue
            val left = margin + x * scale
            for (dy in 0 until scale) {
                val start = (margin + y * scale + dy) * side + left
                java.util.Arrays.fill(pixels,start,start+scale,0xff000000.toInt())
            }
        }
        return pixels
    }
}
