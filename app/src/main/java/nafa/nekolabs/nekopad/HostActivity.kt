package nafa.nekolabs.nekopad

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

/** NekoPad Host: HP ini menerima input dari HP lain (sampai 4), mirip NekoPad PC. */
class HostActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var info: TextView
    private lateinit var slotsView: TextView
    private lateinit var status: TextView
    private lateinit var qr: ImageView
    private lateinit var phoneBox: LinearLayout
    private var lastPhones = ""
    private var lastQr = ""
    private val prefs by lazy { getSharedPreferences("nekopad", MODE_PRIVATE) }

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            ui.postDelayed(this, 1000)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        }
        startForegroundService(Intent(this, HostService::class.java))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(36), dp(20), dp(20))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        root.addView(TextView(this).apply { text = "NekoPad Host"; textSize = 22f; gravity = Gravity.CENTER })
        root.addView(TextView(this).apply {
            text = "HP ini menerima input dari HP lain (sampai 4). Di HP controller: NekoPad, tap menu lalu Pindai QR ini, atau pilih HP ini dari deteksi otomatis."
            textSize = 12f; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(6))
        })
        qr = ImageView(this)
        root.addView(qr, LinearLayout.LayoutParams(dp(240), dp(240)))
        info = TextView(this).apply { textSize = 14f; gravity = Gravity.CENTER; typeface = android.graphics.Typeface.MONOSPACE }
        root.addView(info)
        root.addView(Button(this).apply {
            text = "QR / PIN baru"
            setOnClickListener { HostService.inst?.server?.renewPin(); refresh() }
        })
        slotsView = TextView(this).apply { textSize = 14f; setPadding(0, dp(8), 0, dp(8)) }
        root.addView(slotsView)
        status = TextView(this).apply { textSize = 13f; setPadding(0, 0, 0, dp(8)) }
        root.addView(status)

        root.addView(TextView(this).apply { text = "Cara menghasilkan gamepad di HP ini"; textSize = 16f; setPadding(0, dp(8), 0, dp(4)) })
        val rg = RadioGroup(this)
        val r0 = RadioButton(this).apply { text = "Tanpa root: tekan titik layar (Aksesibilitas)"; id = 100 }
        val r1 = RadioButton(this).apply { text = "Root: gamepad virtual asli (uinput)"; id = 101 }
        rg.addView(r0); rg.addView(r1)
        rg.check(if (prefs.getInt("hostmode", 0) == 1) 101 else 100)
        rg.setOnCheckedChangeListener { _, id -> prefs.edit().putInt("hostmode", if (id == 101) 1 else 0).apply() }
        root.addView(rg)

        root.addView(Button(this).apply {
            text = "Aktifkan Aksesibilitas NekoPad"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                Toast.makeText(this@HostActivity, "Pilih NekoPad lalu aktifkan", Toast.LENGTH_LONG).show()
            }
        })
        val slotSp = Spinner(this)
        slotSp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf("Pemain 1", "Pemain 2", "Pemain 3", "Pemain 4"))
        root.addView(slotSp)
        root.addView(Button(this).apply {
            text = "Atur titik tombol (buka game, geser penanda)"
            setOnClickListener {
                val svc = NekoAccessService.inst
                if (svc == null) {
                    Toast.makeText(this@HostActivity, "Aktifkan Aksesibilitas dulu", Toast.LENGTH_LONG).show()
                } else {
                    svc.showEditor(slotSp.selectedItemPosition)
                    Toast.makeText(this@HostActivity, "Buka game-nya, lalu geser penanda ke tombol layar", Toast.LENGTH_LONG).show()
                    moveTaskToBack(true)
                }
            }
        })
        root.addView(Button(this).apply {
            text = "Cek root"
            setOnClickListener {
                Thread {
                    val ok = RootPad.checkRoot()
                    val helper = RootPad.hasHelper(this@HostActivity)
                    runOnUiThread {
                        Toast.makeText(this@HostActivity,
                            (if (ok) "Root OK" else "Root tidak tersedia / ditolak") + (if (helper) "" else ", helper uinput tidak ikut ter-build"),
                            Toast.LENGTH_LONG).show()
                    }
                }.start()
            }
        })

        root.addView(TextView(this).apply { text = "HP controller terdeteksi"; textSize = 16f; setPadding(0, dp(12), 0, dp(4)) })
        phoneBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(phoneBox)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        ui.post(tick)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(tick)
    }

    private fun qrBitmap(text: String): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 480, 480)
        val bmp = Bitmap.createBitmap(m.width, m.height, Bitmap.Config.ARGB_8888)
        for (x in 0 until m.width) for (y in 0 until m.height) bmp.setPixel(x, y, if (m.get(x, y)) Color.BLACK else Color.WHITE)
        return bmp
    }

    private fun refresh() {
        val svc = HostService.inst
        val server = svc?.server
        if (server == null) {
            info.text = "Memulai..."
            return
        }
        val ips = HostServer.localIps()
        val payload = "nekopad://v1?h=${ips.joinToString(",")}&p=${HostServer.PORT}&pin=${server.pin}"
        if (payload != lastQr) {
            lastQr = payload
            qr.setImageBitmap(qrBitmap(payload))
        }
        info.text = "PIN ${server.pin}  Port ${HostServer.PORT}\nIP: " + (if (ips.isEmpty()) "(tidak ada jaringan)" else ips.joinToString(", "))
        slotsView.text = server.slots.withIndex().joinToString("\n") { (i, s) ->
            "Pemain ${i + 1}: " + (if (s.conn != null) "terhubung (${s.ip})" else "kosong")
        }
        val root = prefs.getInt("hostmode", 0) == 1
        status.text = when {
            server.lastError.isNotEmpty() -> server.lastError
            root && svc.rootFailed -> "Root gagal dijalankan (HP belum root / izin su ditolak / helper tidak ada)"
            root -> "Mode root aktif"
            NekoAccessService.inst == null -> "Aksesibilitas belum aktif (perlu untuk mode tanpa root)"
            else -> "Mode tanpa root aktif"
        }

        val phones = server.phoneList()
        val sig = phones.joinToString("|") { it.first + it.second + it.third }
        if (sig != lastPhones) {
            lastPhones = sig
            phoneBox.removeAllViews()
            if (phones.isEmpty()) {
                phoneBox.addView(TextView(this).apply { text = "(belum ada, buka NekoPad di HP controller, satu Wi-Fi)"; textSize = 12f })
            }
            for ((ip, name, no) in phones) {
                phoneBox.addView(Button(this).apply {
                    text = "$name ($ip)" + if (no > 0) "  [Pemain $no]" else ""
                    isAllCaps = false
                    setOnClickListener {
                        if (no > 0) Toast.makeText(this@HostActivity, "Sudah terhubung (Pemain $no)", Toast.LENGTH_SHORT).show()
                        else { server.requestPhone(ip); Toast.makeText(this@HostActivity, "Permintaan dikirim, izinkan di HP controller", Toast.LENGTH_LONG).show() }
                    }
                })
            }
        }
    }
}
