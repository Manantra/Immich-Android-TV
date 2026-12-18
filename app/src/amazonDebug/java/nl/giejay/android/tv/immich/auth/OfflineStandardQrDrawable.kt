package nl.giejay.android.tv.immich.auth

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable

/** One integer-aligned raster per actual view size; no interpolation. */
internal class OfflineStandardQrDrawable(payload: String) : Drawable() {
    private val matrix = OfflineStandardQr.matrix(payload)
    private var bitmap: Bitmap? = null
    private val paint = Paint().apply {
        isAntiAlias = false
        isFilterBitmap = false
        isDither = false
    }
    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val side = minOf(bounds.width(),bounds.height())
        bitmap = if (side in matrix.width * 2..2048) {
            Bitmap.createBitmap(OfflineStandardQr.raster(matrix,side),side,side,Bitmap.Config.ARGB_8888)
                .apply { density = Bitmap.DENSITY_NONE }
        } else null
    }
    override fun draw(canvas: Canvas) {
        canvas.save()
        canvas.clipRect(bounds)
        canvas.drawColor(Color.WHITE)
        bitmap?.let {
            val left = bounds.left + (bounds.width()-it.width)/2
            val top = bounds.top + (bounds.height()-it.height)/2
            canvas.drawBitmap(it,left.toFloat(),top.toFloat(),paint)
        }
        canvas.restore()
    }
    override fun setAlpha(alpha: Int) { paint.alpha=alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter=colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Android")
    override fun getOpacity() = PixelFormat.OPAQUE
}
