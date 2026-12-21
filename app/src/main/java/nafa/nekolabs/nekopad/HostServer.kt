package nafa.nekolabs.nekopad

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/** Penerima di HP "host": sama seperti NekoPad PC, sampai 4 HP controller. */
class HostServer(
    private val hostName: String,
    val hostId: String,
    private val onFrame: (slot: Int, frame: ByteArray) -> Unit,
    private val onSlot: (slot: Int, connected: Boolean) -> Unit
) {
    class Slot {
        @Volatile var conn: Socket? = null
        @Volatile var ip = ""
        @Volatile var dev = ""
    }

    val slots = Array(MAX) { Slot() }
    @Volatile var pin: String = newPin()
    @Volatile var lastError: String = ""
    class PhoneInfo(val name: String, val seen: Long, val dev: String)
    val phones = ConcurrentHashMap<String, PhoneInfo>()
    private val fails = ConcurrentHashMap<String, Pair<Int, Long>>()
    private val lock = Any()
    @Volatile private var running = false
    private var tcp: ServerSocket? = null
    private val sockets = ArrayList<DatagramSocket>()

    fun newPin(): String = String.format("%06d", SecureRandom().nextInt(1_000_000))

    fun renewPin() { pin = newPin() }

    fun start() {
        if (running) return
        running = true
        Thread { tcpLoop() }.start()
        Thread { udpLoop(DISCOVERY_PORT) { s, p, data -> discovery(s, p, data) } }.start()
        Thread { udpLoop(PHONE_ANNOUNCE_PORT) { _, p, data -> announce(p, data) } }.start()
    }

    fun stop() {
        running = false
        try { tcp?.close() } catch (_: Exception) {}
        synchronized(sockets) { sockets.forEach { try { it.close() } catch (_: Exception) {} }; sockets.clear() }
        for (s in slots) try { s.conn?.close() } catch (_: Exception) {}
    }

    // ---- UDP ----
    private fun udpLoop(port: Int, handle: (DatagramSocket, DatagramPacket, String) -> Unit) {
        try {
            val s = DatagramSocket(null)
            s.reuseAddress = true
            s.bind(InetSocketAddress(port))
            synchronized(sockets) { sockets.add(s) }
            val buf = ByteArray(256)
            while (running) {
                val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                handle(s, p, String(p.data, 0, p.length, Charsets.UTF_8))
            }
        } catch (_: Exception) {
        }
    }

    private fun discovery(s: DatagramSocket, p: DatagramPacket, data: String) {
        if (data == "NEKOPAD?") {
            val r = ("NEKOPAD!" + hostName).toByteArray(Charsets.UTF_8)
            s.send(DatagramPacket(r, r.size, p.address, p.port))
        }
    }

    private fun announce(p: DatagramPacket, data: String) {
        if (!data.startsWith("NEKOPAD-PHONE|")) return
        val parts = data.split("|")
        val ip = p.address.hostAddress ?: return
        phones[ip] = PhoneInfo(parts.getOrElse(1) { "HP" }.take(30), System.currentTimeMillis(), parts.getOrElse(2) { "" })
    }

    /** Daftar (ip, nama, nomor pemain atau 0). */
    fun phoneList(): List<Triple<String, String, Int>> {
        val now = System.currentTimeMillis()
        val out = ArrayList<Triple<String, String, Int>>()
        for ((ip, info) in phones) {
            if (now - info.seen > 7000) { phones.remove(ip); continue }
            var no = 0
            for ((i, s) in slots.withIndex()) {
                if (s.conn != null && (s.dev == info.dev && info.dev.isNotEmpty() || s.ip == ip)) no = i + 1
            }
            out.add(Triple(ip, info.name, no))
        }
        return out.sortedBy { it.first }
    }

    fun requestPhone(ip: String) {
        Thread {
            try {
                DatagramSocket().use { ds ->
                    val msg = "NEKOPAD-CONNECT|$pin|$PORT|${hostName.replace("|", " ")}|$hostId".toByteArray(Charsets.UTF_8)
                    ds.send(DatagramPacket(msg, msg.size, java.net.InetAddress.getByName(ip), PHONE_LISTEN_PORT))
                }
            } catch (_: Exception) {
            }
        }.start()
    }

    // ---- TCP ----
    private fun tcpLoop() {
        try {
            val s = ServerSocket()
            s.reuseAddress = true
            s.bind(InetSocketAddress(PORT))
            tcp = s
            while (running) {
                val c = s.accept()
                Thread { handle(c) }.start()
            }
        } catch (e: Exception) {
            if (running) lastError = "Port $PORT tidak bisa dipakai: " + (e.message ?: "")
        }
    }

    private fun readExact(c: Socket, n: Int): ByteArray {
        val b = ByteArray(n)
        var got = 0
        val ins = c.getInputStream()
        while (got < n) {
            val r = ins.read(b, got, n - got)
            if (r < 0) throw java.io.IOException("closed")
            got += r
        }
        return b
    }

    private fun handle(c: Socket) {
        val ip = c.inetAddress.hostAddress ?: ""
        var idx = -1
        try {
            c.tcpNoDelay = true
            c.soTimeout = 5000
            val (count, until) = fails[ip] ?: Pair(0, 0L)
            val out = c.getOutputStream()
            if (count >= MAX_FAILS && System.currentTimeMillis() < until) {
                out.write(2); c.close(); return
            }
            val head = readExact(c, 9)
            var dev = ip
            if (head[0] == 'N'.code.toByte() && head[1] == 'P'.code.toByte() && head[2] == '2'.code.toByte()) {
                val n = readExact(c, 1)[0].toInt() and 0xFF
                if (n > 40) { c.close(); return }
                if (n > 0) dev = String(readExact(c, n), Charsets.US_ASCII)
            }
            c.soTimeout = 0
            val given = String(head, 3, 6, Charsets.US_ASCII)
            if (head[0] != 'N'.code.toByte() || !java.security.MessageDigest.isEqual(given.toByteArray(), pin.toByteArray())) {
                fails[ip] = Pair(count + 1, System.currentTimeMillis() + LOCK_MS)
                out.write(0); c.close(); return
            }
            fails.remove(ip)
            var old: Socket? = null
            synchronized(lock) {
                idx = slots.indexOfFirst { it.conn != null && it.dev == dev }
                if (idx < 0) idx = slots.indexOfFirst { it.conn == null }
                if (idx >= 0) {
                    old = slots[idx].conn
                    slots[idx].conn = c
                    slots[idx].ip = ip
                    slots[idx].dev = dev
                }
            }
            if (idx < 0) { out.write(3); c.close(); return }
            try { old?.close() } catch (_: Exception) {}
            out.write(byteArrayOf(1, (idx + 1).toByte()))
            out.flush()
            onSlot(idx, true)

            val ins = c.getInputStream()
            val buf = ByteArray(256)
            var have = 0
            while (true) {
                val r = ins.read(buf, have, buf.size - have)
                if (r < 0) break
                have += r
                var off = 0
                while (have - off >= FRAME) {
                    onFrame(idx, buf.copyOfRange(off, off + FRAME))
                    off += FRAME
                }
                if (off > 0) { System.arraycopy(buf, off, buf, 0, have - off); have -= off }
            }
        } catch (_: Exception) {
        } finally {
            try { c.close() } catch (_: Exception) {}
            if (idx >= 0) {
                var mine = false
                synchronized(lock) {
                    if (slots[idx].conn === c) {
                        slots[idx].conn = null; slots[idx].ip = ""; slots[idx].dev = ""
                        mine = true
                    }
                }
                if (mine) onSlot(idx, false)
            }
        }
    }

    companion object {
        const val PORT = 26760
        const val DISCOVERY_PORT = 26761
        const val PHONE_ANNOUNCE_PORT = 26763
        const val PHONE_LISTEN_PORT = 26764
        const val MAX = 4
        const val FRAME = 9
        const val MAX_FAILS = 5
        const val LOCK_MS = 60_000L

        fun localIps(): List<String> {
            val out = ArrayList<String>()
            try {
                for (ni in NetworkInterface.getNetworkInterfaces()) {
                    if (!ni.isUp || ni.isLoopback) continue
                    for (a in ni.inetAddresses) {
                        val h = a.hostAddress ?: continue
                        if (a is java.net.Inet4Address && !h.startsWith("169.254.")) out.add(h)
                    }
                }
            } catch (_: Exception) {
            }
            return out
        }
    }
}
