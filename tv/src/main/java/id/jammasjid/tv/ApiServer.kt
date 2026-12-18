package id.jammasjid.tv

import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Server HTTP lokal di TV (port 8787). Diakses HP lewat Wi-Fi Direct (192.168.49.1)
 * atau lewat Wi-Fi yang sama. Semua endpoint kecuali /api/ping wajib header X-Token.
 */
class ApiServer(
    port: Int,
    private val store: Store,
    private val templates: TemplateManager,
    private val scheduler: Scheduler,
    private val events: Events
) : NanoHTTPD(port) {

    interface Events {
        fun onDataChanged()
        fun onTemplateChanged()
        fun onPaired()
    }

    companion object {
        const val PORT = 8787
        private const val MAX_JSON = 1_000_000L
        private const val MAX_CHUNK = 16L * 1024 * 1024
        private val UID_RE = Regex("^[A-Za-z0-9_-]{1,64}$")
        private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "gif")
        private val VIDEO_EXT = setOf("mp4", "m4v", "webm")
        private val LOGO_EXT = setOf("png", "jpg", "jpeg", "webp")
        private const val MAX_LOGO = 5L * 1024 * 1024
    }

    override fun serve(session: IHTTPSession): Response = try {
        route(session)
    } catch (e: IllegalArgumentException) {
        error(Response.Status.BAD_REQUEST, e.message ?: "Permintaan tidak valid")
    } catch (e: Exception) {
        error(Response.Status.INTERNAL_ERROR, e.toString())
    }

    private fun route(s: IHTTPSession): Response {
        val path = s.uri.trimEnd('/')
        val method = s.method

        if (path == "/api/ping") {
            return json(JSONObject().put("app", "jam-masjid-tv").put("api", 1)
                .put("name", store.settings.optString("masjidName")))
        }
        if (s.headers["x-token"] != store.settings.optString("token")) {
            return error(Response.Status.UNAUTHORIZED, "Token salah. Pindai ulang QR di TV.")
        }
        events.onPaired()

        val seg = path.removePrefix("/api/").split("/").filter { it.isNotEmpty() }
        val p0 = seg.getOrNull(0)
        val p1 = seg.getOrNull(1)
        val p2 = seg.getOrNull(2)

        return when {
            // ---------------------------------------------------- status & state
            p0 == "status" && method == Method.GET -> json(JSONObject().apply {
                put("name", store.settings.optString("masjidName"))
                put("activeTemplate", templates.activeId())
                put("mediaCount", store.media.length())
                put("freeBytes", store.root.usableSpace)
                put("tvTime", scheduler.nowMs())
                put("appVersion", BuildConfigCompat.VERSION)
            })
            p0 == "state" && method == Method.GET -> json(scheduler.buildState())

            // ---------------------------------------------------- settings
            p0 == "settings" && method == Method.GET -> json(store.publicSettings())
            p0 == "settings" && (method == Method.PUT || method == Method.POST) -> {
                store.updateSettings(JSONObject(readText(s)))
                events.onDataChanged()
                json(store.publicSettings())
            }

            // ---------------------------------------------------- waktu
            p0 == "time" && method == Method.POST -> {
                val body = JSONObject(readText(s))
                val phone = body.getLong("epochMs")
                store.setInternal("timeOffsetMs", phone - System.currentTimeMillis())
                events.onDataChanged()
                json(JSONObject().put("ok", true).put("offsetMs", store.settings.optLong("timeOffsetMs")))
            }

            // ---------------------------------------------------- upload bertahap (bisa dilanjutkan)
            p0 == "upload" && p1 != null && method == Method.GET -> {
                json(JSONObject().put("size", uploadFile(p1).let { if (it.exists()) it.length() else 0L }))
            }
            p0 == "upload" && p1 != null && method == Method.PUT -> receiveChunk(s, p1)

            // ---------------------------------------------------- media
            p0 == "media" && p1 == null && method == Method.GET -> json(store.media)
            p0 == "media" && p1 == null && method == Method.PUT -> {
                store.reorderMedia(JSONArray(readText(s)))
                events.onDataChanged()
                json(store.media)
            }
            p0 == "media" && p1 == "commit" && method == Method.POST -> commitMedia(JSONObject(readText(s)))
            p0 == "media" && p1 != null && method == Method.DELETE -> {
                if (!store.deleteMedia(p1)) return error(Response.Status.NOT_FOUND, "Media tidak ditemukan")
                events.onDataChanged()
                json(JSONObject().put("ok", true))
            }

            // ---------------------------------------------------- logo masjid
            p0 == "logo" && p1 == "commit" && method == Method.POST -> commitLogo(JSONObject(readText(s)))
            p0 == "logo" && p1 == null && method == Method.DELETE -> {
                store.deleteLogo()
                events.onDataChanged()
                json(JSONObject().put("ok", true).put("logoFile", ""))
            }

            // ---------------------------------------------------- template
            p0 == "templates" && p1 == null && method == Method.GET -> json(templates.list())
            p0 == "templates" && p1 == "commit" && method == Method.POST -> {
                val body = JSONObject(readText(s))
                val f = uploadFile(body.getString("uploadId"))
                require(f.exists()) { "File upload tidak ditemukan" }
                val manifest = templates.install(f)
                if (body.optBoolean("activate", false)) {
                    templates.activate(manifest.getString("id"))
                    events.onTemplateChanged()
                } else if (templates.activeId() == manifest.getString("id")) {
                    events.onTemplateChanged() // template aktif diperbarui
                }
                json(manifest)
            }
            p0 == "templates" && p1 != null && p2 == "activate" && method == Method.POST -> {
                templates.activate(p1)
                events.onTemplateChanged()
                json(templates.list())
            }
            p0 == "templates" && p1 != null && p2 == null && method == Method.DELETE -> {
                val wasActive = templates.activeId() == p1
                templates.delete(p1)
                if (wasActive) events.onTemplateChanged()
                json(templates.list())
            }

            // ---------------------------------------------------- alat
            p0 == "test" && p1 == "adzan" && method == Method.POST -> {
                scheduler.testStartMs = System.currentTimeMillis()
                events.onDataChanged()
                json(JSONObject().put("ok", true).put("durationSec", 75))
            }
            p0 == "test" && p1 == "stop" && method == Method.POST -> {
                scheduler.testStartMs = 0L
                events.onDataChanged()
                json(JSONObject().put("ok", true))
            }
            p0 == "reload" && method == Method.POST -> {
                events.onTemplateChanged()
                json(JSONObject().put("ok", true))
            }

            else -> error(Response.Status.NOT_FOUND, "Endpoint tidak dikenal: ${method.name} $path")
        }
    }

    // ------------------------------------------------------------------ upload

    private fun uploadFile(uid: String): File {
        require(UID_RE.matches(uid)) { "uploadId tidak valid" }
        return File(store.uploadsDir, "$uid.part")
    }

    private fun receiveChunk(s: IHTTPSession, uid: String): Response {
        val f = uploadFile(uid)
        val current = if (f.exists()) f.length() else 0L
        val offset = s.parameters["offset"]?.firstOrNull()?.toLongOrNull() ?: 0L
        val len = s.headers["content-length"]?.toLongOrNull() ?: 0L
        require(len in 0..MAX_CHUNK) { "Ukuran potongan tidak valid" }
        if (offset != current) {
            // HP akan melanjutkan dari ukuran yang dilaporkan
            return newFixedLengthResponse(Conflict, "application/json",
                JSONObject().put("size", current).put("error", "offset tidak cocok").toString())
        }
        val free = store.root.usableSpace
        require(free > len + 50L * 1024 * 1024) { "Penyimpanan TV hampir penuh" }
        val input = s.inputStream
        FileOutputStream(f, true).use { out ->
            val buf = ByteArray(64 * 1024)
            var remaining = len
            while (remaining > 0) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                if (n < 0) break
                out.write(buf, 0, n)
                remaining -= n
            }
        }
        return json(JSONObject().put("size", f.length()))
    }

    private fun commitMedia(body: JSONObject): Response {
        val f = uploadFile(body.getString("uploadId"))
        require(f.exists()) { "File upload tidak ditemukan" }
        val expected = body.optLong("size", -1L)
        if (expected >= 0) require(f.length() == expected) { "Ukuran file tidak cocok (${f.length()} / $expected). Upload ulang." }
        val name = body.optString("name", "media").take(120)
        val ext = name.substringAfterLast('.', "").lowercase()
        val type = when (ext) {
            in IMAGE_EXT -> "image"
            in VIDEO_EXT -> "video"
            else -> { f.delete(); throw IllegalArgumentException("Format tidak didukung: .$ext (gunakan jpg/png/webp/gif/mp4/webm)") }
        }
        // Frame media di TV 16:9 -> tolak yang rasionya berbeda (HP juga sudah memeriksa sebelum upload)
        val size = MediaCheck.displaySize(f, type)
        if (size == null) { f.delete(); throw IllegalArgumentException("File \"$name\" rusak atau tidak bisa dibaca") }
        if (!MediaCheck.is16by9(size.first, size.second)) {
            f.delete(); throw IllegalArgumentException(MediaCheck.ratioError(name, size.first, size.second))
        }
        val id = UUID.randomUUID().toString().replace("-", "").take(12)
        val fileName = "$id.$ext"
        require(f.renameTo(File(store.mediaDir, fileName))) { "Gagal menyimpan media" }
        val item = JSONObject().apply {
            put("id", id); put("file", fileName); put("name", name); put("type", type)
            put("durationSec", body.optInt("durationSec", 0)); put("enabled", true)
            put("size", File(store.mediaDir, fileName).length())
            put("width", size.first); put("height", size.second)
            put("addedAt", System.currentTimeMillis())
        }
        store.addMedia(item)
        events.onDataChanged()
        return json(item)
    }

    private fun commitLogo(body: JSONObject): Response {
        val f = uploadFile(body.getString("uploadId"))
        require(f.exists()) { "File upload tidak ditemukan" }
        val name = body.optString("name", "logo")
        val ext = name.substringAfterLast('.', "").lowercase().let { if (it == "jpeg") "jpg" else it }
        if (ext !in LOGO_EXT) { f.delete(); throw IllegalArgumentException("Logo harus PNG, JPG, atau WEBP") }
        if (f.length() > MAX_LOGO) { f.delete(); throw IllegalArgumentException("Logo maksimal 5 MB") }
        if (MediaCheck.displaySize(f, "image") == null) { f.delete(); throw IllegalArgumentException("File logo bukan gambar yang valid") }
        store.setLogo(f, ext)
        events.onDataChanged()
        return json(JSONObject().put("ok", true).put("logoFile", store.settings.optString("logoFile")))
    }

    // ------------------------------------------------------------------ helper

    private fun readText(s: IHTTPSession): String {
        val len = s.headers["content-length"]?.toLongOrNull() ?: 0L
        require(len in 0..MAX_JSON) { "Body terlalu besar" }
        val buf = ByteArray(len.toInt())
        DataInputStream(s.inputStream).readFully(buf)
        return String(buf, Charsets.UTF_8).ifBlank { "{}" }
    }

    private fun json(o: Any): Response =
        newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", o.toString())

    private fun error(status: Response.Status, msg: String): Response =
        newFixedLengthResponse(status, "application/json; charset=utf-8", JSONObject().put("error", msg).toString())
}

/** HTTP 409: dipakai saat offset upload tidak cocok, HP lalu melanjutkan dari ukuran yang dilaporkan. */
object Conflict : NanoHTTPD.Response.IStatus {
    override fun getDescription() = "409 Conflict"
    override fun getRequestStatus() = 409
}

object BuildConfigCompat {
    const val VERSION = "1.0.0"
}
