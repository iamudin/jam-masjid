package id.jammasjid.remote

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

class AppState(val context: Context) {
    private val prefs = context.getSharedPreferences("jam_masjid_remote", Context.MODE_PRIVATE)

    var cfg by mutableStateOf(prefs.getString("cfg", null)?.let { TvConfig.parse(it) })
        private set
    /** "direct" = Wi-Fi Direct TV, "lan" = HP & TV di Wi-Fi yang sama */
    var mode by mutableStateOf(prefs.getString("mode", "direct") ?: "direct")
        private set
    var connected by mutableStateOf(false)
    var connectionMessage by mutableStateOf("Belum tersambung")
    var busy by mutableStateOf<String?>(null)
    var progressText by mutableStateOf("")

    val snack = SnackbarHostState()

    fun saveConfig(c: TvConfig) {
        cfg = c
        prefs.edit().putString("cfg", c.toJson()).apply()
    }

    fun changeMode(m: String) {
        mode = m
        connected = false
        prefs.edit().putString("mode", m).apply()
    }

    fun forgetTv() {
        DirectLink.disconnect(context)
        cfg = null
        connected = false
        connectionMessage = "Belum tersambung"
        prefs.edit().remove("cfg").apply()
    }

    fun client(): TvClient {
        val c = cfg ?: throw IOException("Belum ada TV. Pindai QR di layar TV terlebih dahulu.")
        return TvClient(c, mode)
    }

    /** Jalankan pekerjaan jaringan di background, tampilkan error di snackbar. */
    fun run(scope: CoroutineScope, label: String = "Memproses...", block: suspend () -> Unit) {
        scope.launch {
            busy = label
            var error: String? = null
            try {
                block()
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            } finally {
                busy = null
                progressText = ""
            }
            error?.let { toast(it) }
        }
    }

    suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun toast(msg: String) {
        uiScope.launch {
            snack.currentSnackbarData?.dismiss()
            snack.showSnackbar(msg)
        }
    }
}
