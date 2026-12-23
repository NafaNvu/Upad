<div align="center">

# Upad

**Ubah HP Android jadi gamepad. Layout PS1, PS2, PS3, PS4, PS5, Xbox, Nintendo Switch, SNES, atau buat sendiri.**
Terhubung lewat Bluetooth, Wi-Fi, atau kabel USB. Sampai 4 pemain sekaligus.

![Upad dengan layout PS4](docs/screenshot-ps4.png)

[**Unduh (Releases)**](../../releases/latest) ・ [Tutorial](#tutorial) ・ [Masalah umum](#masalah-umum) ・ [English](#english-summary)

</div>

> Android virtual gamepad / phone as controller. Bluetooth HID, Wi-Fi (QR), USB. PlayStation, Xbox, and Switch layouts. Virtual Xbox 360 controller on Windows via ViGEmBus. Works with emulators such as PCSX2.

## Fitur

- **Banyak model stick**: PS1, PS2, PS3, PS4, PS5, Xbox 360, Xbox One / Series, Nintendo Switch Pro, SNES, Generic, dan **Custom** (tambah, geser, ubah ukuran, warna, nama, dan fungsi tombol sesuka hati).
- **Tiga cara sambung**: Bluetooth (HP jadi gamepad Bluetooth), Wi-Fi satu jaringan, dan kabel USB.
- **Sambung ke PC**: program Windows `UpadPC.exe` membuat gamepad Xbox 360 virtual. Sambung dengan scan QR, deteksi otomatis di Wi-Fi, atau colok kabel USB.
- **Sampai 4 pemain** sekaligus ke satu PC atau satu HP.
- **Mode Host**: satu HP menerima input dari HP lain, jadi dua HP bisa main bareng (tanpa root lewat Aksesibilitas, atau dengan root lewat gamepad virtual asli).
- **Aman secukupnya**: PIN 6 digit acak, terkunci 1 menit setelah 5 kali salah. Dialog izin dengan opsi "Selalu izinkan" untuk PC yang dipercaya.

## Unduh

Buka halaman [Releases](../../releases/latest) dan unduh:

| File | Untuk |
|---|---|
| `Upad-*-release.apk` | HP (controller dan host) |
| `Upad-*-debug.apk` | HP, cadangan kalau versi release bermasalah |
| `UpadPC-*.exe` | PC Windows (driver ViGEmBus sudah ikut di dalamnya) |

APK release ditandatangani dengan kunci debug. Kalau mau kunci sendiri, tanda tangani ulang (misalnya dengan MT Manager) dan pakai kunci yang sama di semua HP.

## Tutorial

### A. HP jadi gamepad untuk PC (paling umum)

1. Pasang APK Upad di HP.
2. Di PC, buka `UpadPC.exe`. Saat pertama kali:
   - Kalau muncul peringatan driver ViGEmBus belum terpasang, klik **Ya** dan selesaikan installernya (perlu izin admin).
   - Kalau Windows Firewall bertanya, centang jaringan **Private** lalu **Allow**.
3. Di jendela PC akan tampil **QR**, PIN, dan IP.
4. Di HP, buka Upad, tap ikon menu (tiga garis) di tengah atas, lalu pilih **Pindai QR dari Upad PC**. Setelah QR terbaca, HP tersambung sendiri dan statusnya berubah jadi "Pemain 1".
5. Buka game atau emulator. PC mengenali HP sebagai gamepad **Xbox 360**.

**Cara lain tanpa scan QR (satu Wi-Fi):** buka Upad di HP, lalu di jendela PC pilih nama HP di daftar "HP terdeteksi" dan klik **Sambungkan HP terpilih**. Di HP tap **Izinkan** (atau **Selalu izinkan**).

### B. Lewat kabel USB

1. Di HP aktifkan **Opsi pengembang, USB debugging**.
2. Colok HP ke PC. Biarkan centang **USB otomatis** di jendela PC menyala.
3. Kalau HP bertanya "Izinkan USB debugging?", pilih **Izinkan**.
4. PC menyiapkan koneksi dan membuka Upad di HP, lalu HP tersambung otomatis (tampil sebagai Pemain N, "USB").

Tiap HP yang dicolok jadi pemain sendiri, sampai 4.

### C. Lewat Bluetooth

1. Di Upad, menu, lalu **1. Aktifkan Bluetooth HID** (izinkan permintaan izin Bluetooth).
2. Tap **2. Jadikan terlihat (2 menit)**.
3. Di perangkat tujuan (PC, HP lain, TV), cari perangkat Bluetooth bernama **Upad** atau nama HP kamu, lalu pasangkan.
4. Kalau sudah pernah dipasangkan: menu, **Tampilkan perangkat terpasang**, lalu pilih perangkatnya.

Catatan: fitur ini memakai Bluetooth HID Device milik Android 9 ke atas. Sebagian ROM tidak mendukungnya.

### D. Dua HP main bareng (Mode Host)

HP "host" adalah HP yang menjalankan game atau emulator. HP lain jadi controller.

1. Di HP host buka **Upad Host** (ikon kedua, atau menu, **Mode Host**). Akan tampil QR dan PIN.
2. Di HP controller, buka Upad, menu, **Pindai QR**, dan scan QR milik HP host (atau pilih HP host dari deteksi otomatis).
3. Di HP host pilih cara menghasilkan gamepad:

**Tanpa root (Aksesibilitas)**
1. Tap **Aktifkan Aksesibilitas Upad**, lalu aktifkan Upad di daftar.
2. Pilih Pemain 1 (atau 2, 3, 4), tap **Atur titik tombol**.
3. Buka game yang punya kontrol layar sentuh. Geser tiap penanda ke tombol yang sesuai di layar game. Tap penanda untuk memilih, lalu **Aktif/Mati**, **Kecil/Besar**, kemudian **Simpan**.
4. Input dari HP controller sekarang menekan titik-titik itu.

Ini cocok untuk game dengan tombol layar. Respons sedikit lebih lambat dibanding gamepad asli.

**Dengan root**
1. Pilih **Root: gamepad virtual asli (uinput)** dan izinkan permintaan root.
2. HP controller muncul sebagai gamepad Xbox 360 asli di Android, dikenali semua game dan emulator.

### E. Layout Custom dan Tema

**Tema (baru di v1.2):** Menu, **Tema layout**. Pilih gradien bawaan (Neon, Sunset, Mint, Samudra, AMOLED) atau **Pilih gambar sendiri** dari galeri. Atur gelap gambar dan kepekatan tombol, lalu nyalakan *Pakai tema di semua model* kalau mau dipakai juga di PS4/Xbox dan lainnya. Di Upad PC: tab **Pengaturan** untuk mode gelap/terang dan warna aksen.

1. Menu, **Edit layout Custom**.
2. Toolbar di bawah: **+ Tombol**, **+ D-pad**, **+ Stick kiri/kanan**.
3. Tap elemen untuk memilihnya, lalu seret untuk memindah. Gunakan **Fungsi**, **Nama**, **Warna**, **Bentuk**, **Kecil/Besar**, **Hapus**.
4. **Selesai** untuk menyimpan. **Reset** mengembalikan layout bawaan.

### F. Contoh: PCSX2

1. Sambungkan HP ke PC (bagian A atau B). Di PCSX2 buka **Settings, Controllers**.
2. Pilih **USB / Controller Port 1**, lalu **Automatic Mapping** dan pilih gamepad Xbox 360 yang terdeteksi.
3. Pemain 2 sampai 4 muncul sebagai gamepad Xbox 360 tambahan dengan urutan sambung.

## Masalah umum

| Masalah | Solusi |
|---|---|
| HP tidak mau sambung lewat Wi-Fi | HP dan PC harus satu Wi-Fi. Izinkan Upad PC di Windows Firewall (jaringan Private). Wi-Fi tamu atau hotspot dengan *client isolation* memblokir koneksi antar perangkat. |
| PC bilang driver belum terpasang | Klik **Pasang driver ViGEmBus** di jendela PC, selesaikan installer, lalu tunggu sampai status berubah. |
| USB tidak jalan | Pastikan USB debugging aktif dan kamu menekan **Izinkan** di HP. Coba kabel data (bukan kabel charger saja). |
| Dialog izin muncul terus | Pilih **Selalu izinkan** di HP. PC yang sama tidak akan menanyakan lagi. |
| App force close saat scan QR | Buka app lagi. Dialog crash menampilkan detail error, tap **Salin** dan kirim lewat Issues. |
| Bluetooth tidak mau aktif | ROM HP mungkin memblokir Bluetooth HID Device. Pakai Wi-Fi atau USB. |
| Terkunci "terlalu banyak salah" | Tunggu 1 menit atau tekan **QR baru** di jendela PC. |

## Keamanan

- Tiap sambungan butuh PIN 6 digit acak yang berubah setiap program PC dibuka (atau saat tombol **QR baru** ditekan). Scan QR mengirim PIN lewat gambar, bukan lewat jaringan.
- Mode "HP terdeteksi" mengirim PIN lewat jaringan lokal tanpa enkripsi. Aman untuk Wi-Fi rumah, tapi di Wi-Fi umum lebih baik pakai QR.
- Mode Aksesibilitas memberi Upad hak menekan layar. Aktifkan hanya kalau kamu memakai Mode Host.

## Build dari sumber

Butuh JDK 17 dan Gradle 8.7.

```bash
gradle assembleDebug assembleRelease        # APK di app/build/outputs/apk
pip install vgamepad qrcode pyinstaller     # PC
pyinstaller --onefile --windowed --name UpadPC --collect-all vgamepad \
  --add-data "pc/ViGEmBus_Setup_1.22.0.exe;." --add-data "pc/adb;adb" pc/upad_pc.py
```

Helper root (`native/nekouinput.c`) dikompilasi dengan Android NDK; lihat `.github/workflows/build.yml`. Rilis dibuat otomatis oleh GitHub Actions saat tag `v*` di-push.

## Struktur

| Folder | Isi |
|---|---|
| `app/` | App Android (Kotlin): gamepad, Bluetooth HID, jaringan, Mode Host |
| `pc/` | Program Windows (Python), installer ViGEmBus |
| `native/` | Helper uinput untuk mode root |
| `.github/workflows/` | Build dan rilis otomatis |

## Status

Sambungan HP ke PC lewat Wi-Fi (QR) sudah dicoba bermain di emulator PS2. Bluetooth HID, USB 4 pemain, layout Custom, dan Mode Host (tanpa root dan root) belum teruji luas dan masih eksperimental. Laporkan masalah lewat Issues.

## English summary

Upad turns an Android phone into a gamepad with PS1/PS2/PS3/PS4/PS5, Xbox 360/One, Nintendo Switch Pro, SNES and fully customizable layouts. It can act as a Bluetooth HID gamepad, or connect to a Windows PC (`UpadPC.exe`, virtual Xbox 360 controller through ViGEmBus, ViGEmBus installer bundled) over Wi-Fi (QR code or auto-discovery) or USB cable. Up to 4 players. A host mode lets one phone receive input from other phones (touch mapping without root, or a real uinput gamepad with root). Download from [Releases](../../releases/latest).

**Keywords:** android gamepad, phone as controller, virtual gamepad, bluetooth hid gamepad, ps4 controller layout, xbox controller, switch pro controller, ViGEmBus, vgamepad, PCSX2 controller, emulator controller, wifi controller, usb controller.
