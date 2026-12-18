package id.jammasjid.tv

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Handler
import android.os.Looper

/**
 * TV membuat jaringan Wi-Fi Direct sendiri (Group Owner) dengan nama & password tetap.
 * HP cukup menyambung seperti ke hotspot biasa: tanpa router, tanpa internet.
 * Alamat TV di jaringan ini selalu 192.168.49.1.
 */
class P2pHost(private val context: Context, private val store: Store, private val onStatus: (String) -> Unit) {

    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager?
    private var channel: WifiP2pManager.Channel? = null
    private val handler = Handler(Looper.getMainLooper())
    private var stopped = false
    private var retries = 0

    val ssid get() = store.settings.optString("p2pSsid")
    val pass get() = store.settings.optString("p2pPass")

    @SuppressLint("MissingPermission")
    fun start() {
        stopped = false
        val mgr = manager
        if (mgr == null) {
            onStatus("Perangkat ini tidak mendukung Wi-Fi Direct. Gunakan mode Wi-Fi yang sama (LAN).")
            return
        }
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager?
        if (wifi != null && !wifi.isWifiEnabled) {
            onStatus("Wi-Fi TV mati. Nyalakan Wi-Fi di Pengaturan TV (tidak perlu tersambung ke jaringan apa pun).")
            retryLater()
            return
        }
        val ch = channel ?: mgr.initialize(context, Looper.getMainLooper()) {
            channel = null
            if (!stopped) retryLater()
        }.also { channel = it }

        onStatus("Menyiapkan jaringan $ssid ...")
        try {
            mgr.requestGroupInfo(ch) { group ->
                when {
                    group != null && group.isGroupOwner && group.networkName == ssid ->
                        onStatus("Siap • Jaringan: $ssid")
                    group != null -> mgr.removeGroup(ch, listener({ createGroup(mgr, ch) }, { createGroup(mgr, ch) }))
                    else -> createGroup(mgr, ch)
                }
            }
        } catch (e: SecurityException) {
            onStatus("Izin perangkat sekitar / lokasi belum diberikan.")
        }
    }

    @SuppressLint("MissingPermission")
    private fun createGroup(mgr: WifiP2pManager, ch: WifiP2pManager.Channel) {
        val config = WifiP2pConfig.Builder()
            .setNetworkName(ssid)
            .setPassphrase(pass)
            .enablePersistentMode(false)
            .setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_2GHZ)
            .build()
        try {
            mgr.createGroup(ch, config, listener(
                { retries = 0; onStatus("Siap • Jaringan: $ssid") },
                { reason ->
                    onStatus("Gagal membuat jaringan Wi-Fi Direct (kode $reason). Mencoba lagi...")
                    retryLater()
                }
            ))
        } catch (e: SecurityException) {
            onStatus("Izin perangkat sekitar / lokasi belum diberikan.")
        }
    }

    private fun retryLater() {
        if (stopped) return
        retries++
        handler.postDelayed({ if (!stopped) start() }, (5000L * retries).coerceAtMost(60_000L))
    }

    private fun listener(ok: () -> Unit, fail: (Int) -> Unit) = object : WifiP2pManager.ActionListener {
        override fun onSuccess() = ok()
        override fun onFailure(reason: Int) = fail(reason)
    }

    fun stop() {
        stopped = true
        handler.removeCallbacksAndMessages(null)
        val ch = channel ?: return
        try { manager?.removeGroup(ch, null) } catch (_: Exception) {}
    }
}
