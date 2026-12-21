## Unduh

| File | Untuk apa |
|---|---|
| `Upad-*-release.apk` | App Android (HP controller dan HP host). Versi ringan, dipakai sehari-hari. |
| `Upad-*-debug.apk` | App Android versi debug. Pakai ini kalau versi release bermasalah. |
| `UpadPC-*.exe` | Program Windows (gamepad virtual Xbox 360). Driver ViGEmBus sudah ikut di dalamnya. |

APK release ditandatangani dengan kunci debug. Kalau mau kunci sendiri, tanda tangani ulang (misalnya dengan MT Manager) dan pakai kunci yang sama di semua HP, supaya update tidak ditolak.

## Mulai cepat

1. Pasang APK di HP. Di PC, jalankan `UpadPC.exe` (izinkan di firewall untuk jaringan Private).
2. Di app Upad, tap ikon menu di tengah atas, lalu **Pindai QR dari Upad PC**.
3. Main. Sampai 4 HP bisa tersambung sekaligus.

Tutorial lengkap ada di [README](https://github.com/NafaNvu/upad#tutorial).

## Catatan

- Bluetooth HID bergantung pada ROM HP. Beberapa ROM memblokirnya.
- Mode Host tanpa root (Aksesibilitas) dan mode root (uinput) masih eksperimental.
