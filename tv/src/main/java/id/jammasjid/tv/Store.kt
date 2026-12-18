package id.jammasjid.tv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.TimeZone

/**
 * Seluruh data aplikasi TV disimpan lokal di penyimpanan internal aplikasi:
 *  - settings.json : pengaturan masjid, jadwal, iqamah, dsb.
 *  - media.json    : daftar & urutan media slideshow
 *  - media/        : file foto / video
 *  - logo/         : logo masjid (maks. 1 file)
 *  - templates/    : template HTML (satu folder per template)
 *  - uploads/      : file sementara saat upload (bisa dilanjutkan)
 */
class Store(context: Context) {

    val root: File = context.filesDir
    val mediaDir = File(root, "media").apply { mkdirs() }
    val templatesDir = File(root, "templates").apply { mkdirs() }
    val logoDir = File(root, "logo").apply { mkdirs() }
    val uploadsDir = File(root, "uploads").apply { mkdirs() }

    private val settingsFile = File(root, "settings.json")
    private val mediaFile = File(root, "media.json")

    @Volatile var settings: JSONObject = JSONObject()
        private set
    @Volatile var media: JSONArray = JSONArray()
        private set

    /** Naik setiap kali data berubah, supaya template tahu harus memuat ulang. */
    @Volatile var version: Long = System.currentTimeMillis()
        private set

    companion object {
        /** Kunci yang hanya diatur oleh aplikasi TV sendiri (tidak bisa di-patch lewat /api/settings). */
        val INTERNAL_KEYS = setOf("token", "p2pSsid", "p2pPass", "paired", "timeOffsetMs", "activeTemplate", "logoFile")

        const val MAX_RUNNING_TEXTS = 50
        const val MAX_RUNNING_TEXT_LEN = 500

        fun defaults(): JSONObject = JSONObject().apply {
            put("masjidName", "Masjid Al-Ikhlas")
            put("address", "Jl. Contoh No. 1, Kota")
            put("runningTexts", JSONArray().apply {
                put("Selamat datang di Masjid Al-Ikhlas.")
                put("Mohon matikan atau senyapkan HP Anda saat sholat berlangsung.")
            })
            put("latitude", -6.2000)
            put("longitude", 106.8166)
            put("timezone", TimeZone.getDefault().rawOffset / 3_600_000.0)
            // Parameter Kemenag RI
            put("fajrAngle", 20.0)
            put("ishaAngle", 18.0)
            put("dhuhaAngle", 4.5)
            put("asrFactor", 1)
            put("ihtiyat", 2)
            put("imsakMinutes", 10)
            for (k in listOf("subuh", "syuruq", "dhuha", "dzuhur", "ashar", "maghrib", "isya")) put("adj_$k", 0)
            put("iqamah_subuh", 10)
            put("iqamah_dzuhur", 10)
            put("iqamah_ashar", 10)
            put("iqamah_maghrib", 7)
            put("iqamah_isya", 10)
            put("adzanMinutes", 4)
            put("sholatMinutes", 10)
            put("jumatMinutes", 45)
            put("slideDurationSec", 10)
            put("hijriAdjust", 0)
            put("hijriAfterMaghrib", true)
            put("beep", true)
            put("videoSound", false)
            // internal
            put("activeTemplate", "default")
            put("logoFile", "")
            put("timeOffsetMs", 0L)
            put("paired", false)
        }

        private fun randomString(len: Int, alphabet: String): String {
            val rnd = SecureRandom()
            return (1..len).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
        }
    }

    init {
        val def = defaults()
        val loaded = try {
            if (settingsFile.exists()) JSONObject(settingsFile.readText()) else JSONObject()
        } catch (e: Exception) { JSONObject() }
        // versi lama: teks berjalan berupa 1 string -> jadikan list
        if (!loaded.has("runningTexts") && loaded.has("runningText")) {
            val old = loaded.optString("runningText").trim()
            loaded.put("runningTexts", JSONArray().apply { if (old.isNotEmpty()) put(old) })
        }
        loaded.remove("runningText")
        // gabungkan default untuk kunci yang belum ada
        val keys = def.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (!loaded.has(k)) loaded.put(k, def.get(k))
        }
        if (loaded.optString("token").isEmpty()) {
            loaded.put("token", randomString(24, "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"))
        }
        if (loaded.optString("p2pSsid").isEmpty()) {
            // Format wajib Wi-Fi Direct: "DIRECT-xy..."
            loaded.put("p2pSsid", "DIRECT-JM-Masjid-" + randomString(4, "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"))
        }
        if (loaded.optString("p2pPass").length < 8) {
            loaded.put("p2pPass", randomString(12, "abcdefghijkmnpqrstuvwxyz23456789"))
        }
        settings = loaded
        media = try {
            if (mediaFile.exists()) JSONArray(mediaFile.readText()) else JSONArray()
        } catch (e: Exception) { JSONArray() }
        saveSettings()
    }

    // ---------------------------------------------------------------- settings

    @Synchronized
    fun publicSettings(): JSONObject {
        val out = JSONObject(settings.toString())
        out.remove("token"); out.remove("p2pPass")
        return out
    }

    /** Patch dari HP. Nilai string dikonversi otomatis mengikuti tipe default. */
    @Synchronized
    fun updateSettings(patch: JSONObject) {
        val def = defaults()
        val copy = JSONObject(settings.toString())
        val it = patch.keys()
        while (it.hasNext()) {
            val k = it.next()
            if (k in INTERNAL_KEYS || !def.has(k)) continue
            val v = patch.get(k)
            val d = def.get(k)
            val coerced: Any = when (d) {
                is Boolean -> if (v is Boolean) v else v.toString().trim().equals("true", true)
                is Int -> (v as? Number)?.toInt() ?: v.toString().trim().toDouble().toInt()
                is Long -> (v as? Number)?.toLong() ?: v.toString().trim().toDouble().toLong()
                is Double -> (v as? Number)?.toDouble() ?: v.toString().trim().replace(',', '.').toDouble()
                is JSONArray -> cleanTextList(v)
                else -> v.toString()
            }
            copy.put(k, coerced)
        }
        val lat = copy.optDouble("latitude")
        val lng = copy.optDouble("longitude")
        require(lat in -90.0..90.0 && lng in -180.0..180.0) { "Koordinat tidak valid" }
        settings = copy
        saveSettings()
    }

    /** Daftar teks: buang yang kosong, potong yang terlalu panjang. */
    private fun cleanTextList(v: Any): JSONArray {
        val src = v as? JSONArray ?: JSONArray().put(v.toString())
        val out = JSONArray()
        for (i in 0 until src.length()) {
            val t = src.optString(i).trim().replace(Regex("\\s+"), " ")
            if (t.isNotEmpty() && out.length() < MAX_RUNNING_TEXTS) out.put(t.take(MAX_RUNNING_TEXT_LEN))
        }
        return out
    }

    @Synchronized
    fun setInternal(key: String, value: Any) {
        val copy = JSONObject(settings.toString())
        copy.put(key, value)
        settings = copy
        saveSettings()
    }

    private fun saveSettings() {
        writeAtomic(settingsFile, settings.toString(2))
        version = System.currentTimeMillis()
    }

    // ---------------------------------------------------------------- logo

    /** Pasang logo baru (file sudah divalidasi), logo lama dihapus. */
    @Synchronized
    fun setLogo(src: File, ext: String) {
        val name = "logo-${System.currentTimeMillis()}.$ext"   // nama baru -> cache WebView ikut baru
        val dest = File(logoDir, name)
        require(src.renameTo(dest)) { "Gagal menyimpan logo" }
        logoDir.listFiles()?.forEach { if (it.name != name) it.delete() }
        setInternal("logoFile", name)
    }

    @Synchronized
    fun deleteLogo() {
        logoDir.listFiles()?.forEach { it.delete() }
        setInternal("logoFile", "")
    }

    // ---------------------------------------------------------------- media

    @Synchronized
    fun addMedia(item: JSONObject) {
        val copy = JSONArray(media.toString())
        copy.put(item)
        media = copy
        saveMedia()
    }

    @Synchronized
    fun deleteMedia(id: String): Boolean {
        val copy = JSONArray()
        var found = false
        for (i in 0 until media.length()) {
            val m = media.getJSONObject(i)
            if (m.optString("id") == id) {
                found = true
                File(mediaDir, m.optString("file")).delete()
            } else copy.put(m)
        }
        media = copy
        saveMedia()
        return found
    }

    /** Ganti urutan & atribut (enabled, durationSec) sesuai array dari HP. */
    @Synchronized
    fun reorderMedia(order: JSONArray) {
        val byId = LinkedHashMap<String, JSONObject>()
        for (i in 0 until media.length()) {
            val m = media.getJSONObject(i); byId[m.optString("id")] = m
        }
        val out = JSONArray()
        for (i in 0 until order.length()) {
            val o = order.getJSONObject(i)
            val m = byId.remove(o.optString("id")) ?: continue
            if (o.has("enabled")) m.put("enabled", o.optBoolean("enabled", true))
            if (o.has("durationSec")) m.put("durationSec", o.optInt("durationSec", 0).coerceIn(0, 3600))
            out.put(m)
        }
        byId.values.forEach { out.put(it) } // yang tidak disebut tetap disimpan di akhir
        media = out
        saveMedia()
    }

    private fun saveMedia() {
        writeAtomic(mediaFile, media.toString(2))
        version = System.currentTimeMillis()
    }

    fun touch() { version = System.currentTimeMillis() }

    private fun writeAtomic(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }
}
