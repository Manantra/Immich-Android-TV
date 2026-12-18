package nl.giejay.android.tv.immich.auth

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class OfflineStandardQrTest {
    private fun payload(random: Random): String {
        fun hex(n: Int) = buildString { repeat(n) { append("0123456789abcdef"[random.nextInt(16)]) } }
        return "https://example.invalid/#pairing=IMTV2."+hex(32)+".04"+hex(128)+"."+hex(64)+"&phone="+hex(64)
    }
    @Test fun oneThousandSequentialSyntheticOffersAtThreeSizes() {
        val random=Random(20261214)
        val seen=HashSet<String>()
        repeat(1000) {
            val value=payload(random)
            assertTrue(seen.add(value))
            val matrix=OfflineStandardQr.matrix(value)
            assertEquals(matrix.width,matrix.height)
            for (i in 0 until matrix.width) for (j in 0 until 4) {
                assertFalse(matrix[i,j]); assertFalse(matrix[i,matrix.height-1-j])
                assertFalse(matrix[j,i]); assertFalse(matrix[matrix.width-1-j,i])
            }
            for (side in intArrayOf(300,568,600)) {
                val pixels=OfflineStandardQr.raster(matrix,side)
                val result=try { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side,side,pixels)))) } catch (e: com.google.zxing.ReaderException) { throw AssertionError("Raster decode failed at sample $it size $side", e) }
                assertTrue("Payload mismatch at sample $it size $side",value==result.text)
                assertTrue(pixels.all { it == -1 || it == 0xff000000.toInt() })
            }
        }
    }
    @Test fun rejectsNonFixtureAndMalformedPayloads() {
        val good=payload(Random(12))
        for (bad in listOf("",good+"x",good.replace("example.invalid","other.invalid"),good.replace("IMTV2","IMTV1"),good+"\n",good.replace("&phone=","&key="))) {
            try { OfflineStandardQr.matrix(bad);fail("Unexpected accepted payload") }
            catch (_: IllegalArgumentException) {}
        }
    }
    @Test fun rasterRejectsUnsafeBounds() {
        val matrix=OfflineStandardQr.matrix(payload(Random(13)))
        for (side in listOf(0,matrix.width*2-1,2049)) {
            try { OfflineStandardQr.raster(matrix,side);fail("Unexpected size") }
            catch (_: IllegalArgumentException) {}
        }
    }
}
