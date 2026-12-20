"""
Penerima NekoPad untuk PC (Windows). Membuat gamepad Xbox 360 virtual dari data HP.

Install:   pip install vgamepad     (Windows, perlu driver ViGEmBus; installer vgamepad menawarkannya)
Jalankan:  python receiver.py [port]

Receiver menampilkan PIN 6 digit acak. Masukkan PIN itu di app NekoPad.

Wi-Fi (satu jaringan): di app tap "Cari PC", pilih PC ini, isi PIN, Sambung.
Kabel USB:
  1. Aktifkan USB debugging di HP, sambungkan kabel.
  2. adb reverse tcp:26760 tcp:26760
  3. Di app: host 127.0.0.1, isi PIN, Sambung.
"""
import hmac
import secrets
import socket
import sys
import threading
import time

import vgamepad as vg

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 26760
DISCOVERY_PORT = 26761
FRAME = 9
MAX_FAILS = 5
LOCK_SECONDS = 60

PIN = f"{secrets.randbelow(10**6):06d}"
fails = {}  # ip -> (jumlah gagal, waktu kunci selesai)

B = vg.XUSB_BUTTON
BUTTONS = {
    0: B.XUSB_GAMEPAD_A, 1: B.XUSB_GAMEPAD_B, 2: B.XUSB_GAMEPAD_X, 3: B.XUSB_GAMEPAD_Y,
    4: B.XUSB_GAMEPAD_LEFT_SHOULDER, 5: B.XUSB_GAMEPAD_RIGHT_SHOULDER,
    6: B.XUSB_GAMEPAD_BACK, 7: B.XUSB_GAMEPAD_START,
    8: B.XUSB_GAMEPAD_LEFT_THUMB, 9: B.XUSB_GAMEPAD_RIGHT_THUMB,
    10: B.XUSB_GAMEPAD_GUIDE,
}
HAT = {
    0: B.XUSB_GAMEPAD_DPAD_UP,
    1: B.XUSB_GAMEPAD_DPAD_UP | B.XUSB_GAMEPAD_DPAD_RIGHT,
    2: B.XUSB_GAMEPAD_DPAD_RIGHT,
    3: B.XUSB_GAMEPAD_DPAD_RIGHT | B.XUSB_GAMEPAD_DPAD_DOWN,
    4: B.XUSB_GAMEPAD_DPAD_DOWN,
    5: B.XUSB_GAMEPAD_DPAD_DOWN | B.XUSB_GAMEPAD_DPAD_LEFT,
    6: B.XUSB_GAMEPAD_DPAD_LEFT,
    7: B.XUSB_GAMEPAD_DPAD_LEFT | B.XUSB_GAMEPAD_DPAD_UP,
}


def s8(v):
    return v - 256 if v > 127 else v


def axis(v):
    return max(-32767, min(32767, s8(v) * 258))


def apply(pad, f):
    mask = f[0] | (f[1] << 8)
    for bit, btn in BUTTONS.items():
        if mask & (1 << bit):
            pad.press_button(button=btn)
        else:
            pad.release_button(button=btn)
    for btn in HAT.values():
        pad.release_button(button=btn)
    hat = f[2] & 0x0F
    if hat in HAT:
        pad.press_button(button=HAT[hat])
    # Y di Android: bawah = positif, di XInput: atas = positif
    pad.left_joystick(x_value=axis(f[3]), y_value=-axis(f[4]))
    pad.right_joystick(x_value=axis(f[5]), y_value=-axis(f[6]))
    pad.left_trigger(value=f[7])
    pad.right_trigger(value=f[8])
    pad.update()


def discovery():
    """Balas broadcast pencarian dari app (hanya memberi tahu nama PC, bukan PIN)."""
    u = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    u.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    u.bind(("0.0.0.0", DISCOVERY_PORT))
    name = socket.gethostname()[:40].encode("ascii", "ignore")
    while True:
        data, addr = u.recvfrom(64)
        if data == b"NEKOPAD?":
            u.sendto(b"NEKOPAD!" + name, addr)


def check_pin(conn, ip):
    """Return True jika handshake benar. Balasan: 1 = ok, 0 = salah, 2 = terkunci."""
    count, until = fails.get(ip, (0, 0.0))
    if count >= MAX_FAILS and time.time() < until:
        conn.sendall(b"\x02")
        return False
    conn.settimeout(5)
    buf = b""
    while len(buf) < 9:
        chunk = conn.recv(9 - len(buf))
        if not chunk:
            return False
        buf += chunk
    conn.settimeout(None)
    ok = hmac.compare_digest(buf, b"NP1" + PIN.encode())
    if ok:
        fails.pop(ip, None)
        conn.sendall(b"\x01")
        return True
    count += 1
    fails[ip] = (count, time.time() + LOCK_SECONDS)
    conn.sendall(b"\x00")
    return False


def main():
    pad = vg.VX360Gamepad()
    threading.Thread(target=discovery, daemon=True).start()
    srv = socket.socket()
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("0.0.0.0", PORT))
    srv.listen(1)
    print("=" * 30)
    print(f"  PIN NekoPad:  {PIN}")
    print("=" * 30)
    print(f"Menunggu HP di port {PORT} ...")
    while True:
        conn, addr = srv.accept()
        conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        try:
            if not check_pin(conn, addr[0]):
                print("Ditolak:", addr[0])
                conn.close()
                continue
        except OSError:
            conn.close()
            continue
        print("HP terhubung:", addr)
        buf = b""
        try:
            while True:
                data = conn.recv(256)
                if not data:
                    break
                buf += data
                while len(buf) >= FRAME:
                    frame, buf = buf[:FRAME], buf[FRAME:]
                    apply(pad, frame)
        except OSError:
            pass
        finally:
            conn.close()
            pad.reset()
            pad.update()
            print("HP terputus")


if __name__ == "__main__":
    main()
