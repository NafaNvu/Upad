# NekoPad (upad)

HP Android jadi gamepad: pilih model stick (PS1, PS2, PS3, PS4, PS5, Xbox 360, Xbox One/Series, Nintendo Switch Pro, SNES, Generic).

- **Bluetooth**: HP tampil sebagai gamepad Bluetooth HID (Android 9+).
- **PC (Wi-Fi / kabel)**: buka `NekoPadPC.exe`, di app tap menu lalu Pindai QR. QR berisi IP, port, dan PIN 6 digit acak. Sampai 4 HP sekaligus (tiap HP jadi gamepad Xbox 360 sendiri). Kabel USB: `adb reverse tcp:26760 tcp:26760`, host 127.0.0.1, isi PIN manual.
- Installer ViGEmBus 1.22.0 sudah ikut di dalam `NekoPadPC.exe`; program menawarkan pemasangan otomatis.

Build (tab Actions): `NekoPad-debug-apk` (HP) dan `NekoPadPC-exe` (PC).
