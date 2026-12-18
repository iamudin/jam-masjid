package id.jammasjid.remote

import android.content.ContentResolver
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.net.wifi.WifiNetworkSpecifier
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Data dari QR di layar TV. */
data class TvConfig(
    val name: String,
    val ssid: String,
    val pass: String,
    val host: String,
    val lan: String,
    val port: Int,
    val token: String
) {
    fun toJson(): String = JSONObject().apply {
        put("t", "jm1"); put("name", name); put("ssid", ssid); put("pass", pass)
        put("host", host); put("lan", lan); put("port", port); put("token", token)
    }.toString()

    companion object {
        fun parse(text: String): TvConfig? = try {
            val o = JSONObject(text)
            if (o.optString("t") != "jm1") null else TvConfig(
                name = o.optString("name"),
                ssid = o.optString("ssid"),
                pass = o.optString("pass"),
                host = o.optString("host", "192.168.49.1"),
                lan = o.optString("lan"),
                port = o.optInt("port", 8787),
                token = o.getString("token")
            )
        } catch (e: Exception) { null }
    }
}

/**
 * Menyambungkan HP ke jaringan Wi-Fi Direct milik TV (tanpa router, tanpa internet).
 * Koneksi ini hanya dipakai aplikasi; data seluler HP tetap aktif untuk internet.
 */
object DirectLink {
    @Volatile var network: Network? = null
        private set
    private var callback: ConnectivityManager.NetworkCallback? = null
    private val main = Handler(Looper.getMainLooper())

    fun connect(context: Context, cfg: TvConfig, onResult: (Boolean, String) -> Unit) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        disconnect(context)
        val spec = WifiNetworkSpecifier.Builder()
            .setSsid(cfg.ssid)
            .setWpa2Passphrase(cfg.pass)
            .build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(spec)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) {
                network = n
                main.post { onResult(true, "Terhubung ke ${cfg.ssid}") }
            }
            override fun onUnavailable() {
                network = null
                main.post { onResult(false, "Tidak bisa tersambung ke TV. Pastikan Wi-Fi HP menyala dan TV di dekat Anda.") }
            }
            override fun onLost(n: Network) {
                if (network == n) network = null
                main.post { onResult(false, "Koneksi ke TV terputus") }
            }
        }
        callback = cb
        cm.requestNetwork(request, cb, 60_000)
    }

    fun disconnect(context: Context) {
        val cb = callback ?: return
        try { context.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) } catch (_: Exception) {}
        callback = null
        network = null
    }
}

class TvClient(private val cfg: TvConfig, private val mode: String) {

    private val base = if (mode == "lan") "http://${cfg.lan}:${cfg.port}" else "http://${cfg.host}:${cfg.port}"

    private fun open(path: String): HttpURLConnection {
        val url = URL(base + path)
        val net = if (mode == "direct") DirectLink.network else null
        if (mode == "direct" && net == null) throw IOException("Belum tersambung ke TV. Buka tab Koneksi lalu tekan Sambungkan.")
        val c = (net?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
        c.connectTimeout = 6000
        c.readTimeout = 60_000
        c.setRequestProperty("X-Token", cfg.token)
        return c
    }

    fun request(method: String, path: String, body: String? = null): String {
        val c = open(path)
        try {
            c.requestMethod = method
            if (body != null) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
            }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code >= 400) {
                val msg = try { JSONObject(text).optString("error") } catch (e: Exception) { "" }
                throw IOException(if (msg.isNotBlank()) msg else "Kesalahan TV ($code)")
            }
            return text
        } finally { c.disconnect() }
    }

    fun get(path: String) = request("GET", path)
    fun getObj(path: String) = JSONObject(get(path))
    fun getArr(path: String) = JSONArray(get(path))

    /** Kirim 1 potongan. @return ukuran file di TV setelah potongan diterima (atau ukuran saat ini jika offset tidak cocok). */
    private fun putChunk(uid: String, offset: Long, buf: ByteArray, len: Int): Long {
        val c = open("/api/upload/$uid?offset=$offset")
        try {
            c.requestMethod = "PUT"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/octet-stream")
            c.setFixedLengthStreamingMode(len)
            c.outputStream.use { it.write(buf, 0, len) }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: "{}"
            if (code == 200 || code == 409) return JSONObject(text).optLong("size", -1)
            val msg = try { JSONObject(text).optString("error") } catch (e: Exception) { "" }
            throw IOException(if (msg.isNotBlank()) msg else "Upload gagal ($code)")
        } finally { c.disconnect() }
    }

    /**
     * Upload file besar per potongan 1 MB. Jika terputus, panggil lagi: akan melanjutkan dari posisi terakhir.
     * @return uploadId
     */
    fun upload(cr: ContentResolver, uri: Uri, name: String, size: Long, progress: (Long, Long) -> Unit): String {
        val uid = ("u" + Integer.toHexString((name + "|" + size + "|" + uri).hashCode()) + "x" + size).take(60)
        var offset = getObj("/api/upload/$uid").optLong("size", 0)
        if (offset > size) throw IOException("Data upload lama tidak cocok. Hapus aplikasi TV data upload / coba file lain.")
        val input: InputStream = cr.openInputStream(uri) ?: throw IOException("File tidak bisa dibuka")
        input.use { ins ->
            skipFully(ins, offset)
            val buf = ByteArray(1024 * 1024)
            progress(offset, size)
            while (offset < size) {
                val n = readUpTo(ins, buf)
                if (n <= 0) break
                var attempt = 0
                while (true) {
                    try {
                        val serverSize = putChunk(uid, offset, buf, n)
                        if (serverSize == offset + n) break
                        if (serverSize == offset) { if (++attempt >= 4) throw IOException("Upload gagal berulang"); continue }
                        throw IOException("Upload tidak sinkron, silakan ulangi")
                    } catch (e: IOException) {
                        if (++attempt >= 4) throw e
                        Thread.sleep(1500L * attempt)
                    }
                }
                offset += n
                progress(offset, size)
            }
        }
        if (offset != size) throw IOException("File terbaca tidak lengkap")
        return uid
    }

    private fun skipFully(ins: InputStream, n: Long) {
        var left = n
        val tmp = ByteArray(64 * 1024)
        while (left > 0) {
            val skipped = ins.skip(left)
            if (skipped > 0) { left -= skipped; continue }
            val r = ins.read(tmp, 0, minOf(tmp.size.toLong(), left).toInt())
            if (r < 0) throw IOException("File lebih pendek dari perkiraan")
            left -= r
        }
    }

    private fun readUpTo(ins: InputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val r = ins.read(buf, total, buf.size - total)
            if (r < 0) break
            total += r
        }
        return total
    }

    companion object {
        fun fileInfo(cr: ContentResolver, uri: Uri): Pair<String, Long> {
            var name = "file"
            var size = -1L
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0) name = c.getString(ni) ?: name
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                }
            }
            if (size < 0) throw IOException("Ukuran file tidak diketahui")
            return name to size
        }

        fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
    }
}
