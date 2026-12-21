# Upad (upad)

HP Android jadi gamepad: pilih model stick (PS1, PS2, PS3, PS4, PS5, Xbox 360, Xbox One/Series, Nintendo Switch Pro, SNES, Generic).

- **Bluetooth**: HP tampil sebagai gamepad Bluetooth HID (Android 9+).
- **PC (Wi-Fi / kabel)**: buka `UpadPC.exe`, di app tap menu lalu Pindai QR. QR berisi IP, port, dan PIN 6 digit acak. Sampai 4 HP sekaligus (tiap HP jadi gamepad Xbox 360 sendiri). Kabel USB: `adb reverse tcp:26760 tcp:26760`, host 127.0.0.1, isi PIN manual.
- Installer ViGEmBus 1.22.0 sudah ikut di dalam `UpadPC.exe`; program menawarkan pemasangan otomatis.

Build (tab Actions): `Upad-debug-apk` (HP) dan `UpadPC-exe` (PC).
