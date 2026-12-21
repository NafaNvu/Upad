package nafa.nekolabs.nekopad

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.google.zxing.integration.android.IntentIntegrator

class MainActivity : Activity() {

    private lateinit var pad: GamepadView
    private lateinit var hid: HidBluetooth
    private lateinit var net: NetSender
    private val prefs by lazy { getSharedPreferences("nekopad", MODE_PRIVATE) }

    private var btStatus = "BT: mati"
    private var netStatus = "Net: putus"
    private var afterPerm: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLogger()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        pad = GamepadView(this)
        pad.skin = Skins.all[prefs.getInt("skin", 3).coerceIn(0, Skins.all.size - 1)]
        pad.haptics = prefs.getBoolean("haptics", true)
        setContentView(pad)

        hid = HidBluetooth(this) { s -> runOnUiThread { btStatus = s; refreshStatus() } }
        net = NetSender { s -> runOnUiThread { netStatus = s; refreshStatus() } }

        pad.onReport = { r -> hid.send(r); net.send(r) }
        pad.onMenu = { showMenu() }
        refreshStatus()
        showLastCrash()
    }

    private fun installCrashLogger() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = java.io.StringWriter()
                e.printStackTrace(java.io.PrintWriter(sw))
                java.io.File(filesDir, "crash.txt").writeText(
                    "Android " + Build.VERSION.RELEASE + " (" + Build.MODEL + ")\n" + sw.toString().take(6000)
                )
            } catch (_: Exception) {
            }
            prev?.uncaughtException(t, e)
        }
    }

    private fun showLastCrash() {
        val f = java.io.File(filesDir, "crash.txt")
        if (!f.exists()) return
        val txt = try { f.readText() } catch (_: Exception) { return }
        f.delete()
        AlertDialog.Builder(this)
            .setTitle("App sempat crash")
            .setMessage(txt)
            .setPositiveButton("Salin") { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("crash", txt))
                Toast.makeText(this, "Disalin, kirim ke Claude", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        hid.stop()
        net.disconnect()
    }

    private fun refreshStatus() {
        pad.status = btStatus + "\n" + netStatus
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun withBtPerms(then: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 31) {
            val need = listOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_SCAN
            ).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (need.isNotEmpty()) {
                afterPerm = then
                requestPermissions(need.toTypedArray(), 1)
                return
            }
        }
        then()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val res = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (res != null) {
            val txt = res.contents
            if (txt != null) handleQr(txt)
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    private fun handleQr(txt: String) {
        // nekopad://v1?h=ip1,ip2&p=26760&pin=123456
        try {
            val u = android.net.Uri.parse(txt)
            if (u.scheme != "nekopad") throw IllegalArgumentException()
            val hosts = (u.getQueryParameter("h") ?: "").split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val port = u.getQueryParameter("p")?.toIntOrNull() ?: 26760
            val pin = u.getQueryParameter("pin") ?: ""
            if (hosts.isEmpty() || pin.length != 6) throw IllegalArgumentException()
            prefs.edit().putString("host", hosts[0]).putString("port", port.toString()).apply()
            net.connect(hosts, port, pin)
        } catch (e: Exception) {
            Toast.makeText(this, "QR bukan dari NekoPad PC", Toast.LENGTH_LONG).show()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1) {
            val cb = afterPerm
            afterPerm = null
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) cb?.invoke()
            else Toast.makeText(this, "Izin Bluetooth diperlukan", Toast.LENGTH_LONG).show()
        }
    }

    private fun label(t: String, size: Float = 14f, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = t
            textSize = size
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(10), 0, dp(4))
        }

    private fun showMenu() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }

        // skin
        root.addView(label("Model stick", 16f, true))
        val spinner = Spinner(this)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, Skins.all.map { it.name })
        spinner.setSelection(Skins.all.indexOf(pad.skin), false)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (Skins.all[pos] !== pad.skin) {
                    pad.skin = Skins.all[pos]
                    prefs.edit().putInt("skin", pos).apply()
                }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        root.addView(spinner)

        val hap = CheckBox(this).apply { text = "Getar saat tombol ditekan"; isChecked = pad.haptics }
        hap.setOnCheckedChangeListener { _, on -> pad.haptics = on; prefs.edit().putBoolean("haptics", on).apply() }
        root.addView(hap)

        // bluetooth
        root.addView(label("Bluetooth", 16f, true))
        root.addView(label("HP jadi gamepad Bluetooth. Aktifkan, buat terlihat, lalu pasangkan dari PC/HP/TV tujuan (cari \"NekoPad\" atau nama HP ini).", 12f))
        root.addView(Button(this).apply {
            text = "1. Aktifkan Bluetooth HID"
            setOnClickListener { withBtPerms { hid.start() } }
        })
        root.addView(Button(this).apply {
            text = "2. Jadikan terlihat (2 menit)"
            setOnClickListener {
                withBtPerms {
                    startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                        .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120))
                }
            }
        })
        root.addView(label("Atau sambung ke perangkat yang sudah terpasang:", 12f))
        val devBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(devBox)
        root.addView(Button(this).apply {
            text = "Tampilkan perangkat terpasang"
            setOnClickListener {
                withBtPerms {
                    devBox.removeAllViews()
                    val list = hid.bonded()
                    if (list.isEmpty()) devBox.addView(label("(tidak ada)", 12f))
                    for (d in list) {
                        devBox.addView(Button(this@MainActivity).apply {
                            text = d.name ?: d.address
                            setOnClickListener { hid.connect(d) }
                        })
                    }
                }
            }
        })

        // wifi / kabel
        root.addView(label("Wi-Fi / Kabel USB (ke PC)", 16f, true))
        root.addView(Button(this).apply {
            text = "Pindai QR dari NekoPad PC"
            setOnClickListener {
                IntentIntegrator(this@MainActivity)
                    .setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
                    .setPrompt("Arahkan ke QR di program NekoPad PC")
                    .setBeepEnabled(false)
                    .setOrientationLocked(false)
                    .initiateScan()
            }
        })
        root.addView(label("Cara mudah: buka NekoPad PC di komputer, lalu tap Pindai QR (HP dan PC satu Wi-Fi). Sampai 4 HP bisa nyambung ke 1 PC.\nManual: isi IP dan PIN dari layar NekoPad PC. Kabel USB: jalankan adb reverse tcp:26760 tcp:26760, host 127.0.0.1.", 12f))
        val host = EditText(this).apply {
            hint = "Host / IP PC"
            setText(prefs.getString("host", ""))
            setSingleLine()
        }
        val port = EditText(this).apply {
            hint = "Port"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(prefs.getString("port", "26760"))
            setSingleLine()
        }
        val pin = EditText(this).apply {
            hint = "PIN 6 digit"
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(android.text.InputFilter.LengthFilter(6))
            setSingleLine()
        }
        val pcBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(Button(this).apply {
            text = "Cari PC di jaringan Wi-Fi"
            setOnClickListener {
                pcBox.removeAllViews()
                pcBox.addView(label("Mencari...", 12f))
                net.discover(26761) { list ->
                    runOnUiThread {
                        pcBox.removeAllViews()
                        if (list.isEmpty()) pcBox.addView(label("PC tidak ditemukan. Isi IP manual.", 12f))
                        for ((ip, name) in list) {
                            pcBox.addView(Button(this@MainActivity).apply {
                                text = "$name ($ip)"
                                setOnClickListener { host.setText(ip) }
                            })
                        }
                    }
                }
            }
        })
        root.addView(pcBox)
        root.addView(host)
        root.addView(port)
        root.addView(pin)
        root.addView(Button(this).apply {
            text = "Sambung"
            setOnClickListener {
                val h = host.text.toString().trim()
                val p = port.text.toString().trim().toIntOrNull() ?: 26760
                val code = pin.text.toString().trim()
                if (h.isEmpty()) { Toast.makeText(this@MainActivity, "Isi host/IP PC", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                if (code.length != 6) { Toast.makeText(this@MainActivity, "PIN harus 6 digit", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                prefs.edit().putString("host", h).putString("port", p.toString()).apply()
                net.connect(listOf(h), p, code)
            }
        })
        root.addView(Button(this).apply {
            text = "Putuskan"
            setOnClickListener { net.disconnect() }
        })

        root.addView(label("Tap ikon ≡ di atas layar untuk membuka menu ini lagi.", 12f))

        AlertDialog.Builder(this)
            .setView(ScrollView(this).apply { addView(root) })
            .setPositiveButton("Tutup", null)
            .show()
    }
}
