"""
NekoPad untuk PC (Windows): terima input dari app NekoPad di HP dan jadikan gamepad Xbox 360 virtual.
Buka program, lalu pindai QR yang muncul dari app NekoPad di HP (satu Wi-Fi, atau kabel USB + adb reverse).
Perlu driver ViGEmBus (program menawarkan pemasangan otomatis jika belum ada).
"""
import hmac
import os
import queue
import secrets
import socket
import subprocess
import threading
import time
import tkinter as tk
from tkinter import messagebox

import qrcode

try:
    import vgamepad as vg
    VG_ERROR = None
except Exception as e:  # noqa: BLE001
    vg = None
    VG_ERROR = str(e)

PORT = 26760
DISCOVERY_PORT = 26761
FRAME = 9
MAX_FAILS = 5
LOCK_SECONDS = 60
VIGEM_RELEASES = "https://github.com/nefarius/ViGEmBus/releases"


def local_ips():
    ips = []
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("10.255.255.255", 1))  # tidak mengirim paket, hanya memilih antarmuka utama
        ips.append(s.getsockname()[0])
        s.close()
    except OSError:
        pass
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            ip = info[4][0]
            if ip not in ips:
                ips.append(ip)
    except OSError:
        pass
    return [i for i in ips if not i.startswith(("127.", "169.254.", "0."))]


class Server:
    def __init__(self, events):
        self.events = events
        self.pin = self.new_pin()
        self.pad = None
        self.pad_lock = threading.Lock()
        self.fails = {}
        self.current = None
        self.cur_lock = threading.Lock()
        self.pad_error = None
        self.make_pad()

    @staticmethod
    def new_pin():
        return f"{secrets.randbelow(10**6):06d}"

    def make_pad(self):
        if vg is None:
            self.pad_error = "Modul vgamepad gagal dimuat: " + str(VG_ERROR)
            return
        try:
            self.pad = vg.VX360Gamepad()
            self.pad_error = None
        except Exception as e:  # noqa: BLE001
            self.pad = None
            self.pad_error = str(e) or e.__class__.__name__

    def start(self):
        threading.Thread(target=self.tcp_loop, daemon=True).start()
        threading.Thread(target=self.discovery_loop, daemon=True).start()

    # ---- jaringan ----
    def discovery_loop(self):
        try:
            u = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            u.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            u.bind(("0.0.0.0", DISCOVERY_PORT))
        except OSError:
            return
        name = socket.gethostname()[:40].encode("ascii", "ignore")
        while True:
            try:
                data, addr = u.recvfrom(64)
                if data == b"NEKOPAD?":
                    u.sendto(b"NEKOPAD!" + name, addr)
            except OSError:
                time.sleep(0.5)

    def tcp_loop(self):
        try:
            srv = socket.socket()
            srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            srv.bind(("0.0.0.0", PORT))
            srv.listen(4)
        except OSError as e:
            self.events.put(("error", f"Port {PORT} tidak bisa dipakai: {e}. Tutup NekoPad lain yang masih jalan."))
            return
        self.events.put(("status", "Menunggu HP... pindai QR dari app NekoPad"))
        while True:
            try:
                conn, addr = srv.accept()
            except OSError:
                continue
            threading.Thread(target=self.handle, args=(conn, addr[0]), daemon=True).start()

    def check_pin(self, conn, ip):
        count, until = self.fails.get(ip, (0, 0.0))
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
        if hmac.compare_digest(buf, b"NP1" + self.pin.encode()):
            self.fails.pop(ip, None)
            conn.sendall(b"\x01")
            return True
        self.fails[ip] = (count + 1, time.time() + LOCK_SECONDS)
        conn.sendall(b"\x00")
        return False

    def handle(self, conn, ip):
        try:
            conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            if not self.check_pin(conn, ip):
                self.events.put(("status", f"Ditolak: {ip} (PIN salah / terkunci)"))
                conn.close()
                return
        except OSError:
            conn.close()
            return
        with self.cur_lock:
            old = self.current
            self.current = conn
        if old is not None:
            try:
                old.close()
            except OSError:
                pass
        self.events.put(("connected", ip))
        buf = b""
        try:
            while True:
                data = conn.recv(256)
                if not data:
                    break
                buf += data
                while len(buf) >= FRAME:
                    frame, buf = buf[:FRAME], buf[FRAME:]
                    self.apply(frame)
        except OSError:
            pass
        finally:
            try:
                conn.close()
            except OSError:
                pass
            with self.cur_lock:
                mine = self.current is conn
                if mine:
                    self.current = None
            if mine:
                self.reset_pad()
                self.events.put(("disconnected", ip))

    # ---- gamepad ----
    def reset_pad(self):
        with self.pad_lock:
            if self.pad:
                self.pad.reset()
                self.pad.update()

    def apply(self, f):
        with self.pad_lock:
            pad = self.pad
            if pad is None:
                return
            B = vg.XUSB_BUTTON
            btns = {
                0: B.XUSB_GAMEPAD_A, 1: B.XUSB_GAMEPAD_B, 2: B.XUSB_GAMEPAD_X, 3: B.XUSB_GAMEPAD_Y,
                4: B.XUSB_GAMEPAD_LEFT_SHOULDER, 5: B.XUSB_GAMEPAD_RIGHT_SHOULDER,
                6: B.XUSB_GAMEPAD_BACK, 7: B.XUSB_GAMEPAD_START,
                8: B.XUSB_GAMEPAD_LEFT_THUMB, 9: B.XUSB_GAMEPAD_RIGHT_THUMB,
                10: B.XUSB_GAMEPAD_GUIDE,
            }
            hat = {
                0: B.XUSB_GAMEPAD_DPAD_UP,
                1: B.XUSB_GAMEPAD_DPAD_UP | B.XUSB_GAMEPAD_DPAD_RIGHT,
                2: B.XUSB_GAMEPAD_DPAD_RIGHT,
                3: B.XUSB_GAMEPAD_DPAD_RIGHT | B.XUSB_GAMEPAD_DPAD_DOWN,
                4: B.XUSB_GAMEPAD_DPAD_DOWN,
                5: B.XUSB_GAMEPAD_DPAD_DOWN | B.XUSB_GAMEPAD_DPAD_LEFT,
                6: B.XUSB_GAMEPAD_DPAD_LEFT,
                7: B.XUSB_GAMEPAD_DPAD_LEFT | B.XUSB_GAMEPAD_DPAD_UP,
            }
            mask = f[0] | (f[1] << 8)
            for bit, b in btns.items():
                if mask & (1 << bit):
                    pad.press_button(button=b)
                else:
                    pad.release_button(button=b)
            for b in hat.values():
                pad.release_button(button=b)
            h = f[2] & 0x0F
            if h in hat:
                pad.press_button(button=hat[h])

            def s8(v):
                return v - 256 if v > 127 else v

            def ax(v):
                return max(-32767, min(32767, s8(v) * 258))

            pad.left_joystick(x_value=ax(f[3]), y_value=-ax(f[4]))
            pad.right_joystick(x_value=ax(f[5]), y_value=-ax(f[6]))
            pad.left_trigger(value=f[7])
            pad.right_trigger(value=f[8])
            pad.update()


def vigem_msi():
    if vg is None:
        return None
    base = os.path.join(os.path.dirname(vg.__file__), "win", "vigem", "install", "x64", "ViGEmBusSetup_x64.msi")
    return base if os.path.exists(base) else None


class App:
    def __init__(self, root):
        self.root = root
        root.title("NekoPad PC")
        root.configure(bg="#1b1c1f")
        root.resizable(False, False)
        self.events = queue.Queue()
        self.server = Server(self.events)

        tk.Label(root, text="NekoPad PC", font=("Segoe UI", 18, "bold"), fg="#e8e8ec", bg="#1b1c1f").pack(pady=(14, 0))
        tk.Label(root, text="Buka app NekoPad di HP, tap menu lalu \"Pindai QR\"", font=("Segoe UI", 10),
                 fg="#9a9ca6", bg="#1b1c1f").pack()
        self.canvas = tk.Canvas(root, width=300, height=300, bg="white", highlightthickness=0)
        self.canvas.pack(padx=24, pady=12)
        self.info = tk.Label(root, text="", font=("Consolas", 10), fg="#e8e8ec", bg="#1b1c1f", justify="center")
        self.info.pack()
        self.status = tk.Label(root, text="", font=("Segoe UI", 10, "bold"), fg="#6cc070", bg="#1b1c1f",
                               wraplength=330, justify="center")
        self.status.pack(pady=8)
        row = tk.Frame(root, bg="#1b1c1f")
        row.pack(pady=(0, 14))
        tk.Button(row, text="QR baru (ganti PIN)", command=self.renew).pack(side="left", padx=4)
        self.drv_btn = tk.Button(row, text="Pasang driver ViGEmBus", command=self.install_driver)
        self.drv_btn.pack(side="left", padx=4)

        self.server.start()
        self.refresh_qr()
        self.check_pad()
        self.poll()

    def refresh_qr(self):
        ips = local_ips()
        payload = f"nekopad://v1?h={','.join(ips)}&p={PORT}&pin={self.server.pin}"
        qr = qrcode.QRCode(border=2, error_correction=qrcode.constants.ERROR_CORRECT_M)
        qr.add_data(payload)
        qr.make(fit=True)
        m = qr.get_matrix()
        n = len(m)
        cell = max(1, 300 // n)
        off = (300 - cell * n) // 2
        self.canvas.delete("all")
        for y, rowm in enumerate(m):
            for x, v in enumerate(rowm):
                if v:
                    self.canvas.create_rectangle(off + x * cell, off + y * cell, off + (x + 1) * cell,
                                                 off + (y + 1) * cell, fill="black", outline="black")
        self.info.config(text=f"PIN {self.server.pin}   Port {PORT}\nIP: {', '.join(ips) or '(tidak ada jaringan)'}")

    def renew(self):
        self.server.pin = Server.new_pin()
        self.refresh_qr()
        self.set_status("PIN diganti, pindai QR baru", "#6cc070")

    def set_status(self, text, color="#6cc070"):
        self.status.config(text=text, fg=color)

    def check_pad(self):
        if self.server.pad is None:
            self.set_status("Gamepad virtual belum siap: pasang driver ViGEmBus dulu (tombol di bawah), "
                            "lalu buka ulang program.\n" + (self.server.pad_error or ""), "#e0626c")
        else:
            self.drv_btn.config(state="disabled")

    def install_driver(self):
        msi = vigem_msi()
        if not msi:
            messagebox.showinfo("ViGEmBus", "Installer tidak ditemukan. Unduh manual di:\n" + VIGEM_RELEASES)
            return
        subprocess.Popen(["msiexec", "/i", msi])
        messagebox.showinfo("ViGEmBus", "Selesaikan pemasangan driver, lalu tutup dan buka ulang NekoPad PC.")

    def poll(self):
        try:
            while True:
                kind, val = self.events.get_nowait()
                if kind == "connected":
                    self.set_status(f"HP terhubung ({val})", "#6cc070")
                elif kind == "disconnected":
                    self.set_status(f"HP terputus ({val}). Menunggu...", "#d7b332")
                elif kind == "error":
                    self.set_status(val, "#e0626c")
                elif self.server.pad is not None:
                    self.set_status(val, "#6cc070")
        except queue.Empty:
            pass
        self.root.after(150, self.poll)


def main():
    root = tk.Tk()
    App(root)
    root.mainloop()


if __name__ == "__main__":
    main()
