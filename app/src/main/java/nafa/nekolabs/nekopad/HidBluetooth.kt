package nafa.nekolabs.nekopad

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context

/** HP jadi gamepad Bluetooth HID (BluetoothHidDevice, Android 9+). */
@SuppressLint("MissingPermission")
class HidBluetooth(private val ctx: Context, private val onStatus: (String) -> Unit) {

    private val adapter: BluetoothAdapter? =
        (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private var hid: BluetoothHidDevice? = null
    @Volatile private var host: BluetoothDevice? = null

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            onStatus(if (registered) "BT: siap, pasangkan dari perangkat tujuan" else "BT: tidak terdaftar")
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    host = device
                    onStatus("BT: terhubung ke " + (device.name ?: device.address))
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (host == device) host = null
                    onStatus("BT: terputus")
                }
            }
        }
    }

    fun start() {
        val ad = adapter
        if (ad == null) { onStatus("BT: HP tidak punya Bluetooth"); return }
        if (!ad.isEnabled) { onStatus("BT: nyalakan Bluetooth dulu"); return }
        if (hid != null) { onStatus("BT: sudah aktif"); return }
        ad.getProfileProxy(ctx, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                if (profile != BluetoothProfile.HID_DEVICE) return
                val h = proxy as BluetoothHidDevice
                hid = h
                val sdp = BluetoothHidDeviceAppSdpSettings(
                    "NekoPad", "Gamepad virtual", "NekoLabs", 0x08.toByte(), DESCRIPTOR
                )
                val ok = h.registerApp(sdp, null, null, ctx.mainExecutor, callback)
                if (!ok) onStatus("BT: gagal mendaftar (HP/ROM mungkin tidak mendukung HID device)")
            }

            override fun onServiceDisconnected(profile: Int) {
                hid = null
                host = null
                onStatus("BT: layanan berhenti")
            }
        }, BluetoothProfile.HID_DEVICE)
    }

    fun bonded(): List<BluetoothDevice> = adapter?.bondedDevices?.toList() ?: emptyList()

    fun connect(d: BluetoothDevice) {
        if (hid?.connect(d) != true) onStatus("BT: aktifkan Bluetooth HID dulu")
        else onStatus("BT: menyambung ke " + (d.name ?: d.address) + "...")
    }

    fun send(report: ByteArray) {
        val h = hid ?: return
        val d = host ?: return
        h.sendReport(d, 1, report)
    }

    fun stop() {
        hid?.let {
            it.unregisterApp()
            adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, it)
        }
        hid = null
        host = null
    }

    companion object {
        // Gamepad: 16 tombol, hat 8 arah, 4 axis (X Y Z Rz) signed, 2 trigger (Rx Ry) 0..255. Report ID 1.
        val DESCRIPTOR = intArrayOf(
            0x05, 0x01, 0x09, 0x05, 0xA1, 0x01, 0x85, 0x01,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x10, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x10, 0x81, 0x02,
            0x05, 0x01, 0x09, 0x39, 0x15, 0x00, 0x25, 0x07, 0x35, 0x00, 0x46, 0x3B, 0x01, 0x65, 0x14,
            0x75, 0x04, 0x95, 0x01, 0x81, 0x42,
            0x65, 0x00, 0x75, 0x04, 0x95, 0x01, 0x81, 0x03,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x32, 0x09, 0x35,
            0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x04, 0x81, 0x02,
            0x05, 0x01, 0x09, 0x33, 0x09, 0x34, 0x15, 0x00, 0x26, 0xFF, 0x00, 0x75, 0x08, 0x95, 0x02, 0x81, 0x02,
            0xC0
        ).map { it.toByte() }.toByteArray()
    }
}
