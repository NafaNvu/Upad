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
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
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
    private lateinit var toolbar: HorizontalScrollView
    private var pcLink: PcLink? = null
    private var menuDialog: AlertDialog? = null
    private var asking = false

    private val bindNames = arrayOf(
        "Bawah (A / ✕ / B)", "Kanan (B / ○ / A)", "Kiri (X / □ / Y)", "Atas (Y / △ / X)",
        "L1 / LB", "R1 / RB", "Select / Back", "Start / Menu", "L3 (tekan stick kiri)", "R3 (tekan stick kanan)",
        "Home / Guide", "Share", "L2 / LT", "R2 / RT"
    )
    private val bindLabels = arrayOf("A", "B", "X", "Y", "L1", "R1", "SEL", "START", "L3", "R3", "HOME", "SHARE", "L2", "R2")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLogger()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        pad = GamepadView(this)
        pad.skin = Skins.all[prefs.getInt("skin", 3).coerceIn(0, Skins.all.size - 1)]
        pad.haptics = prefs.getBoolean("haptics", true)
        pad.loadJson(prefs.getString("custom", null))
        val rootFrame = FrameLayout(this)
        rootFrame.addView(pad, FrameLayout.LayoutParams(-1, -1))
        toolbar = buildToolbar()
        toolbar.visibility = View.GONE
        rootFrame.addView(toolbar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(rootFrame)

        hid = HidBluetooth(this) { s -> runOnUiThread { btStatus = s; refreshStatus() } }
        net = NetSender { s -> runOnUiThread { netStatus = s; refreshStatus() } }
        var id = prefs.getString("devid", null)
        if (id == null) {
            id = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
            prefs.edit().putString("devid", id).apply()
        }
        net.devId = id

        pad.onReport = { r -> hid.send(r); net.send(r) }
        pad.onMenu = { showMenu() }
        refreshStatus()
        showLastCrash()
        if (prefs.getBoolean("visible", true)) startPcLink()
        handleLink(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLink(intent)
    }

    /** Tautan nekopad://... (dari NekoPad PC lewat USB / adb). */
    private fun handleLink(i: Intent?) {
        val d = i?.data ?: return
        if (d.scheme != "nekopad") return
        i.data = null
        handleQr(d.toString(), true)
    }

    // ---------- deteksi PC otomatis ----------

    private fun startPcLink() {
        if (pcLink != null) return
        val name = (Build.MODEL ?: "HP").take(30).replace("|", " ")
        pcLink = PcLink(this, name, net.devId) { ip, pin, port, pcName, pcId ->
            runOnUiThread { askConnect(ip, pin, port, pcName, pcId) }
        }.also { it.start() }
    }

    private fun stopPcLink() {
        pcLink?.stop()
        pcLink = null
    }

    private fun askConnect(ip: String, pin: String, port: Int, pcName: String, pcId: String) {
        val trusted = prefs.getStringSet("trusted", emptySet()) ?: emptySet()
        if (pcId.isNotEmpty() && trusted.contains(pcId)) {
            net.connect(listOf(ip), port, pin)
            return
        }
        if (asking || isFinishing) return
        asking = true
        val b = AlertDialog.Builder(this)
            .setTitle("Sambung ke PC?")
            .setMessage("PC \"$pcName\" ($ip) minta menyambungkan HP ini sebagai gamepad.")
            .setPositiveButton("Izinkan") { _, _ -> asking = false; net.connect(listOf(ip), port, pin) }
            .setNegativeButton("Tolak") { _, _ -> asking = false }
            .setOnCancelListener { asking = false }
        if (pcId.isNotEmpty()) {
            b.setNeutralButton("Selalu izinkan") { _, _ ->
                asking = false
                val set = HashSet(prefs.getStringSet("trusted", emptySet()) ?: emptySet())
                set.add(pcId)
                prefs.edit().putStringSet("trusted", set).apply()
                net.connect(listOf(ip), port, pin)
            }
        }
        b.show()
    }

    // ---------- edit layout bebas ----------

    private fun buildToolbar(): HorizontalScrollView {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xDD000000.toInt())
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        fun btn(t: String, act: () -> Unit) {
            row.addView(Button(this).apply {
                text = t
                isAllCaps = false
                setOnClickListener { act() }
            })
        }
        btn("+ Tombol") { pickBind("Fungsi tombol baru") { b -> pad.addButton(b, bindLabels[b]) } }
        btn("+ D-pad") { if (!pad.addDpad()) toast("D-pad sudah ada") }
        btn("+ Stick kiri") { if (!pad.addStick(0)) toast("Stick kiri sudah ada") }
        btn("+ Stick kanan") { if (!pad.addStick(1)) toast("Stick kanan sudah ada") }
        btn("Fungsi") { if (needButton()) pickBind("Fungsi tombol") { b -> pad.setSelectedBind(b) } }
        btn("Nama") { if (needButton()) renameSelected() }
        btn("Warna") { if (needButton()) pad.cycleColor() }
        btn("Bentuk") { if (needButton()) pad.toggleShape() }
        btn("Kecil") { if (needSel()) pad.resizeSelected(0.88f) }
        btn("Besar") { if (needSel()) pad.resizeSelected(1.14f) }
        btn("Hapus") { if (needSel()) pad.deleteSelected() }
        btn("Reset") {
            AlertDialog.Builder(this).setMessage("Kembalikan layout bawaan?")
                .setPositiveButton("Ya") { _, _ -> pad.resetCustom() }
                .setNegativeButton("Batal", null).show()
        }
        btn("Selesai") { exitEdit() }
        return HorizontalScrollView(this).apply { addView(row) }
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun needSel(): Boolean {
        if (pad.selected == null) { toast("Tap elemen dulu untuk memilih"); return false }
        return true
    }

    private fun needButton(): Boolean {
        if (!needSel()) return false
        if (pad.selected?.type != 0) { toast("Hanya untuk tombol"); return false }
        return true
    }

    private fun pickBind(title: String, onPick: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title)
            .setItems(bindNames) { _, which -> onPick(which) }
            .show()
    }

    private fun renameSelected() {
        val et = EditText(this).apply { setText(pad.selected?.label ?: ""); setSingleLine() }
        AlertDialog.Builder(this).setTitle("Nama tombol").setView(et)
            .setPositiveButton("OK") { _, _ -> pad.setSelectedLabel(et.text.toString().take(8)) }
            .setNegativeButton("Batal", null).show()
    }

    private fun enterEdit() {
        val idx = Skins.all.indexOfFirst { it.arrange == Arrange.CUSTOM }
        if (idx >= 0 && pad.skin !== Skins.all[idx]) {
            pad.skin = Skins.all[idx]
            prefs.edit().putInt("skin", idx).apply()
        }
        pad.editMode = true
        toolbar.visibility = View.VISIBLE
    }

    private fun exitEdit() {
        pad.editMode = false
        toolbar.visibility = View.GONE
        prefs.edit().putString("custom", pad.toJson()).apply()
        toast("Layout disimpan")
    }

    override fun onPause() {
        super.onPause()
        prefs.edit().putString("custom", pad.toJson()).apply()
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
        stopPcLink()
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

    private fun handleQr(txt: String, fromLink: Boolean = false) {
        // nekopad://v1?h=ip1,ip2&p=26760&pin=123456
        try {
            val u = android.net.Uri.parse(txt)
            if (u.scheme != "nekopad") throw IllegalArgumentException()
            val hosts = (u.getQueryParameter("h") ?: "").split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val port = u.getQueryParameter("p")?.toIntOrNull() ?: 26760
            val pin = u.getQueryParameter("pin") ?: ""
            if (hosts.isEmpty() || pin.length != 6) throw IllegalArgumentException()
            if (fromLink && hosts.any { it != "127.0.0.1" }) {
                if (asking) return
                asking = true
                AlertDialog.Builder(this)
                    .setTitle("Sambung ke PC?")
                    .setMessage("Ada permintaan menyambungkan HP ini ke " + hosts.joinToString(", ") + " sebagai gamepad.")
                    .setPositiveButton("Izinkan") { _, _ -> asking = false; net.connect(hosts, port, pin) }
                    .setNegativeButton("Tolak") { _, _ -> asking = false }
                    .setOnCancelListener { asking = false }
                    .show()
                return
            }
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

        root.addView(Button(this).apply {
            text = "Edit layout Custom (tambah / geser tombol)"
            setOnClickListener { menuDialog?.dismiss(); enterEdit() }
        })

        root.addView(Button(this).apply {
            text = "Mode Host (HP ini menerima dari HP lain)"
            setOnClickListener { menuDialog?.dismiss(); startActivity(Intent(this@MainActivity, HostActivity::class.java)) }
        })

        val vis = CheckBox(this).apply { text = "Tampilkan HP ini ke NekoPad PC (deteksi otomatis)"; isChecked = prefs.getBoolean("visible", true) }
        vis.setOnCheckedChangeListener { _, on ->
            prefs.edit().putBoolean("visible", on).apply()
            if (on) startPcLink() else stopPcLink()
        }
        root.addView(vis)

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
        root.addView(label("Cara mudah: buka NekoPad PC di komputer, lalu pilih HP ini di daftar PC (deteksi otomatis) atau tap Pindai QR (HP dan PC satu Wi-Fi). Sampai 4 HP bisa nyambung ke 1 PC.\nManual: isi IP dan PIN dari layar NekoPad PC. Kabel USB: jalankan adb reverse tcp:26760 tcp:26760, host 127.0.0.1.", 12f))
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

        menuDialog = AlertDialog.Builder(this)
            .setView(ScrollView(this).apply { addView(root) })
            .setPositiveButton("Tutup", null)
            .show()
    }
}
