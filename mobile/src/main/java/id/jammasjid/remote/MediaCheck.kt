package id.jammasjid.remote

import android.content.Context
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlin.math.abs

/**
 * Pemeriksaan rasio di HP sebelum upload, supaya file yang tidak 16:9 tidak perlu dikirim.
 * TV memeriksa lagi saat menerima file.
 */
object MediaCheck {

    private const val TOLERANCE = 0.02
    private const val TARGET = 16.0 / 9.0

    private val VIDEO_EXT = setOf("mp4", "m4v", "webm")

    fun isVideo(context: Context, uri: Uri, name: String): Boolean =
        context.contentResolver.getType(uri)?.startsWith("video/") == true ||
            name.substringAfterLast('.', "").lowercase() in VIDEO_EXT

    /** Lebar × tinggi seperti tampil di layar (rotasi ikut dihitung), atau null jika tidak terbaca. */
    fun displaySize(context: Context, uri: Uri, video: Boolean): Pair<Int, Int>? = try {
        if (video) videoSize(context, uri) else imageSize(context, uri)
    } catch (e: Exception) { null }

    private fun imageSize(context: Context, uri: Uri): Pair<Int, Int>? {
        val cr = context.contentResolver
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        val rotated = try {
            cr.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_ROTATE_270,
                    ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_TRANSVERSE -> true
                    else -> false
                }
            } ?: false
        } catch (e: Exception) { false }
        return if (rotated) o.outHeight to o.outWidth else o.outWidth to o.outHeight
    }

    private fun videoSize(context: Context, uri: Uri): Pair<Int, Int>? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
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

    /** Nama rasio yang mudah dibaca, mis. "9:16" atau "4:3". */
    fun ratioLabel(w: Int, h: Int): String {
        val r = w.toDouble() / h
        val known = listOf("16:9" to 16.0 / 9, "9:16" to 9.0 / 16, "4:3" to 4.0 / 3, "3:4" to 3.0 / 4,
            "1:1" to 1.0, "3:2" to 1.5, "2:3" to 2.0 / 3, "21:9" to 21.0 / 9, "18:9" to 2.0, "9:18" to 0.5)
        return known.firstOrNull { abs(r / it.second - 1.0) <= TOLERANCE }?.first
            ?: String.format(java.util.Locale.US, "%.2f:1", r)
    }
}
