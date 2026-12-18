package id.jammasjid.tv

import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import java.io.File
import kotlin.math.abs

/** Pemeriksaan ukuran media. Semua media slideshow wajib berasio 16:9. */
object MediaCheck {

    /** Selisih rasio yang masih diterima (2%), mis. 1366×768 tetap lolos. */
    private const val TOLERANCE = 0.02
    private const val TARGET = 16.0 / 9.0

    /** Lebar × tinggi seperti tampil di layar (rotasi EXIF / video ikut dihitung), atau null jika tidak terbaca. */
    fun displaySize(f: File, type: String): Pair<Int, Int>? = try {
        if (type == "video") videoSize(f) else imageSize(f)
    } catch (e: Exception) { null }

    private fun imageSize(f: File): Pair<Int, Int>? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        val rotated = try {
            when (ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_ROTATE_270,
                ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_TRANSVERSE -> true
                else -> false
            }
        } catch (e: Exception) { false }
        return if (rotated) o.outHeight to o.outWidth else o.outWidth to o.outHeight
    }

    private fun videoSize(f: File): Pair<Int, Int>? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(f.path)
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (w <= 0 || h <= 0) return null
            return if (rot % 180 != 0) h to w else w to h
        } finally {
            try { r.release() } catch (_: Exception) {}
        }
    }

    fun is16by9(w: Int, h: Int): Boolean = h > 0 && abs(w.toDouble() / h / TARGET - 1.0) <= TOLERANCE

    /** Pesan error untuk media yang rasionya tidak sesuai. */
    fun ratioError(name: String, w: Int, h: Int): String =
        "Rasio \"$name\" ${w}×${h} bukan 16:9. Potong (crop) ke 16:9 dulu, mis. 1920×1080."
}
