package nafa.nekolabs.nekopad

import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Kirim report 9 byte lewat TCP ke program penerima di PC.
 * Mode kabel: `adb reverse tcp:26760 tcp:26760` lalu host = 127.0.0.1,
 * atau USB tethering / Wi-Fi dengan IP PC.
 */
class NetSender(private val onStatus: (String) -> Unit) {
    @Volatile var devId: String = ""
    private val exec = Executors.newSingleThreadExecutor()
    private val pending = AtomicReference<ByteArray?>(null)
    private val scheduled = AtomicBoolean(false)
    private var socket: Socket? = null
    private var out: OutputStream? = null
    @Volatile private var connected = false

    /** Sambung ke PC. Coba tiap alamat di [hosts] berurutan; PIN 6 digit dari layar PC / QR. */
    fun connect(hosts: List<String>, port: Int, pin: String) {
        exec.execute {
            closeNow()
            var lastErr = ""
            for (host in hosts) {
                onStatus("Net: menyambung ke $host:$port...")
                var s: Socket? = null
                try {
                    s = Socket()
                    s.tcpNoDelay = true
                    s.connect(InetSocketAddress(host, port), 3000)
                    s.soTimeout = 4000
                    val o = s.getOutputStream()
                    val idb = devId.toByteArray(Charsets.US_ASCII)
                    o.write(("NP2" + pin).toByteArray(Charsets.US_ASCII) + byteArrayOf(idb.size.toByte()) + idb)
                    o.flush()
                    val ans = s.getInputStream().read()
                    if (ans != 1) {
                        s.close()
                        onStatus(when (ans) {
                            2 -> "Net: terlalu banyak salah, tunggu 1 menit"
                            3 -> "Net: PC penuh (4 pemain sudah terhubung)"
                            4 -> "Net: driver gamepad di PC belum siap"
                            else -> "Net: PIN salah / QR kedaluwarsa, pindai ulang"
                        })
                        return@execute
                    }
                    val slot = s.getInputStream().read()
                    s.soTimeout = 0
                    socket = s
                    out = o
                    connected = true
                    onStatus("Net: terhubung ke $host (Pemain $slot)")
                    return@execute
                } catch (e: Exception) {
                    try { s?.close() } catch (_: Exception) {}
                    lastErr = host + ": " + (e.message ?: e.javaClass.simpleName)
                }
            }
            connected = false
            onStatus("Net: gagal ($lastErr). Cek Wi-Fi sama & izinkan NekoPad PC di firewall")
        }
    }

    /** Cari receiver di jaringan yang sama (broadcast UDP). Hasil: pasangan (ip, nama PC). */
    fun discover(port: Int, done: (List<Pair<String, String>>) -> Unit) {
        Thread {
            val found = LinkedHashMap<String, String>()
            try {
                DatagramSocket().use { ds ->
                    ds.broadcast = true
                    ds.soTimeout = 600
                    val msg = "NEKOPAD?".toByteArray(Charsets.US_ASCII)
                    ds.send(DatagramPacket(msg, msg.size, InetAddress.getByName("255.255.255.255"), port))
                    val end = System.currentTimeMillis() + 2000
                    val buf = ByteArray(128)
                    while (System.currentTimeMillis() < end) {
                        try {
                            val p = DatagramPacket(buf, buf.size)
                            ds.receive(p)
                            val t = String(p.data, 0, p.length, Charsets.US_ASCII)
                            if (t.startsWith("NEKOPAD!")) {
                                found[p.address.hostAddress ?: continue] = t.substring(8).ifEmpty { "PC" }
                            }
                        } catch (_: SocketTimeoutException) {
                        }
                    }
                }
            } catch (_: Exception) {
            }
            done(found.map { it.key to it.value })
        }.start()
    }

    fun disconnect() {
        exec.execute {
            closeNow()
            onStatus("Net: putus")
        }
    }

    fun send(report: ByteArray) {
        if (!connected) return
        pending.set(report)
        if (scheduled.compareAndSet(false, true)) {
            exec.execute {
                scheduled.set(false)
                val r = pending.getAndSet(null) ?: return@execute
                try {
                    out?.write(r)
                    out?.flush()
                } catch (e: Exception) {
                    closeNow()
                    onStatus("Net: terputus")
                }
            }
        }
    }

    private fun closeNow() {
        connected = false
        try { socket?.close() } catch (_: Exception) {}
        socket = null
        out = null
    }
}
