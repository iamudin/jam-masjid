@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package id.jammasjid.remote

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.CoroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.TimeZone

// ===================================================================== umum

@Composable
private fun Page(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        content()
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun InfoCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content) }
}

@Composable
private fun NotConnectedHint(s: AppState) {
    if (!s.connected) Text(
        "Belum tersambung ke TV. Buka tab Koneksi terlebih dahulu.",
        color = MaterialTheme.colorScheme.error
    )
}

@Composable
private fun ProgressHint(s: AppState) {
    if (s.progressText.isNotEmpty()) Text(s.progressText, fontWeight = FontWeight.Medium)
}

// ===================================================================== KONEKSI

@Composable
fun ConnectionScreen(s: AppState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun check() = s.run(scope, "Mengecek TV...") {
        val st = s.io { s.client().getObj("/api/status") }
        s.connected = true
        s.connectionMessage = "Terhubung • ${st.optString("name")} • template: ${st.optString("activeTemplate")}"
    }

    fun connect() {
        val c = s.cfg ?: run { s.toast("Pindai QR di layar TV terlebih dahulu"); return }
        if (s.mode == "direct") {
            s.connectionMessage = "Menyambung ke ${c.ssid}...\nSetujui permintaan koneksi yang muncul di HP."
            DirectLink.connect(context, c) { ok, msg ->
                s.connected = ok
                s.connectionMessage = msg
                if (ok) check()
            }
        } else {
            if (c.lan.isBlank()) { s.toast("TV belum tersambung ke Wi-Fi lokal. Gunakan mode Wi-Fi Direct."); return }
            check()
        }
    }

    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val text = result.contents ?: return@rememberLauncherForActivityResult
        val c = TvConfig.parse(text)
        if (c == null) s.toast("QR ini bukan dari aplikasi Jam Masjid TV")
        else {
            s.saveConfig(c)
            s.connected = false
            connect()
        }
    }

    Page("Koneksi ke TV") {
        val c = s.cfg
        InfoCard {
            if (c == null) {
                Text("Belum ada TV yang dipasangkan.", fontWeight = FontWeight.Bold)
                Text("Nyalakan aplikasi Jam Masjid di TV, lalu pindai QR yang tampil di layar.")
            } else {
                Text(c.name.ifBlank { "Jam Masjid TV" }, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("Jaringan TV: ${c.ssid}")
                if (c.lan.isNotBlank()) Text("Alamat Wi-Fi lokal: ${c.lan}")
                Spacer(Modifier.height(6.dp))
                Text(
                    s.connectionMessage,
                    color = if (s.connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        Button(onClick = {
            scanner.launch(ScanOptions().apply {
                setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                setPrompt("Arahkan ke QR di layar TV")
                setBeepEnabled(false)
                setOrientationLocked(false)
            })
        }, Modifier.fillMaxWidth()) { Text("Pindai QR dari TV") }

        if (c != null) {
            Text("Cara tersambung", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = s.mode == "direct", onClick = { s.changeMode("direct") },
                    label = { Text("Wi-Fi Direct (tanpa router)") })
                FilterChip(selected = s.mode == "lan", onClick = { s.changeMode("lan") },
                    label = { Text("Wi-Fi yang sama") })
            }
            Button(onClick = { connect() }, Modifier.fillMaxWidth()) { Text("Sambungkan") }
            OutlinedButton(onClick = {
                DirectLink.disconnect(context)
                s.connected = false
                s.connectionMessage = "Terputus"
            }, Modifier.fillMaxWidth()) { Text("Putuskan") }
        }

        HorizontalDivider()
        Text(
            "Mode Wi-Fi Direct: HP tersambung langsung ke TV tanpa router dan tanpa internet. " +
                "Data seluler HP tetap aktif. Pastikan Wi-Fi HP dan Wi-Fi TV menyala.",
            fontSize = 13.sp
        )
    }
}

// ===================================================================== PENGATURAN / JADWAL

private enum class FType { HEADER, TEXT, LONG, NUM, BOOL, LOGO, TEXTLIST }
private data class F(val key: String, val label: String, val type: FType)

private val FIELDS = listOf(
    F("", "Identitas Masjid", FType.HEADER),
    F("masjidName", "Nama masjid", FType.TEXT),
    F("address", "Alamat", FType.TEXT),
    F("", "Logo masjid", FType.LOGO),
    F("", "Teks Berjalan (info / pengumuman)", FType.HEADER),
    F("runningTexts", "Teks berjalan", FType.TEXTLIST),
    F("", "Lokasi & Metode Hitung", FType.HEADER),
    F("latitude", "Lintang / latitude (mis. -6.2)", FType.NUM),
    F("longitude", "Bujur / longitude (mis. 106.81)", FType.NUM),
    F("timezone", "Zona waktu (WIB=7, WITA=8, WIT=9)", FType.NUM),
    F("fajrAngle", "Sudut Subuh (Kemenag: 20)", FType.NUM),
    F("ishaAngle", "Sudut Isya (Kemenag: 18)", FType.NUM),
    F("asrFactor", "Ashar: 1 = Syafi'i, 2 = Hanafi", FType.NUM),
    F("ihtiyat", "Ihtiyat / pengaman (menit)", FType.NUM),
    F("imsakMinutes", "Imsak sebelum Subuh (menit)", FType.NUM),
    F("", "Koreksi Jadwal (menit, boleh minus)", FType.HEADER),
    F("adj_subuh", "Subuh", FType.NUM),
    F("adj_syuruq", "Syuruq", FType.NUM),
    F("adj_dhuha", "Dhuha", FType.NUM),
    F("adj_dzuhur", "Dzuhur", FType.NUM),
    F("adj_ashar", "Ashar", FType.NUM),
    F("adj_maghrib", "Maghrib", FType.NUM),
    F("adj_isya", "Isya", FType.NUM),
    F("", "Jeda Adzan ke Iqamah (menit)", FType.HEADER),
    F("iqamah_subuh", "Iqamah Subuh", FType.NUM),
    F("iqamah_dzuhur", "Iqamah Dzuhur", FType.NUM),
    F("iqamah_ashar", "Iqamah Ashar", FType.NUM),
    F("iqamah_maghrib", "Iqamah Maghrib", FType.NUM),
    F("iqamah_isya", "Iqamah Isya", FType.NUM),
    F("", "Tampilan", FType.HEADER),
    F("adzanMinutes", "Lama layar adzan (menit)", FType.NUM),
    F("sholatMinutes", "Lama layar sholat / redup (menit)", FType.NUM),
    F("jumatMinutes", "Lama khutbah + sholat Jumat (menit)", FType.NUM),
    F("slideDurationSec", "Lama tiap foto (detik)", FType.NUM),
    F("hijriAdjust", "Koreksi tanggal Hijriah (hari)", FType.NUM),
    F("hijriAfterMaghrib", "Tanggal Hijriah berganti setelah Maghrib", FType.BOOL),
    F("beep", "Bunyi beep saat adzan & iqamah selesai", FType.BOOL),
    F("videoSound", "Suara video diaktifkan", FType.BOOL),
)

@Composable
fun SettingsScreen(s: AppState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val values = remember { mutableStateMapOf<String, String>() }
    val texts = remember { mutableStateListOf<String>() }
    var logoFile by remember { mutableStateOf("") }

    fun load() = s.run(scope, "Mengambil pengaturan...") {
        val o = s.io { s.client().getObj("/api/settings") }
        val arr = o.optJSONArray("runningTexts") ?: JSONArray()
        texts.clear()
        for (i in 0 until arr.length()) texts.add(arr.optString(i))
        logoFile = o.optString("logoFile")
        for (f in FIELDS) if (f.key.isNotEmpty() && f.type != FType.TEXTLIST) values[f.key] = o.opt(f.key)?.toString() ?: ""
    }

    fun save() {
        val patch = JSONObject()
        patch.put("runningTexts", JSONArray(texts.map { it.trim() }.filter { it.isNotEmpty() }))
        for (f in FIELDS) {
            if (f.key.isEmpty() || f.type == FType.TEXTLIST) continue
            val v = values[f.key] ?: continue
            if (f.type == FType.NUM && v.trim().replace(',', '.').toDoubleOrNull() == null) {
                s.toast("Isian \"${f.label}\" harus berupa angka"); return
            }
            patch.put(f.key, v.trim())
        }
        s.run(scope, "Menyimpan ke TV...") {
            s.io { s.client().request("PUT", "/api/settings", patch.toString()) }
            s.toast("Pengaturan tersimpan di TV")
        }
    }

    val locPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) { s.toast("Izin lokasi ditolak"); return@rememberLauncherForActivityResult }
        val loc = lastLocation(context)
        if (loc == null) s.toast("Lokasi belum tersedia. Nyalakan GPS lalu coba lagi.")
        else {
            values["latitude"] = String.format(Locale.US, "%.6f", loc.latitude)
            values["longitude"] = String.format(Locale.US, "%.6f", loc.longitude)
            values["timezone"] = (TimeZone.getDefault().rawOffset / 3_600_000.0).toString()
            s.toast("Lokasi HP dipakai. Tekan Simpan ke TV.")
        }
    }

    val logoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val cr = context.contentResolver
        s.run(scope, "Mengunggah logo...") {
            val (name, size) = s.io { TvClient.fileInfo(cr, uri) }
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext !in setOf("png", "jpg", "jpeg", "webp")) throw java.io.IOException("Logo harus PNG, JPG, atau WEBP")
            if (size > 5L * 1024 * 1024) throw java.io.IOException("Logo maksimal 5 MB")
            val client = s.client()
            val uid = s.io { client.upload(cr, uri, name, size) { sent, total ->
                s.progressText = "Mengunggah logo (${if (total > 0) sent * 100 / total else 100}%)"
            } }
            val r = JSONObject(s.io {
                client.request("POST", "/api/logo/commit", JSONObject().put("uploadId", uid).put("name", name).toString())
            })
            logoFile = r.optString("logoFile")
            s.toast("Logo terpasang di TV")
        }
    }

    fun deleteLogo() = s.run(scope, "Menghapus logo...") {
        s.io { s.client().request("DELETE", "/api/logo") }
        logoFile = ""
        s.toast("Logo dihapus dari TV")
    }

    LaunchedEffect(s.connected) { if (s.connected && values.isEmpty()) load() }

    Page("Jadwal & Pengaturan") {
        NotConnectedHint(s)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { load() }) { Text("Ambil dari TV") }
            Button(onClick = { save() }, enabled = values.isNotEmpty()) { Text("Simpan ke TV") }
        }
        if (values.isEmpty()) {
            Text("Tekan \"Ambil dari TV\" untuk memuat pengaturan.")
        } else SettingsForm(
            values, texts,
            onUseLocation = { locPerm.launch(Manifest.permission.ACCESS_FINE_LOCATION) },
            logoSection = {
                LogoSection(
                    s, logoFile,
                    onPick = { logoPicker.launch(arrayOf("image/png", "image/jpeg", "image/webp")) },
                    onDelete = { deleteLogo() }
                )
            }
        )
        if (values.isNotEmpty()) Button(onClick = { save() }, Modifier.fillMaxWidth()) { Text("Simpan ke TV") }
    }
}

@Composable
private fun SettingsForm(
    values: MutableMap<String, String>,
    texts: SnapshotStateList<String>,
    onUseLocation: () -> Unit,
    logoSection: @Composable () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (f in FIELDS) {
            when (f.type) {
                FType.HEADER -> {
                    Spacer(Modifier.height(4.dp))
                    Text(f.label, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                    if (f.label.startsWith("Lokasi")) {
                        OutlinedButton(onClick = onUseLocation) {
                            Text("Pakai lokasi HP saat ini")
                        }
                    }
                }
                FType.LOGO -> logoSection()
                FType.TEXTLIST -> RunningTextList(texts)
                FType.BOOL -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(f.label, Modifier.weight(1f))
                    Switch(
                        checked = values[f.key] == "true",
                        onCheckedChange = { values[f.key] = it.toString() }
                    )
                }
                else -> OutlinedTextField(
                    value = values[f.key] ?: "",
                    onValueChange = { values[f.key] = it },
                    label = { Text(f.label) },
                    singleLine = f.type != FType.LONG,
                    minLines = if (f.type == FType.LONG) 3 else 1,
                    keyboardOptions = if (f.type == FType.NUM) KeyboardOptions(keyboardType = KeyboardType.Text) else KeyboardOptions.Default,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun LogoSection(s: AppState, logoFile: String, onPick: () -> Unit, onDelete: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Logo masjid", fontWeight = FontWeight.Medium)
            Text(
                if (logoFile.isNotEmpty()) "Logo terpasang. Tampil di sebelah kiri nama & alamat masjid."
                else "Belum ada logo. Jika di-upload, logo tampil di sebelah kiri nama & alamat masjid.",
                fontSize = 13.sp
            )
            Text("PNG transparan paling bagus. Maks. 5 MB.", fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPick, enabled = s.busy == null) {
                    Text(if (logoFile.isNotEmpty()) "Ganti logo" else "Upload logo")
                }
                if (logoFile.isNotEmpty()) TextButton(onClick = onDelete, enabled = s.busy == null) { Text("Hapus logo") }
            }
            ProgressHint(s)
        }
    }
}

/** Teks berjalan sebagai daftar: tiap teks bisa diubah, diurutkan, dan dihapus. */
@Composable
private fun RunningTextList(texts: SnapshotStateList<String>) {
    var draft by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Tiap teks tampil berurutan di baris bawah layar TV.", fontSize = 13.sp)
        if (texts.isEmpty()) Text("Belum ada teks berjalan.", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
        texts.forEachIndexed { i, t ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 10.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}.", Modifier.width(26.dp), fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = t,
                        onValueChange = { texts[i] = it.replace("\n", " ") },
                        modifier = Modifier.weight(1f)
                    )
                    Column {
                        IconButton(
                            onClick = { texts.add(i - 1, texts.removeAt(i)) },
                            enabled = i > 0, modifier = Modifier.size(36.dp)
                        ) { Icon(Icons.Filled.KeyboardArrowUp, "Naik") }
                        IconButton(
                            onClick = { texts.add(i + 1, texts.removeAt(i)) },
                            enabled = i < texts.size - 1, modifier = Modifier.size(36.dp)
                        ) { Icon(Icons.Filled.KeyboardArrowDown, "Turun") }
                    }
                    IconButton(onClick = { texts.removeAt(i) }) { Icon(Icons.Filled.Delete, "Hapus") }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.replace("\n", " ") },
                label = { Text("Teks baru") },
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { texts.add(draft.trim()); draft = "" },
                enabled = draft.isNotBlank() && texts.size < 50
            ) { Text("Tambah") }
        }
        Text("Jangan lupa tekan \"Simpan ke TV\".", fontSize = 12.sp)
    }
}

@SuppressLint("MissingPermission")
private fun lastLocation(context: Context): Location? {
    val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    return listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        .mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (e: Exception) { null } }
        .maxByOrNull { it.time }
}

// ===================================================================== MEDIA

@Composable
fun MediaScreen(s: AppState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf(listOf<JSONObject>()) }
    var confirmDelete by remember { mutableStateOf<JSONObject?>(null) }
    var rejected by remember { mutableStateOf<List<String>>(emptyList()) }

    fun refresh() = s.run(scope, "Memuat media...") {
        val arr = s.io { s.client().getArr("/api/media") }
        items = (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    fun saveOrder(list: List<JSONObject>) {
        items = list
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.optString("id")).put("enabled", it.optBoolean("enabled", true)).put("durationSec", it.optInt("durationSec", 0))) }
        s.run(scope, "Menyimpan urutan...") { s.io { s.client().request("PUT", "/api/media", arr.toString()) } }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        uploadMedia(s, scope, context, uris, onRejected = { rejected = it }) { refresh() }
    }

    LaunchedEffect(s.connected) { if (s.connected) refresh() }

    Page("Media Slideshow") {
        NotConnectedHint(s)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { picker.launch(arrayOf("image/*", "video/*")) }) { Text("Tambah foto / video") }
            OutlinedButton(onClick = { refresh() }) { Text("Muat ulang") }
        }
        ProgressHint(s)
        Text(
            "Rasio wajib 16:9 (mis. 1920×1080 atau 1280×720), selain itu akan ditolak. " +
                "Format: JPG, PNG, WEBP, GIF, MP4 (H.264), WEBM. File disimpan di TV dan tetap tampil tanpa HP.",
            fontSize = 13.sp
        )
        if (items.isEmpty()) Text("Belum ada media di TV.")
        items.forEachIndexed { i, m ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(m.optString("name"), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        Text(
                            (if (m.optString("type") == "video") "Video" else "Foto") +
                                " • " + String.format(Locale.US, "%.1f MB", m.optLong("size") / 1048576.0) +
                                (if (m.optInt("width") > 0) " • ${m.optInt("width")}×${m.optInt("height")}" else ""),
                            fontSize = 12.sp
                        )
                    }
                    Switch(checked = m.optBoolean("enabled", true), onCheckedChange = { on ->
                        saveOrder(items.mapIndexed { j, x -> if (j == i) JSONObject(x.toString()).put("enabled", on) else x })
                    })
                    IconButton(onClick = {
                        if (i > 0) saveOrder(items.toMutableList().apply { add(i - 1, removeAt(i)) })
                    }, enabled = i > 0) { Icon(Icons.Filled.KeyboardArrowUp, "Naik") }
                    IconButton(onClick = {
                        if (i < items.size - 1) saveOrder(items.toMutableList().apply { add(i + 1, removeAt(i)) })
                    }, enabled = i < items.size - 1) { Icon(Icons.Filled.KeyboardArrowDown, "Turun") }
                    IconButton(onClick = { confirmDelete = m }) { Icon(Icons.Filled.Delete, "Hapus") }
                }
            }
        }
    }

    if (rejected.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { rejected = emptyList() },
            title = { Text("Rasio harus 16:9") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("File berikut tidak dikirim ke TV:")
                    rejected.forEach { Text("• $it", fontSize = 13.sp) }
                    Text("Potong (crop) ke rasio 16:9 dulu, mis. 1920×1080, lalu upload lagi.", fontSize = 13.sp)
                }
            },
            confirmButton = { TextButton(onClick = { rejected = emptyList() }) { Text("Mengerti") } }
        )
    }

    confirmDelete?.let { m ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Hapus media?") },
            text = { Text("\"${m.optString("name")}\" akan dihapus permanen dari TV.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    s.run(scope, "Menghapus...") {
                        s.io { s.client().request("DELETE", "/api/media/${m.optString("id")}") }
                        val arr = s.io { s.client().getArr("/api/media") }
                        items = (0 until arr.length()).map { arr.getJSONObject(it) }
                    }
                }) { Text("Hapus") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Batal") } }
        )
    }
}

private fun uploadMedia(
    s: AppState, scope: CoroutineScope, context: Context, uris: List<Uri>,
    onRejected: (List<String>) -> Unit, done: () -> Unit
) {
    val cr = context.contentResolver
    s.run(scope, "Memeriksa rasio media...") {
        // 1. periksa rasio semua file dulu, yang tidak 16:9 tidak dikirim
        val ok = mutableListOf<Triple<Uri, String, Long>>()
        val bad = mutableListOf<String>()
        uris.forEachIndexed { i, uri ->
            s.progressText = "Memeriksa ${i + 1}/${uris.size}..."
            val (name, size) = s.io { TvClient.fileInfo(cr, uri) }
            val video = MediaCheck.isVideo(context, uri, name)
            val dim = s.io { MediaCheck.displaySize(context, uri, video) }
            when {
                dim == null -> bad += "$name: tidak bisa dibaca"
                !MediaCheck.is16by9(dim.first, dim.second) ->
                    bad += "$name: ${dim.first}×${dim.second} (${MediaCheck.ratioLabel(dim.first, dim.second)})"
                else -> ok += Triple(uri, name, size)
            }
        }
        if (bad.isNotEmpty()) onRejected(bad)

        // 2. kirim yang lolos
        if (ok.isNotEmpty()) {
            val client = s.client()
            ok.forEachIndexed { i, (uri, name, size) ->
                val uid = s.io {
                    client.upload(cr, uri, name, size) { sent, total ->
                        val pct = if (total > 0) sent * 100 / total else 100
                        s.progressText = "Mengunggah ${i + 1}/${ok.size}: $name ($pct%)"
                    }
                }
                s.io {
                    client.request("POST", "/api/media/commit",
                        JSONObject().put("uploadId", uid).put("name", name).put("size", size).toString())
                }
            }
            s.toast("${ok.size} media berhasil dikirim ke TV")
            done()
        }
    }
}

// ===================================================================== TEMPLATE

@Composable
fun TemplateScreen(s: AppState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf(listOf<JSONObject>()) }
    var activateAfter by remember { mutableStateOf(true) }
    var confirmDelete by remember { mutableStateOf<JSONObject?>(null) }

    fun setList(arr: JSONArray) { items = (0 until arr.length()).map { arr.getJSONObject(it) } }

    fun refresh() = s.run(scope, "Memuat template...") { setList(s.io { s.client().getArr("/api/templates") }) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val cr = context.contentResolver
        s.run(scope, "Mengunggah template...") {
            val client = s.client()
            val (name, size) = s.io { TvClient.fileInfo(cr, uri) }
            if (!name.lowercase().endsWith(".zip")) throw java.io.IOException("Template harus berupa file .zip")
            val uid = s.io {
                client.upload(cr, uri, name, size) { sent, total ->
                    s.progressText = "Mengunggah $name (${if (total > 0) sent * 100 / total else 100}%)"
                }
            }
            val m = JSONObject(s.io {
                client.request("POST", "/api/templates/commit",
                    JSONObject().put("uploadId", uid).put("activate", activateAfter).toString())
            })
            s.toast("Template \"${m.optString("name")}\" terpasang" + if (activateAfter) " dan aktif" else "")
            setList(s.io { client.getArr("/api/templates") })
        }
    }

    LaunchedEffect(s.connected) { if (s.connected) refresh() }

    Page("Template Tampilan") {
        NotConnectedHint(s)
        Button(onClick = {
            picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*"))
        }, Modifier.fillMaxWidth()) { Text("Upload template (.zip)") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = activateAfter, onCheckedChange = { activateAfter = it })
            Text("Langsung aktifkan setelah upload")
        }
        ProgressHint(s)
        OutlinedButton(onClick = { refresh() }) { Text("Muat ulang daftar") }

        items.forEach { t ->
            val active = t.optBoolean("active")
            Card(
                Modifier.fillMaxWidth(),
                colors = if (active) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                else CardDefaults.cardColors()
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t.optString("name"), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        if (active) Text("AKTIF", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                    val meta = listOf(t.optString("version").let { if (it.isNotBlank()) "v$it" else "" }, t.optString("author"))
                        .filter { it.isNotBlank() }.joinToString(" • ")
                    if (meta.isNotBlank()) Text(meta, fontSize = 12.sp)
                    if (t.optString("description").isNotBlank()) Text(t.optString("description"), fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!active) Button(onClick = {
                            s.run(scope, "Mengaktifkan...") {
                                setList(JSONArray(s.io {
                                    s.client().request("POST", "/api/templates/${t.optString("id")}/activate")
                                }))
                                s.toast("Template diaktifkan di TV")
                            }
                        }) { Text("Aktifkan") }
                        if (!t.optBoolean("builtin")) OutlinedButton(onClick = { confirmDelete = t }) { Text("Hapus") }
                    }
                }
            }
        }

        HorizontalDivider()
        Text(
            "Template adalah file .zip berisi manifest.json + index.html (HTML/CSS/JS). " +
                "Panduan lengkap ada di docs/TEMPLATE_API.md. Jika template gagal dimuat, TV otomatis kembali ke template bawaan.",
            fontSize = 13.sp
        )
    }

    confirmDelete?.let { t ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Hapus template?") },
            text = { Text("\"${t.optString("name")}\" akan dihapus dari TV.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    s.run(scope, "Menghapus...") {
                        setList(JSONArray(s.io { s.client().request("DELETE", "/api/templates/${t.optString("id")}") }))
                    }
                }) { Text("Hapus") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Batal") } }
        )
    }
}

// ===================================================================== ALAT

@Composable
fun ToolsScreen(s: AppState) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<JSONObject?>(null) }
    var today by remember { mutableStateOf<JSONObject?>(null) }

    fun refresh() = s.run(scope, "Memuat status...") {
        status = s.io { s.client().getObj("/api/status") }
        today = s.io { s.client().getObj("/api/state") }
    }

    LaunchedEffect(s.connected) { if (s.connected) refresh() }

    Page("Alat") {
        NotConnectedHint(s)
        Button(onClick = {
            s.run(scope, "Sinkron jam...") {
                s.io { s.client().request("POST", "/api/time", JSONObject().put("epochMs", System.currentTimeMillis()).toString()) }
                s.toast("Jam TV disamakan dengan jam HP")
                refresh()
            }
        }, Modifier.fillMaxWidth()) { Text("Samakan jam TV dengan HP") }

        Button(onClick = {
            s.run(scope) {
                s.io { s.client().request("POST", "/api/test/adzan", "{}") }
                s.toast("Tes berjalan 75 detik: adzan → iqamah → sholat")
            }
        }, Modifier.fillMaxWidth()) { Text("Tes tampilan adzan & iqamah") }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                s.run(scope) { s.io { s.client().request("POST", "/api/test/stop", "{}") } }
            }) { Text("Hentikan tes") }
            OutlinedButton(onClick = {
                s.run(scope) { s.io { s.client().request("POST", "/api/reload", "{}") }; s.toast("Template dimuat ulang") }
            }) { Text("Muat ulang layar TV") }
        }
        OutlinedButton(onClick = { refresh() }) { Text("Perbarui info") }

        status?.let { st ->
            InfoCard {
                Text("Status TV", fontWeight = FontWeight.Bold)
                Text("Masjid: ${st.optString("name")}")
                Text("Template aktif: ${st.optString("activeTemplate")}")
                Text("Jumlah media: ${st.optInt("mediaCount")}")
                Text(String.format(Locale.US, "Sisa penyimpanan: %.1f GB", st.optLong("freeBytes") / 1073741824.0))
                val diff = (st.optLong("tvTime") - System.currentTimeMillis()) / 1000
                Text("Selisih jam TV vs HP: ${diff} detik")
                Text("Versi aplikasi TV: ${st.optString("appVersion")}")
            }
        }

        today?.let { t ->
            InfoCard {
                Text("Jadwal hari ini di TV", fontWeight = FontWeight.Bold)
                Text(t.optJSONObject("date")?.optString("masehi") ?: "")
                Text(t.optJSONObject("date")?.optString("hijri") ?: "")
                val arr = t.optJSONArray("prayers") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val p = arr.getJSONObject(i)
                    Row(Modifier.fillMaxWidth()) {
                        Text(p.optString("name"), Modifier.width(120.dp))
                        Text(p.optString("time"), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        HorizontalDivider()
        OutlinedButton(onClick = {
            s.forgetTv()
        }, Modifier.fillMaxWidth()) { Text("Lupakan TV ini (pasangkan ulang)") }
    }
}
