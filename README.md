# NekoPad (upad)

HP Android jadi gamepad: pilih model stick (PS1, PS2, PS3, PS4, PS5, Xbox 360, Xbox One/Series, Nintendo Switch Pro, SNES, Generic).

- **Bluetooth**: HP tampil sebagai gamepad Bluetooth HID (Android 9+). Pasangkan dari PC/HP/TV tujuan.
- **Wi-Fi (satu jaringan)**: jalankan `pc/receiver.py` di PC, catat PIN 6 digit acak yang muncul, lalu di app tap Cari PC dan masukkan PIN.
- **Kabel USB**: `adb reverse tcp:26760 tcp:26760`, host 127.0.0.1, masukkan PIN yang sama.

PC: `pip install vgamepad` (Windows, driver ViGEmBus). Build: tab Actions, artifact `NekoPad-debug-apk`.
