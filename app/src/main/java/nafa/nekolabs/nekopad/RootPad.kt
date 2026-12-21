package nafa.nekolabs.nekopad

import android.content.Context
import java.io.File
import java.io.OutputStream

/** Gamepad virtual asli lewat root: menjalankan helper uinput sebagai root dan menyuapinya report. */
class RootPad(private val ctx: Context, private val slot: Int) {
    private var proc: Process? = null
    private var out: OutputStream? = null

    fun start(): Boolean {
        val path = ctx.applicationInfo.nativeLibraryDir + "/libnekouinput.so"
        if (!File(path).exists()) return false
        return try {
            val p = ProcessBuilder("su", "-c", "$path ${slot + 1}").redirectErrorStream(true).start()
            proc = p
            out = p.outputStream
            true
        } catch (_: Exception) {
            false
        }
    }

    fun send(frame: ByteArray) {
        try {
            out?.write(frame)
            out?.flush()
        } catch (_: Exception) {
        }
    }

    fun close() {
        try { out?.close() } catch (_: Exception) {}
        try { proc?.destroy() } catch (_: Exception) {}
        out = null
        proc = null
    }

    companion object {
        fun hasHelper(ctx: Context) = File(ctx.applicationInfo.nativeLibraryDir + "/libnekouinput.so").exists()

        fun checkRoot(): Boolean = try {
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
            val txt = p.inputStream.bufferedReader().readText()
            p.waitFor()
            txt.contains("uid=0")
        } catch (_: Exception) {
            false
        }
    }
}
