package nafa.nekolabs.nekopad

/** ID tombol logis (bit di report HID). */
object Btn {
    const val S = 0      // bawah  (A / X / B-Nintendo)
    const val E = 1      // kanan  (B / O / A-Nintendo)
    const val W = 2      // kiri   (X / kotak / Y-Nintendo)
    const val N = 3      // atas   (Y / segitiga / X-Nintendo)
    const val L1 = 4
    const val R1 = 5
    const val SELECT = 6
    const val START = 7
    const val L3 = 8
    const val R3 = 9
    const val HOME = 10
    const val SHARE = 11
    const val L2 = 12    // trigger analog (digital di layar)
    const val R2 = 13
}

/** Report 9 byte: 2 byte tombol, 1 byte hat, 4 byte stick (signed), 2 byte trigger. */
class PadState {
    var buttons = 0
    var hat = 8
    var lx = 0; var ly = 0; var rx = 0; var ry = 0
    var lt = 0; var rt = 0

    fun toReport(): ByteArray = byteArrayOf(
        (buttons and 0xFF).toByte(),
        ((buttons shr 8) and 0xFF).toByte(),
        (hat and 0x0F).toByte(),
        lx.toByte(), ly.toByte(), rx.toByte(), ry.toByte(),
        lt.toByte(), rt.toByte()
    )
}
