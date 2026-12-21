package nafa.nekolabs.nekopad

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/** Menjalankan penerima di latar belakang supaya tetap hidup saat game dibuka. */
class HostService : Service() {

    var server: HostServer? = null
        private set
    private val rootPads = arrayOfNulls<RootPad>(HostServer.MAX)
    @Volatile var rootFailed = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        inst = this
        val prefs = getSharedPreferences("nekopad", Context.MODE_PRIVATE)
        var hid = prefs.getString("hostid", null)
        if (hid == null) {
            hid = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
            prefs.edit().putString("hostid", hid).apply()
        }
        val name = (Build.MODEL ?: "HP").take(30).replace("|", " ")
        server = HostServer(name, hid, { slot, f -> onFrame(slot, f) }, { slot, on -> onSlot(slot, on) }).also { it.start() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("host", "NekoPad Host", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "host")
            .setContentTitle("NekoPad Host aktif")
            .setContentText("Menerima input dari HP controller")
            .setSmallIcon(R.drawable.ic_launcher)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
        return START_STICKY
    }

    private fun rootMode() = getSharedPreferences("nekopad", Context.MODE_PRIVATE).getInt("hostmode", 0) == 1

    private fun onFrame(slot: Int, f: ByteArray) {
        if (rootMode()) {
            var p = rootPads[slot]
            if (p == null) {
                p = RootPad(this, slot)
                if (p.start()) { rootPads[slot] = p; rootFailed = false } else { rootFailed = true; return }
            }
            p.send(f)
        } else {
            NekoAccessService.inst?.onReport(slot, f)
        }
    }

    private fun onSlot(slot: Int, connected: Boolean) {
        if (!connected) {
            rootPads[slot]?.close()
            rootPads[slot] = null
            NekoAccessService.inst?.clearSlot(slot)
        }
    }

    override fun onDestroy() {
        inst = null
        server?.stop()
        for (i in rootPads.indices) { rootPads[i]?.close(); rootPads[i] = null }
        super.onDestroy()
    }

    companion object {
        @Volatile var inst: HostService? = null
    }
}
