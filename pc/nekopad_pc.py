"""
NekoPad untuk PC (Windows): terima input dari app NekoPad di HP dan jadikan gamepad Xbox 360 virtual.
Buka program, lalu pindai QR yang muncul dari app NekoPad di HP (satu Wi-Fi, atau kabel USB + adb reverse).
Perlu driver ViGEmBus (program menawarkan pemasangan otomatis jika belum ada).
"""
import ctypes
import hmac
import os
import queue
import secrets
import socket
import subprocess
import sys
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
CONTROL_PORT = 26762
PHONE_ANNOUNCE_PORT = 26763
PHONE_LISTEN_PORT = 26764
MAX_PLAYERS = 4
INSTALLER = "ViGEmBus_Setup_1.22.0.exe"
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


def pc_id():
    """ID tetap untuk PC ini, supaya HP bisa mengingat izin 'selalu izinkan'."""
    base = os.path.join(os.environ.get("APPDATA") or os.path.expanduser("~"), "NekoPad")
    path = os.path.join(base, "id.txt")
    try:
        with open(path) as f:
            v = f.read().strip()
        if v:
            return v
    except OSError:
        pass
    v = secrets.token_hex(8)
    try:
        os.makedirs(base, exist_ok=True)
        with open(path, "w") as f:
            f.write(v)
    except OSError:
        pass
    return v


def resource_path(name):
    base = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
    return os.path.join(base, name)


def driver_ready():
    """Coba pasang gamepad virtual sesaat untuk memastikan driver ViGEmBus ada."""
    if vg is None:
        return False, "Modul vgamepad gagal dimuat: " + str(VG_ERROR)
    try:
        p = vg.VX360Gamepad()
        del p
        return True, None
    except Exception as e:  # noqa: BLE001
        return False, str(e) or e.__class__.__name__


def run_installer():
    """Jalankan installer ViGEmBus yang ikut di dalam program (minta izin admin)."""
    path = resource_path(INSTALLER)
    if not os.path.exists(path):
        return False
    r = ctypes.windll.shell32.ShellExecuteW(None, "runas", path, "/passive /norestart", None, 1)
    return r > 32


def adb_path():
    p = resource_path(os.path.join("adb", "adb.exe"))
    return p if os.path.exists(p) else None


def run_adb(args, timeout=8):
    exe = adb_path()
    if not exe:
        return None
    flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
    try:
        r = subprocess.run([exe] + args, capture_output=True, text=True, timeout=timeout, creationflags=flags)
        return r.stdout
    except (OSError, subprocess.SubprocessError):
        return None


def adb_devices():
    out = run_adb(["devices"])
    if out is None:
        return None
    res = []
    for line in out.splitlines()[1:]:
        parts = line.split()
        if len(parts) >= 2 and parts[1] == "device":
            res.append(parts[0])
    return res


class UsbManager(threading.Thread):
    """Tiap HP yang dicolok (USB debugging aktif): adb reverse + buka NekoPad dan sambung otomatis."""

    def __init__(self, server, events):
        super().__init__(daemon=True)
        self.server = server
        self.events = events
        self.enabled = True
        self.seen = set()
        self.reset_flag = False

    def run(self):
        while True:
            time.sleep(3)
            if not self.enabled or adb_path() is None:
                continue
            if self.reset_flag:
                self.seen.clear()
                self.reset_flag = False
            devs = adb_devices()
            if devs is None:
                continue
            for d in list(self.seen):
                if d not in devs:
                    self.seen.discard(d)
            for d in devs:
                if d in self.seen:
                    continue
                self.seen.add(d)
                run_adb(["-s", d, "reverse", f"tcp:{PORT}", f"tcp:{PORT}"])
                uri = f"nekopad://v1?h=127.0.0.1&p={PORT}&pin={self.server.pin}"
                run_adb(["-s", d, "shell", "am", "start", "-a", "android.intent.action.VIEW",
                         "-d", f"'{uri}'", "-n", "nafa.nekolabs.nekopad/.MainActivity"])
                self.events.put(("status", f"USB: HP {d} disiapkan, buka/izinkan di HP"))


class Slot:
    def __init__(self):
        self.pad = None
        self.conn = None
        self.ip = None
        self.dev = None
        self.lock = threading.Lock()


class Server:
    def __init__(self, events):
        self.events = events
        self.pin = self.new_pin()
        self.slots = [Slot() for _ in range(MAX_PLAYERS)]
        self.alloc_lock = threading.Lock()
        self.fails = {}
        self.phones = {}  # ip -> (nama, waktu terakhir terlihat, id perangkat)
        self.pcid = pc_id()

    @staticmethod
    def new_pin():
        return f"{secrets.randbelow(10**6):06d}"

    def start(self):
        threading.Thread(target=self.tcp_loop, daemon=True).start()
        threading.Thread(target=self.discovery_loop, daemon=True).start()
        threading.Thread(target=self.control_loop, daemon=True).start()
        threading.Thread(target=self.phone_loop, daemon=True).start()

    # ---- jaringan ----
    def control_loop(self):
        """Kalau program dibuka lagi, instance kedua menyuruh jendela ini muncul."""
        try:
            c = socket.socket()
            c.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            c.bind(("127.0.0.1", CONTROL_PORT))
            c.listen(2)
        except OSError:
            return
        while True:
            try:
                conn, _ = c.accept()
                conn.close()
                self.events.put(("show", None))
            except OSError:
                time.sleep(0.5)

    def phone_loop(self):
        """Dengarkan pengumuman HP NekoPad di jaringan (deteksi otomatis)."""
        try:
            u = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            u.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            u.bind(("0.0.0.0", PHONE_ANNOUNCE_PORT))
        except OSError:
            return
        while True:
            try:
                data, addr = u.recvfrom(256)
                t = data.decode("utf-8", "ignore")
                if t.startswith("NEKOPAD-PHONE|"):
                    parts = t.split("|")
                    name = parts[1][:30] if len(parts) > 1 else "HP"
                    dev = parts[2][:40] if len(parts) > 2 else ""
                    self.phones[addr[0]] = (name, time.time(), dev)
            except OSError:
                time.sleep(0.5)

    def request_phone(self, ip):
        """Minta HP menyambung ke PC ini; HP menampilkan konfirmasi."""
        host = socket.gethostname()[:30].replace("|", " ")
        msg = f"NEKOPAD-CONNECT|{self.pin}|{PORT}|{host}|{self.pcid}"
        u = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            u.sendto(msg.encode("utf-8"), (ip, PHONE_LISTEN_PORT))
        finally:
            u.close()

    def phone_list(self):
        """Daftar (ip, nama, nomor_pemain atau 0). Terhubung dikenali dari ID perangkat, bukan IP
        (HP lewat USB memakai 127.0.0.1)."""
        now = time.time()
        by_dev = {s.dev: i + 1 for i, s in enumerate(self.slots) if s.conn is not None}
        by_ip = {s.ip: i + 1 for i, s in enumerate(self.slots) if s.conn is not None}
        out = []
        for ip, (name, seen, dev) in list(self.phones.items()):
            if now - seen > 7:
                self.phones.pop(ip, None)
                continue
            out.append((ip, name, by_dev.get(dev) or by_ip.get(ip) or 0))
        return sorted(out)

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
            srv.listen(8)
        except OSError as e:
            self.events.put(("error", f"Port {PORT} tidak bisa dipakai: {e}. Tutup NekoPad lain yang masih jalan."))
            return
        while True:
            try:
                conn, addr = srv.accept()
            except OSError:
                continue
            threading.Thread(target=self.handle, args=(conn, addr[0]), daemon=True).start()

    @staticmethod
    def read_exact(conn, n):
        buf = b""
        while len(buf) < n:
            chunk = conn.recv(n - len(buf))
            if not chunk:
                raise OSError("closed")
            buf += chunk
        return buf

    def check_pin(self, conn, ip):
        """Return (hasil, id_perangkat). hasil: 'ok' | 'bad' | 'locked' | 'drop'."""
        count, until = self.fails.get(ip, (0, 0.0))
        if count >= MAX_FAILS and time.time() < until:
            return "locked", ip
        conn.settimeout(5)
        try:
            head = self.read_exact(conn, 9)
            dev = ip
            if head[:3] == b"NP2":
                n = self.read_exact(conn, 1)[0]
                if n > 40:
                    return "drop", ip
                dev = self.read_exact(conn, n).decode("ascii", "ignore") if n else ip
        except OSError:
            return "drop", ip
        conn.settimeout(None)
        if head[:2] == b"NP" and hmac.compare_digest(head[3:9], self.pin.encode()):
            self.fails.pop(ip, None)
            return "ok", dev
        self.fails[ip] = (count + 1, time.time() + LOCK_SECONDS)
        return "bad", dev

    def take_slot(self, conn, ip, dev):
        """Cari slot: HP yang sama (ID perangkat sama) memakai slot lamanya, selain itu slot kosong pertama."""
        with self.alloc_lock:
            idx = next((i for i, s in enumerate(self.slots) if s.conn is not None and s.dev == dev), None)
            if idx is None:
                idx = next((i for i, s in enumerate(self.slots) if s.conn is None), None)
            if idx is None:
                return None, "full"
            slot = self.slots[idx]
            old = slot.conn
            with slot.lock:
                if slot.pad is None:
                    try:
                        slot.pad = vg.VX360Gamepad()
                    except Exception as e:  # noqa: BLE001
                        return None, "driver:" + (str(e) or e.__class__.__name__)
            slot.conn = conn
            slot.ip = ip
            slot.dev = dev
        if old is not None:
            try:
                old.close()
            except OSError:
                pass
        return idx, None

    def handle(self, conn, ip):
        idx = None
        try:
            conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            res, dev = self.check_pin(conn, ip)
            if res == "locked":
                conn.sendall(b"\x02")
            elif res == "bad":
                conn.sendall(b"\x00")
                self.events.put(("status", f"Ditolak: {ip} (PIN salah)"))
            if res != "ok":
                conn.close()
                return
            idx, err = self.take_slot(conn, ip, dev)
            if idx is None:
                if err == "full":
                    conn.sendall(b"\x03")
                    self.events.put(("status", f"Ditolak: {ip} (4 pemain penuh)"))
                else:
                    conn.sendall(b"\x04")
                    self.events.put(("error", "Gamepad virtual gagal dibuat: " + err))
                conn.close()
                return
            conn.sendall(bytes([1, idx + 1]))
        except OSError:
            try:
                conn.close()
            except OSError:
                pass
            return

        slot = self.slots[idx]
        buf = b""
        try:
            while True:
                data = conn.recv(256)
                if not data:
                    break
                buf += data
                while len(buf) >= FRAME:
                    frame, buf = buf[:FRAME], buf[FRAME:]
                    self.apply(slot, frame)
        except OSError:
            pass
        finally:
            try:
                conn.close()
            except OSError:
                pass
            with self.alloc_lock:
                mine = slot.conn is conn
                if mine:
                    slot.conn = None
                    slot.ip = None
                    slot.dev = None
            if mine:
                with slot.lock:
                    pad, slot.pad = slot.pad, None
                    if pad is not None:
                        try:
                            pad.reset()
                            pad.update()
                        except Exception:  # noqa: BLE001
                            pass
                    del pad

    def apply(self, slot, f):
        with slot.lock:
            pad = slot.pad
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

    def slot_text(self):
        out = []
        for i, s in enumerate(self.slots):
            out.append(f"Pemain {i + 1}: " + (f"terhubung ({'USB' if s.ip == '127.0.0.1' else s.ip})" if s.conn is not None else "kosong"))
        return out


class App:
    def __init__(self, root):
        self.root = root
        root.title("NekoPad PC")
        root.configure(bg="#1b1c1f")
        root.resizable(False, False)
        self.events = queue.Queue()
        self.server = Server(self.events)
        self.ready = False
        self.wait_driver_until = 0.0
        self.next_driver_check = 0.0
        self.qr_img = None

        tk.Label(root, text="NekoPad PC", font=("Segoe UI", 18, "bold"), fg="#e8e8ec", bg="#1b1c1f").pack(pady=(14, 0))
        tk.Label(root, text="Buka app NekoPad di HP, tap menu lalu \"Pindai QR\" (maks 4 HP)",
                 font=("Segoe UI", 10), fg="#9a9ca6", bg="#1b1c1f").pack()
        self.canvas = tk.Canvas(root, width=300, height=300, bg="white", highlightthickness=0)
        self.canvas.pack(padx=24, pady=12)
        self.info = tk.Label(root, text="", font=("Consolas", 10), fg="#e8e8ec", bg="#1b1c1f", justify="center")
        self.info.pack()
        tk.Label(root, text="HP terdeteksi di jaringan (pilih lalu Sambungkan)", font=("Segoe UI", 9),
                 fg="#9a9ca6", bg="#1b1c1f").pack(pady=(10, 0))
        self.phone_box = tk.Listbox(root, height=4, width=40, font=("Segoe UI", 10), activestyle="none",
                                    exportselection=False)
        self.phone_box.pack()
        self.phone_ips = []
        tk.Button(root, text="Sambungkan HP terpilih", command=self.connect_selected).pack(pady=4)
        self.slot_labels = []
        for _ in range(MAX_PLAYERS):
            lb = tk.Label(root, text="", font=("Segoe UI", 10), fg="#e8e8ec", bg="#1b1c1f", anchor="w", width=34)
            lb.pack()
            self.slot_labels.append(lb)
        self.status = tk.Label(root, text="", font=("Segoe UI", 10, "bold"), fg="#6cc070", bg="#1b1c1f",
                               wraplength=330, justify="center")
        self.status.pack(pady=8)
        row = tk.Frame(root, bg="#1b1c1f")
        row.pack(pady=(0, 14))
        tk.Button(row, text="QR baru (ganti PIN)", command=self.renew).pack(side="left", padx=4)
        self.drv_btn = tk.Button(row, text="Pasang driver ViGEmBus", command=self.install_driver)
        self.drv_btn.pack(side="left", padx=4)

        self.usb_var = tk.BooleanVar(value=True)
        tk.Checkbutton(root, text="USB otomatis (colok kabel, USB debugging aktif)", variable=self.usb_var,
                       command=self.toggle_usb, fg="#e8e8ec", bg="#1b1c1f", selectcolor="#33353c",
                       activebackground="#1b1c1f", activeforeground="#e8e8ec").pack()
        self.server.start()
        self.usb = UsbManager(self.server, self.events)
        self.usb.start()
        self.refresh_qr()
        self.check_driver(first=True)
        root.update_idletasks()
        self.geo = f"{root.winfo_reqwidth()}x{root.winfo_reqheight()}"
        root.geometry(self.geo)
        root.bind("<Map>", self.on_map)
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
        size = cell * n
        img = tk.PhotoImage(width=size, height=size)
        rows = []
        for rowm in m:
            line = "{" + " ".join(("#000000" if v else "#ffffff") for v in rowm for _ in range(cell)) + "}"
            rows.extend([line] * cell)
        img.put(" ".join(rows))
        self.qr_img = img
        self.canvas.delete("all")
        off = (300 - size) // 2
        self.canvas.create_image(off, off, anchor="nw", image=img)
        self.info.config(text=f"PIN {self.server.pin}   Port {PORT}\nIP: {', '.join(ips) or '(tidak ada jaringan)'}")

    def toggle_usb(self):
        self.usb.enabled = self.usb_var.get()
        if self.usb.enabled:
            self.usb.reset_flag = True

    def on_map(self, event):
        # Setelah minimize lalu dibuka lagi, jendela Tk bisa tampil kosong/ciut: paksa ukuran dan gambar ulang.
        if event.widget is self.root:
            self.root.after(40, self.fix_window)

    def fix_window(self):
        try:
            self.root.geometry(self.geo)
            self.root.update_idletasks()
            self.refresh_qr()
            self.root.update()
        except tk.TclError:
            pass

    def connect_selected(self):
        sel = self.phone_box.curselection()
        if not sel or sel[0] >= len(self.phone_ips):
            self.set_status("Pilih HP dulu di daftar", "#d7b332")
            return
        ip = self.phone_ips[sel[0]]
        for pip, _n, slotno in self.server.phone_list():
            if pip == ip and slotno:
                self.set_status(f"HP ini sudah terhubung (Pemain {slotno}).", "#6cc070")
                return
        try:
            self.server.request_phone(ip)
            self.set_status(f"Permintaan dikirim ke {ip}. Tap Izinkan di HP.", "#d7b332")
        except OSError as e:
            self.set_status(f"Gagal mengirim: {e}", "#e0626c")

    def refresh_phones(self):
        phones = self.server.phone_list()
        ips = [p[0] for p in phones]
        texts = [f"{n} ({ip})" + (f"  [terhubung: Pemain {c}]" if c else "") for ip, n, c in phones]
        cur = self.phone_box.get(0, "end")
        if tuple(texts) != tuple(cur):
            sel = self.phone_box.curselection()
            keep = self.phone_ips[sel[0]] if sel and sel[0] < len(self.phone_ips) else None
            self.phone_box.delete(0, "end")
            for t in texts:
                self.phone_box.insert("end", t)
            if keep in ips:
                self.phone_box.selection_set(ips.index(keep))
        self.phone_ips = ips

    def renew(self):
        self.server.pin = Server.new_pin()
        self.refresh_qr()
        self.set_status("PIN diganti, pindai QR baru", "#6cc070")

    def set_status(self, text, color="#6cc070"):
        self.status.config(text=text, fg=color)

    def check_driver(self, first=False):
        ok, err = driver_ready()
        self.ready = ok
        if ok:
            self.drv_btn.config(state="disabled")
            self.set_status("Siap. Menunggu HP... pindai QR dari app NekoPad", "#6cc070")
            return
        self.drv_btn.config(state="normal")
        if first:
            self.set_status("Driver ViGEmBus belum terpasang.", "#e0626c")
            if messagebox.askyesno("NekoPad PC", "Driver gamepad virtual (ViGEmBus) belum terpasang.\nPasang sekarang?"):
                self.install_driver()
        elif time.time() > self.wait_driver_until:
            self.set_status("Driver belum terdeteksi: " + (err or ""), "#e0626c")

    def install_driver(self):
        if run_installer():
            self.wait_driver_until = time.time() + 240
            self.next_driver_check = time.time() + 3
            self.set_status("Memasang driver... selesaikan jendela installer.", "#d7b332")
        else:
            messagebox.showinfo("ViGEmBus", "Installer gagal dijalankan (izin admin ditolak?). Coba lagi.")

    def show_window(self):
        r = self.root
        r.deiconify()
        r.state("normal")
        r.lift()
        r.attributes("-topmost", True)
        r.after(400, lambda: r.attributes("-topmost", False))
        r.focus_force()

    def poll(self):
        try:
            while True:
                kind, val = self.events.get_nowait()
                if kind == "show":
                    self.show_window()
                elif kind == "error":
                    self.set_status(val, "#e0626c")
                elif kind == "status":
                    self.set_status(val, "#d7b332")
        except queue.Empty:
            pass
        self.refresh_phones()
        for lb, t in zip(self.slot_labels, self.server.slot_text()):
            if lb.cget("text") != t:
                lb.config(text=t)
        if not self.ready and time.time() < self.wait_driver_until and time.time() >= self.next_driver_check:
            self.next_driver_check = time.time() + 3
            self.check_driver()
        self.root.after(150, self.poll)


def notify_existing():
    try:
        c = socket.create_connection(("127.0.0.1", CONTROL_PORT), 1)
        c.sendall(b"SHOW")
        c.close()
        return True
    except OSError:
        return False


def main():
    if notify_existing():
        return
    root = tk.Tk()
    App(root)
    root.mainloop()


if __name__ == "__main__":
    main()
