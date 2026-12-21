package dev.canvasmirror

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import dev.canvasmirror.ps.CanvasInfo
import dev.canvasmirror.ps.PsImage
import java.io.IOException
import java.nio.ByteBuffer

/** One picture of the canvas, ready to draw. */
class Frame(val bitmap: Bitmap, val info: CanvasInfo, val lossless: Boolean, val timing: Timing)

/** Where the time went between a change in Photoshop and its picture, in milliseconds. */
data class Timing(
    val waiting: Int,
    val photoshop: Int,
    val transfer: Int,
    val decrypting: Int,
    val decoding: Int,
    val total: Int,
    val kilobytes: Int,
)

object Pictures {
    /**
     * JPEGs carry the document's colour profile, and Android keeps it on the bitmap. Lossless
     * pixmaps carry none, so [colorSpace] has to come from a JPEG of the same canvas.
     */
    fun decode(image: PsImage, colorSpace: ColorSpace?): Bitmap = when (image) {
        is PsImage.Jpeg -> decodeJpeg(image, Bitmap.Config.HARDWARE)
            ?: decodeJpeg(image, Bitmap.Config.ARGB_8888)
            ?: throw IOException("Cannot decode the picture")
        is PsImage.Pixmap -> decodePixmap(image, colorSpace)
    }.apply { setHasMipMap(true) }

    private fun decodeJpeg(image: PsImage.Jpeg, config: Bitmap.Config): Bitmap? = try {
        BitmapFactory.decodeByteArray(
            image.bytes, image.offset, image.length,
            BitmapFactory.Options().apply { inPreferredConfig = config },
        )
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun decodePixmap(image: PsImage.Pixmap, colorSpace: ColorSpace?): Bitmap {
        val srgb = ColorSpace.get(ColorSpace.Named.SRGB)
        fun create(space: ColorSpace) =
            Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888, false, space)

        val bitmap = try {
            create(colorSpace ?: srgb)
        } catch (_: IllegalArgumentException) {
            create(srgb)
        }
        // Raw copy: setPixels() would convert the values from sRGB.
        bitmap.copyPixelsFromBuffer(toRgba(image))
        return bitmap.copy(Bitmap.Config.HARDWARE, false) ?: bitmap
    }

    /** Transparent areas are laid over white, so there is nothing behind the picture to see. */
    internal fun toRgba(image: PsImage.Pixmap): ByteBuffer {
        val out = ByteBuffer.allocateDirect(image.width * image.height * 4)
        val row = ByteArray(image.width * 4)
        val src = image.bytes
        for (y in 0 until image.height) {
            var i = image.offset + y * image.rowBytes
            var o = 0
            while (o < row.size) {
                if (image.channels == 3) {
                    row[o] = src[i]
                    row[o + 1] = src[i + 1]
                    row[o + 2] = src[i + 2]
                    i += 3
                } else {
                    val a = src[i].toInt() and 0xff
                    for (c in 0..2) {
                        val v = src[i + 1 + c].toInt() and 0xff
                        row[o + c] = ((v * a + 255 * (255 - a) + 127) / 255).toByte()
                    }
                    i += 4
                }
                row[o + 3] = -1
                o += 4
            }
            out.put(row)
        }
        out.rewind()
        return out
    }
}
