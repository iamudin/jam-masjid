package id.jammasjid.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Membuka Jam Masjid otomatis setelah TV menyala. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == "android.intent.action.QUICKBOOT_POWERON") {
            val start = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { context.startActivity(start) } catch (_: Exception) { }
        }
    }
}
