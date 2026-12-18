package id.jammasjid.tv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Template = folder berisi index.html + manifest.json + aset (CSS, JS, gambar, font).
 * Diunggah dari HP sebagai file .zip, diekstrak ke filesDir/templates/<id>/.
 * Template "default" dibawa di dalam APK dan tidak bisa dihapus.
 */
class TemplateManager(private val context: Context, private val store: Store) {

    companion object {
        const val DEFAULT_ID = "default"
        private val ID_RE = Regex("^[a-z0-9_-]{1,40}$")
        private const val MAX_TOTAL_BYTES = 300L * 1024 * 1024
        private const val MAX_ENTRIES = 3000
    }

    private val dir get() = store.templatesDir

    /** Salin template bawaan dari assets (ditimpa setiap start agar ikut ter-update bersama APK). */
    fun ensureDefault() {
        val target = File(dir, DEFAULT_ID)
        target.deleteRecursively()
        copyAssetDir("templates/$DEFAULT_ID", target)
    }

    private fun copyAssetDir(path: String, out: File) {
        val children = context.assets.list(path) ?: emptyArray()
        if (children.isEmpty()) {
            out.parentFile?.mkdirs()
            context.assets.open(path).use { input -> out.outputStream().use { input.copyTo(it) } }
        } else {
            out.mkdirs()
            for (c in children) copyAssetDir("$path/$c", File(out, c))
        }
    }

    fun activeId(): String {
        val id = store.settings.optString("activeTemplate", DEFAULT_ID)
        return if (File(File(dir, id), "index.html").exists()) id else DEFAULT_ID
    }

    fun dirOf(id: String): File = File(dir, id)

    fun list(): JSONArray {
        val out = JSONArray()
        val active = activeId()
        val folders = dir.listFiles()?.filter { it.isDirectory }?.sortedBy { if (it.name == DEFAULT_ID) "" else it.name } ?: emptyList()
        for (f in folders) {
            val manifest = readManifest(f) ?: continue
            out.put(JSONObject().apply {
                put("id", f.name)
                put("name", manifest.optString("name", f.name))
                put("version", manifest.optString("version", ""))
                put("author", manifest.optString("author", ""))
                put("description", manifest.optString("description", ""))
                put("builtin", f.name == DEFAULT_ID)
                put("active", f.name == active)
                put("hasPreview", File(f, "preview.png").exists() || File(f, "preview.jpg").exists())
            })
        }
        return out
    }

    private fun readManifest(folder: File): JSONObject? = try {
        val m = File(folder, "manifest.json")
        if (m.exists() && File(folder, "index.html").exists()) JSONObject(m.readText()) else null
    } catch (e: Exception) { null }

    fun activate(id: String) {
        require(readManifest(File(dir, id)) != null) { "Template '$id' tidak ditemukan" }
        store.setInternal("activeTemplate", id)
    }

    fun delete(id: String) {
        require(id != DEFAULT_ID) { "Template bawaan tidak bisa dihapus" }
        require(ID_RE.matches(id)) { "ID tidak valid" }
        val f = File(dir, id)
        require(f.exists()) { "Template tidak ditemukan" }
        if (store.settings.optString("activeTemplate") == id) store.setInternal("activeTemplate", DEFAULT_ID)
        f.deleteRecursively()
    }

    /** Pasang template dari file zip. @return manifest template yang terpasang. */
    fun install(zip: File): JSONObject {
        val tmp = File(store.uploadsDir, "tpl_" + System.nanoTime())
        tmp.mkdirs()
        try {
            val base = tmp.canonicalPath + File.separator
            var total = 0L
            var count = 0
            ZipInputStream(zip.inputStream().buffered()).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    count++
                    require(count <= MAX_ENTRIES) { "Isi zip terlalu banyak file" }
                    val out = File(tmp, e.name)
                    require(out.canonicalPath.startsWith(base)) { "Struktur zip tidak aman" }
                    if (e.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { os ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = zis.read(buf)
                                if (n < 0) break
                                total += n
                                require(total <= MAX_TOTAL_BYTES) { "Template terlalu besar (maks 300 MB)" }
                                os.write(buf, 0, n)
                            }
                        }
                    }
                    e = zis.nextEntry
                }
            }

            // manifest boleh di root zip atau di dalam satu folder
            var root = tmp
            if (!File(root, "manifest.json").exists()) {
                val sub = tmp.listFiles()?.filter { it.isDirectory && !it.name.startsWith("__MACOSX") }
                if (sub != null && sub.size == 1 && File(sub[0], "manifest.json").exists()) root = sub[0]
            }
            val manifestFile = File(root, "manifest.json")
            require(manifestFile.exists()) { "manifest.json tidak ditemukan di dalam zip" }
            require(File(root, "index.html").exists()) { "index.html tidak ditemukan di dalam zip" }
            val manifest = try { JSONObject(manifestFile.readText()) } catch (e: Exception) {
                throw IllegalArgumentException("manifest.json tidak valid: ${e.message}")
            }
            val id = manifest.optString("id").trim().lowercase()
            require(ID_RE.matches(id)) { "manifest.id wajib diisi (huruf kecil, angka, - atau _)" }
            require(id != DEFAULT_ID) { "ID 'default' dipakai template bawaan" }
            require(manifest.optString("name").isNotBlank()) { "manifest.name wajib diisi" }

            val target = File(dir, id)
            target.deleteRecursively()
            require(root.renameTo(target)) { "Gagal menyimpan template" }
            manifest.put("id", id)
            return manifest
        } finally {
            tmp.deleteRecursively()
            zip.delete()
        }
    }
}
