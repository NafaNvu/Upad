package nafa.nekolabs.nekopad

import android.content.Context
import android.net.wifi.WifiManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * Deteksi otomatis dengan NekoPad PC di jaringan yang sama.
 * HP mengumumkan diri (UDP broadcast 26763); PC yang menekan "Sambungkan" mengirim permintaan ke port 26764.
 */
class PcLink(
    private val ctx: Context,
    private val name: String,
    private val devId: String,
    private val onRequest: (ip: String, pin: String, port: Int, pcName: String, pcId: String) -> Unit
) {
    @Volatile private var running = false
    private var rx: DatagramSocket? = null

    fun start() {
        if (running) return
        running = true
        Thread {
            try {
                val s = DatagramSocket(null)
                s.reuseAddress = true
                s.bind(InetSocketAddress(LISTEN_PORT))
                rx = s
                val buf = ByteArray(256)
                while (running) {
                    val p = DatagramPacket(buf, buf.size)
                    s.receive(p)
                    val t = String(p.data, 0, p.length, Charsets.UTF_8)
                    // NEKOPAD-CONNECT|pin|port|pcname|pcid
                    val parts = t.split("|")
                    if (parts.size >= 4 && parts[0] == "NEKOPAD-CONNECT") {
                        val port = parts[2].toIntOrNull() ?: continue
                        if (parts[1].length != 6) continue
                        onRequest(p.address.hostAddress ?: continue, parts[1], port, parts[3], if (parts.size > 4) parts[4] else "")
                    }
                }
            } catch (_: Exception) {
            }
        }.start()
        Thread {
            try {
                DatagramSocket().use { ds ->
                    ds.broadcast = true
                    val msg = ("NEKOPAD-PHONE|" + name + "|" + devId).toByteArray(Charsets.UTF_8)
                    while (running) {
                        for (addr in targets()) {
                            try { ds.send(DatagramPacket(msg, msg.size, addr, ANNOUNCE_PORT)) } catch (_: Exception) {}
                        }
                        Thread.sleep(2000)
                    }
                }
            } catch (_: Exception) {
            }
        }.start()
    }

    @Suppress("DEPRECATION")
    private fun targets(): List<InetAddress> {
        val list = ArrayList<InetAddress>()
        try { list.add(InetAddress.getByName("255.255.255.255")) } catch (_: Exception) {}
        try {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val di = wm.dhcpInfo
            if (di != null && di.ipAddress != 0 && di.netmask != 0) {
                val b = (di.ipAddress and di.netmask) or di.netmask.inv()
                list.add(InetAddress.getByAddress(byteArrayOf(
                    (b and 0xFF).toByte(), ((b shr 8) and 0xFF).toByte(),
                    ((b shr 16) and 0xFF).toByte(), ((b shr 24) and 0xFF).toByte())))
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun stop() {
        running = false
        try { rx?.close() } catch (_: Exception) {}
        rx = null
    }

    companion object {
        const val ANNOUNCE_PORT = 26763
        const val LISTEN_PORT = 26764
    }
}
