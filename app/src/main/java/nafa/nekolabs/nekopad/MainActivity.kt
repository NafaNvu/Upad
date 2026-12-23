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
import android.view.ViewGroup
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
    private var menuDialog: android.app.Dialog? = null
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
        applyTheme()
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

    /** Tautan nekopad://... (dari Upad PC lewat USB / adb). */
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
        if (requestCode == 77) {
            val u = data?.data
            if (resultCode == Activity.RESULT_OK && u != null) importImage(u)
            return
        }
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
            Toast.makeText(this, "QR bukan dari Upad PC", Toast.LENGTH_LONG).show()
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

    private fun accent() = Ui.ACCENTS[prefs.getInt("accent", 0).coerceIn(0, Ui.ACCENTS.size - 1)]

    fun applyTheme() {
        pad.themeOn = prefs.getBoolean("th_on", false)
        pad.themeAll = prefs.getBoolean("th_all", false)
        pad.themePreset = prefs.getInt("th_preset", 0)
        pad.themeDim = prefs.getInt("th_dim", 35) / 100f
        pad.themeAlpha = prefs.getInt("th_alpha", 85) / 100f
        val f = java.io.File(filesDir, "bg.jpg")
        pad.themeBitmap = if (f.exists()) try { android.graphics.BitmapFactory.decodeFile(f.path) } catch (_: Throwable) { null } else null
        pad.invalidate()
    }

    private fun importImage(uri: android.net.Uri) {
        try {
            val bo = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bo) }
            var ss = 1
            while (bo.outWidth / ss > 2400 || bo.outHeight / ss > 2400) ss *= 2
            val bmp = contentResolver.openInputStream(uri)?.use {
                android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = ss })
            } ?: throw IllegalStateException()
            java.io.FileOutputStream(java.io.File(filesDir, "bg.jpg")).use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
            prefs.edit().putBoolean("th_on", true).putInt("th_preset", 0).apply()
            applyTheme()
            Toast.makeText(this, "Tema gambar dipasang", Toast.LENGTH_SHORT).show()
        } catch (e: Throwable) {
            Toast.makeText(this, "Gambar gagal dibuka", Toast.LENGTH_LONG).show()
        }
    }

    private fun showMenu() {
        menuDialog?.dismiss()
        val ac = accent()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(24))
        }

        // ---- tampilan ----
        val look = Ui.card(this, "🎮  Model stick", ac)
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun fillChips() {
            chips.removeAllViews()
            Skins.all.forEachIndexed { idx, sk ->
                chips.addView(Ui.chip(this, sk.name, sk === pad.skin, ac) {
                    pad.skin = sk
                    prefs.edit().putInt("skin", idx).apply()
                    fillChips()
                })
            }
        }
        fillChips()
        look.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips); setPadding(0, dp(8), 0, dp(4)) })
        look.addView(Ui.toggle(this, "Getar saat tombol ditekan", pad.haptics, ac) { pad.haptics = it; prefs.edit().putBoolean("haptics", it).apply() })
        look.addView(Ui.pill(this, "✏️  Edit layout Custom (tambah / geser tombol)", ac) { menuDialog?.dismiss(); enterEdit() })
        root.addView(look)

        // ---- tema ----
        val th = Ui.card(this, "🎨  Tema layout", 0xFFEC4899.toInt())
        th.addView(Ui.note(this, "Tema dipakai di layout Custom (atau semua model kalau opsi di bawah dinyalakan)."))
        th.addView(Ui.toggle(this, "Aktifkan tema", prefs.getBoolean("th_on", false), 0xFFEC4899.toInt()) {
            prefs.edit().putBoolean("th_on", it).apply(); applyTheme()
        })
        val sw = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, dp(6)) }
        val names = listOf("Neon", "Sunset", "Mint", "Samudra", "AMOLED")
        val cols = intArrayOf(0xFF24C6DC.toInt(), 0xFFE96443.toInt(), 0xFF1FA67A.toInt(), 0xFF0A4F7A.toInt(), 0xFF000000.toInt())
        names.forEachIndexed { k, n ->
            sw.addView(Ui.chip(this, n, false, cols[k]) {
                prefs.edit().putInt("th_preset", k + 1).putBoolean("th_on", true).apply(); applyTheme()
                Toast.makeText(this, "Tema $n", Toast.LENGTH_SHORT).show()
            }.apply { background = Ui.round(cols[k], dp(20).toFloat()); setTextColor(android.graphics.Color.WHITE) })
        }
        th.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(sw) })
        th.addView(Ui.pill(this, "🖼️  Pilih gambar sendiri", 0xFFEC4899.toInt()) {
            val i = Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE) }
            startActivityForResult(Intent.createChooser(i, "Pilih gambar tema"), 77)
        })
        th.addView(Ui.slider(this, "Gelapkan gambar", prefs.getInt("th_dim", 35), 90, 0xFFEC4899.toInt()) {
            prefs.edit().putInt("th_dim", it).apply(); applyTheme()
        })
        th.addView(Ui.slider(this, "Kepekatan tombol", prefs.getInt("th_alpha", 85), 100, 0xFFEC4899.toInt()) {
            val v = it.coerceAtLeast(30)
            prefs.edit().putInt("th_alpha", v).apply(); applyTheme()
        })
        th.addView(Ui.toggle(this, "Pakai tema di semua model", prefs.getBoolean("th_all", false), 0xFFEC4899.toInt()) {
            prefs.edit().putBoolean("th_all", it).apply(); applyTheme()
        })
        th.addView(Ui.ghost(this, "Hapus tema") {
            prefs.edit().putBoolean("th_on", false).putInt("th_preset", 0).apply()
            java.io.File(filesDir, "bg.jpg").delete(); applyTheme()
        })
        root.addView(th)

        // ---- aksen menu ----
        val ap = Ui.card(this, "✨  Warna menu", 0xFFA855F7.toInt())
        val dots = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, dp(4)) }
        Ui.ACCENTS.forEachIndexed { k, col ->
            dots.addView(View(this).apply {
                background = Ui.round(col, dp(20).toFloat(), if (k == prefs.getInt("accent", 0)) dp(3) else 0, android.graphics.Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(12) }
                Ui.pressable(this)
                setOnClickListener { prefs.edit().putInt("accent", k).apply(); showMenu() }
            })
        }
        ap.addView(dots)
        root.addView(ap)

        // ---- host / pc link ----
        val hostCard = Ui.card(this, "🤝  Main bareng", 0xFFF97316.toInt())
        hostCard.addView(Ui.pill(this, "Mode Host (HP ini menerima dari HP lain)", 0xFFF97316.toInt()) {
            menuDialog?.dismiss(); startActivity(Intent(this@MainActivity, HostActivity::class.java))
        })
        hostCard.addView(Ui.toggle(this, "Tampilkan HP ini ke Upad PC", prefs.getBoolean("visible", true), 0xFFF97316.toInt()) {
            prefs.edit().putBoolean("visible", it).apply()
            if (it) startPcLink() else stopPcLink()
        })
        root.addView(hostCard)

        // ---- bluetooth ----
        val btCard = Ui.card(this, "📡  Bluetooth", 0xFF3B82F6.toInt())
        btCard.addView(Ui.note(this, "HP jadi gamepad Bluetooth. Aktifkan, buat terlihat, lalu pasangkan dari PC/HP/TV tujuan (cari \"Upad\" atau nama HP ini)."))
        btCard.addView(Ui.pill(this, "1. Aktifkan Bluetooth HID", 0xFF3B82F6.toInt()) { withBtPerms { hid.start() } })
        btCard.addView(Ui.pill(this, "2. Jadikan terlihat (2 menit)", 0xFF3B82F6.toInt()) {
            withBtPerms {
                startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                    .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120))
            }
        })
        btCard.addView(Ui.note(this, "Atau sambung ke perangkat yang sudah terpasang:"))
        val devBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        btCard.addView(devBox)
        btCard.addView(Ui.ghost(this, "Tampilkan perangkat terpasang") {
            withBtPerms {
                devBox.removeAllViews()
                val list = hid.bonded()
                if (list.isEmpty()) devBox.addView(Ui.note(this, "(tidak ada)"))
                for (d in list) devBox.addView(Ui.pill(this, d.name ?: d.address, 0xFF3A3A58.toInt()) { hid.connect(d) })
            }
        })
        root.addView(btCard)

        // ---- wifi / usb ----
        val wf = Ui.card(this, "📶  Wi-Fi / Kabel USB (ke PC)", 0xFF22C55E.toInt())
        wf.addView(Ui.pill(this, "📷  Pindai QR dari Upad PC", 0xFF22C55E.toInt()) {
            IntentIntegrator(this@MainActivity)
                .setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
                .setPrompt("Arahkan ke QR di program Upad PC")
                .setBeepEnabled(false)
                .setOrientationLocked(false)
                .initiateScan()
        })
        wf.addView(Ui.note(this, "Cara mudah: buka Upad PC, lalu pilih HP ini di daftar PC atau pindai QR (satu Wi-Fi). Sampai 4 HP ke 1 PC.\nManual: isi IP dan PIN dari layar Upad PC. Kabel USB: adb reverse tcp:26760 tcp:26760, host 127.0.0.1."))
        fun field(hint: String) = EditText(this).apply {
            this.hint = hint; setSingleLine()
            setTextColor(Ui.TEXT); setHintTextColor(Ui.SUB)
            background = Ui.round(0xFF2E2E4A.toInt(), dp(12).toFloat())
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
        }
        val host = field("Host / IP PC").apply { setText(prefs.getString("host", "")) }
        val port = field("Port").apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(prefs.getString("port", "26760")) }
        val pin = field("PIN 6 digit").apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(android.text.InputFilter.LengthFilter(6))
        }
        val pcBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wf.addView(Ui.ghost(this, "🔍  Cari PC di jaringan Wi-Fi") {
            pcBox.removeAllViews()
            pcBox.addView(Ui.note(this, "Mencari..."))
            net.discover(26761) { list ->
                runOnUiThread {
                    pcBox.removeAllViews()
                    if (list.isEmpty()) pcBox.addView(Ui.note(this, "PC tidak ditemukan. Isi IP manual."))
                    for ((ip, name) in list) pcBox.addView(Ui.pill(this, "$name ($ip)", 0xFF3A3A58.toInt()) { host.setText(ip) })
                }
            }
        })
        wf.addView(pcBox)
        wf.addView(host); wf.addView(port); wf.addView(pin)
        wf.addView(Ui.pill(this, "Sambung", 0xFF22C55E.toInt()) {
            val h = host.text.toString().trim()
            val p = port.text.toString().trim().toIntOrNull() ?: 26760
            val code = pin.text.toString().trim()
            if (h.isEmpty()) { Toast.makeText(this@MainActivity, "Isi host/IP PC", Toast.LENGTH_SHORT).show(); return@pill }
            if (code.length != 6) { Toast.makeText(this@MainActivity, "PIN harus 6 digit", Toast.LENGTH_SHORT).show(); return@pill }
            prefs.edit().putString("host", h).putString("port", p.toString()).apply()
            net.connect(listOf(h), p, code)
        })
        wf.addView(Ui.ghost(this, "Putuskan") { net.disconnect() })
        root.addView(wf)

        // ---- bingkai halaman ----
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = Ui.pageBg() }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(14), dp(12), dp(6))
        }
        top.addView(Ui.text(this, "Upad", 24f, true).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        val close = Ui.text(this, "✕", 22f, true, Ui.SUB).apply {
            setPadding(dp(14), dp(6), dp(14), dp(6)); Ui.pressable(this)
        }
        top.addView(close)
        page.addView(top)
        page.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(root)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        })
        val d = android.app.Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen)
        d.setContentView(page)
        d.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Ui.BG1))
        close.setOnClickListener { d.dismiss() }
        menuDialog = d
        d.show()
        Ui.slideUp(page)
        Ui.stagger(root)
    }
}
