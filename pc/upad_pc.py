"""
Upad untuk PC (Windows): terima input dari app Upad di HP dan jadikan gamepad Xbox 360 virtual.
Buka program, lalu pindai QR yang muncul dari app Upad di HP (satu Wi-Fi, atau kabel USB + adb reverse).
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
import json
import tkinter as tk
from tkinter import messagebox

import customtkinter as ctk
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
    base = os.path.join(os.environ.get("APPDATA") or os.path.expanduser("~"), "Upad")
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
    """Tiap HP yang dicolok (USB debugging aktif): adb reverse + buka Upad dan sambung otomatis."""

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
                         "-d", f"'{uri}'", "-n", "nafa.nekolabs.Upadwasnekopad/nafa.nekolabs.nekopad.MainActivity"])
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
        """Dengarkan pengumuman HP Upad di jaringan (deteksi otomatis)."""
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
            self.events.put(("error", f"Port {PORT} tidak bisa dipakai: {e}. Tutup Upad lain yang masih jalan."))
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


# ---------------------------------------------------------------- UI

ACCENTS = {
    "Biru": ("#3b82f6", "#2563eb"),
    "Hijau": ("#22c55e", "#16a34a"),
    "Ungu": ("#8b5cf6", "#7c3aed"),
    "Oranye": ("#f97316", "#ea580c"),
    "Merah muda": ("#ec4899", "#db2777"),
}
PLAYER_COLORS = ["#3b82f6", "#ef4444", "#22c55e", "#eab308"]  # warna cincin Xbox
MODES = {"Gelap": "dark", "Terang": "light", "Sistem": "system"}

DEFAULT_SETTINGS = {"mode": "Gelap", "accent": "Biru", "usb": True, "qr_size": 250}


def settings_path():
    base = os.path.join(os.environ.get("APPDATA") or os.path.expanduser("~"), "Upad")
    return base, os.path.join(base, "settings.json")


def load_settings():
    s = dict(DEFAULT_SETTINGS)
    try:
        with open(settings_path()[1]) as f:
            s.update(json.load(f))
    except (OSError, ValueError):
        pass
    if s["mode"] not in MODES:
        s["mode"] = "Gelap"
    if s["accent"] not in ACCENTS:
        s["accent"] = "Biru"
    return s


def save_settings(s):
    try:
        base, path = settings_path()
        os.makedirs(base, exist_ok=True)
        with open(path, "w") as f:
            json.dump(s, f)
    except OSError:
        pass


def lerp_hex(a, b, t):
    a = a.lstrip("#")
    b = b.lstrip("#")
    ca = [int(a[i:i + 2], 16) for i in (0, 2, 4)]
    cb = [int(b[i:i + 2], 16) for i in (0, 2, 4)]
    return "#%02x%02x%02x" % tuple(int(x + (y - x) * t) for x, y in zip(ca, cb))


class App(ctk.CTk):
    def __init__(self):
        self.cfg = load_settings()
        ctk.set_appearance_mode(MODES[self.cfg["mode"]])
        super().__init__()
        self.title("Upad PC")
        self.geometry("900x640")
        self.minsize(900, 640)
        self.events = queue.Queue()
        self.server = Server(self.events)
        self.ready = False
        self.wait_driver_until = 0.0
        self.next_driver_check = 0.0
        self.accent_widgets = []   # (widget, kind) supaya warna aksen bisa diganti langsung
        self.phone_sig = None
        self.pulse_on = True
        self.status_color = "#22c55e"
        self.prev_conn = [False] * MAX_PLAYERS
        self.qr_image = None

        self.grid_columnconfigure(0, weight=1)
        self.grid_rowconfigure(1, weight=1)
        self.build_header()
        self.tabs = ctk.CTkTabview(self, corner_radius=14, command=self.on_tab)
        self.tabs.grid(row=1, column=0, sticky="nsew", padx=16, pady=(4, 16))
        self.tab_connect = self.tabs.add("Sambung")
        self.tab_settings = self.tabs.add("Pengaturan")
        self.build_connect_tab()
        self.build_settings_tab()
        self.apply_accent()

        self.server.start()
        self.usb = UsbManager(self.server, self.events)
        self.usb.enabled = bool(self.cfg["usb"])
        self.usb.start()
        self.refresh_qr()
        self.update_idletasks()
        self.geo = "900x640"
        self.bind("<Map>", self.on_map)
        self.check_driver(first=True)
        self.pulse()
        self.poll()
        try:
            self.attributes("-alpha", 0.0)
            self.fade_in(0.0)
        except tk.TclError:
            pass

    # ---------- bagian UI ----------

    def accent(self, kind="fg"):
        a = ACCENTS[self.cfg["accent"]]
        return a[0] if kind == "fg" else a[1]

    def track(self, widget, kind="btn"):
        self.accent_widgets.append((widget, kind))
        return widget

    def apply_accent(self):
        for w, kind in self.accent_widgets:
            try:
                if kind == "btn":
                    w.configure(fg_color=self.accent(), hover_color=self.accent("hover"))
                elif kind == "switch":
                    w.configure(progress_color=self.accent())
                elif kind == "slider":
                    w.configure(progress_color=self.accent(), button_color=self.accent(),
                                button_hover_color=self.accent("hover"))
                elif kind == "seg":
                    w.configure(selected_color=self.accent(), selected_hover_color=self.accent("hover"))
                elif kind == "text":
                    w.configure(text_color=self.accent())
            except (tk.TclError, ValueError):
                pass
        try:
            self.tabs.configure(segmented_button_selected_color=self.accent(),
                                segmented_button_selected_hover_color=self.accent("hover"))
        except (tk.TclError, ValueError, AttributeError):
            pass

    def build_header(self):
        bar = ctk.CTkFrame(self, corner_radius=0, height=64)
        bar.grid(row=0, column=0, sticky="ew")
        bar.grid_columnconfigure(1, weight=1)
        ctk.CTkLabel(bar, text="🎮", font=ctk.CTkFont(size=30)).grid(row=0, column=0, padx=(18, 8), pady=10)
        title = ctk.CTkFrame(bar, fg_color="transparent")
        title.grid(row=0, column=1, sticky="w")
        self.track(ctk.CTkLabel(title, text="Upad PC", font=ctk.CTkFont(size=22, weight="bold")), "text").pack(anchor="w")
        ctk.CTkLabel(title, text="HP jadi gamepad Xbox 360 virtual (sampai 4 pemain)",
                     font=ctk.CTkFont(size=12), text_color=("gray35", "gray65")).pack(anchor="w")
        right = ctk.CTkFrame(bar, fg_color="transparent")
        right.grid(row=0, column=2, padx=18)
        self.dot = ctk.CTkLabel(right, text="●", font=ctk.CTkFont(size=18), text_color="#22c55e")
        self.dot.pack(side="left", padx=(0, 6))
        self.status = ctk.CTkLabel(right, text="Memulai...", font=ctk.CTkFont(size=13, weight="bold"),
                                   wraplength=360, justify="left")
        self.status.pack(side="left")

    def card(self, parent, title, row=0, col=0, **grid):
        f = ctk.CTkFrame(parent, corner_radius=16)
        f.grid(row=row, column=col, sticky="nsew", padx=8, pady=8, **grid)
        ctk.CTkLabel(f, text=title, font=ctk.CTkFont(size=15, weight="bold")).pack(anchor="w", padx=16, pady=(14, 6))
        return f

    def build_connect_tab(self):
        t = self.tab_connect
        t.grid_columnconfigure(0, weight=0)
        t.grid_columnconfigure(1, weight=1)
        t.grid_rowconfigure(0, weight=1)

        left = self.card(t, "Pindai QR dari HP", 0, 0)
        self.qr_label = ctk.CTkLabel(left, text="")
        self.qr_label.pack(padx=16, pady=4)
        self.pin_label = ctk.CTkLabel(left, text="", font=ctk.CTkFont(family="Consolas", size=30, weight="bold"))
        self.pin_label.pack()
        self.ip_label = ctk.CTkLabel(left, text="", font=ctk.CTkFont(size=12), text_color=("gray35", "gray65"),
                                     wraplength=260)
        self.ip_label.pack(pady=(0, 6))
        self.track(ctk.CTkButton(left, text="🔄  QR baru (ganti PIN)", command=self.renew, corner_radius=20, height=36)
                   ).pack(padx=16, pady=(0, 16))

        right = ctk.CTkFrame(t, fg_color="transparent")
        right.grid(row=0, column=1, sticky="nsew")
        right.grid_columnconfigure(0, weight=1)
        right.grid_rowconfigure(1, weight=1)

        pcard = self.card(right, "Pemain", 0, 0)
        self.slot_rows = []
        for i in range(MAX_PLAYERS):
            row = ctk.CTkFrame(pcard, corner_radius=12)
            row.pack(fill="x", padx=14, pady=4)
            badge = ctk.CTkLabel(row, text=f"P{i + 1}", width=38, height=30, corner_radius=15,
                                 fg_color=PLAYER_COLORS[i], text_color="white",
                                 font=ctk.CTkFont(size=13, weight="bold"))
            badge.pack(side="left", padx=10, pady=8)
            lab = ctk.CTkLabel(row, text="Kosong", anchor="w", font=ctk.CTkFont(size=13))
            lab.pack(side="left", fill="x", expand=True)
            self.slot_rows.append((row, lab))
        ctk.CTkLabel(pcard, text="", height=6).pack()

        dcard = self.card(right, "HP terdeteksi di jaringan", 1, 0)
        self.phone_frame = ctk.CTkScrollableFrame(dcard, fg_color="transparent", height=120)
        self.phone_frame.pack(fill="both", expand=True, padx=8, pady=(0, 10))
        ctk.CTkLabel(self.phone_frame, text="Buka Upad di HP (satu Wi-Fi) ...", text_color=("gray35", "gray65")).pack(pady=14)

    def build_settings_tab(self):
        t = self.tab_settings
        t.grid_columnconfigure(0, weight=1)
        t.grid_columnconfigure(1, weight=1)

        look = self.card(t, "🎨  Tampilan", 0, 0)
        ctk.CTkLabel(look, text="Mode", text_color=("gray35", "gray65")).pack(anchor="w", padx=16)
        self.mode_seg = ctk.CTkSegmentedButton(look, values=list(MODES), command=self.set_mode)
        self.mode_seg.set(self.cfg["mode"])
        self.mode_seg.pack(fill="x", padx=16, pady=(2, 10))
        self.track(self.mode_seg, "seg")
        ctk.CTkLabel(look, text="Warna aksen", text_color=("gray35", "gray65")).pack(anchor="w", padx=16)
        sw = ctk.CTkFrame(look, fg_color="transparent")
        sw.pack(fill="x", padx=16, pady=(4, 10))
        for name, (c, h) in ACCENTS.items():
            ctk.CTkButton(sw, text="", width=34, height=34, corner_radius=17, fg_color=c, hover_color=h,
                          command=lambda n=name: self.set_accent(n)).pack(side="left", padx=4)
        ctk.CTkLabel(look, text="Ukuran QR", text_color=("gray35", "gray65")).pack(anchor="w", padx=16)
        self.qr_slider = ctk.CTkSlider(look, from_=180, to=340, number_of_steps=16, command=self.set_qr_size)
        self.qr_slider.set(self.cfg["qr_size"])
        self.qr_slider.pack(fill="x", padx=16, pady=(2, 16))
        self.track(self.qr_slider, "slider")

        conn = self.card(t, "🔌  Koneksi", 0, 1)
        row = ctk.CTkFrame(conn, fg_color="transparent")
        row.pack(fill="x", padx=16, pady=6)
        ctk.CTkLabel(row, text="USB otomatis (colok kabel, USB debugging aktif)", wraplength=250, justify="left").pack(side="left")
        self.usb_switch = ctk.CTkSwitch(row, text="", command=self.toggle_usb)
        if self.cfg["usb"]:
            self.usb_switch.select()
        self.usb_switch.pack(side="right")
        self.track(self.usb_switch, "switch")
        ctk.CTkLabel(conn, text=f"Port {PORT} (TCP), pencarian {DISCOVERY_PORT}/{PHONE_LISTEN_PORT} (UDP).\nIzinkan di Windows Firewall untuk jaringan Private.",
                     justify="left", font=ctk.CTkFont(size=12), text_color=("gray35", "gray65")).pack(anchor="w", padx=16, pady=(4, 10))

        drv = self.card(t, "🧩  Driver gamepad (ViGEmBus)", 1, 0)
        self.drv_label = ctk.CTkLabel(drv, text="Memeriksa...", font=ctk.CTkFont(size=13))
        self.drv_label.pack(anchor="w", padx=16)
        self.drv_btn = self.track(ctk.CTkButton(drv, text="Pasang driver", command=self.install_driver,
                                                corner_radius=20, height=36))
        self.drv_btn.pack(anchor="w", padx=16, pady=(8, 16))

        about = self.card(t, "ℹ️  Tentang", 1, 1)
        ctk.CTkLabel(about, text="Upad PC\nPIN acak 6 digit, terkunci 1 menit setelah 5 kali salah.\nHP dikenali lewat ID, bukan IP.",
                     justify="left", font=ctk.CTkFont(size=12), text_color=("gray35", "gray65")).pack(anchor="w", padx=16, pady=(0, 6))
        ctk.CTkButton(about, text="Buka folder data", command=self.open_data, corner_radius=20, height=32,
                      fg_color=("gray75", "gray30"), hover_color=("gray65", "gray40"),
                      text_color=("gray10", "gray90")).pack(anchor="w", padx=16, pady=(4, 16))

    # ---------- aksi ----------

    def on_tab(self):
        pass

    def set_mode(self, v):
        self.cfg["mode"] = v
        ctk.set_appearance_mode(MODES[v])
        save_settings(self.cfg)

    def set_accent(self, name):
        self.cfg["accent"] = name
        save_settings(self.cfg)
        self.apply_accent()

    def set_qr_size(self, v):
        self.cfg["qr_size"] = int(v)
        save_settings(self.cfg)
        self.refresh_qr()

    def toggle_usb(self):
        on = bool(self.usb_switch.get())
        self.cfg["usb"] = on
        save_settings(self.cfg)
        self.usb.enabled = on
        if on:
            self.usb.reset_flag = True

    def open_data(self):
        base, _ = settings_path()
        os.makedirs(base, exist_ok=True)
        try:
            os.startfile(base)  # Windows
        except (AttributeError, OSError):
            pass

    def refresh_qr(self):
        ips = local_ips()
        payload = f"nekopad://v1?h={','.join(ips)}&p={PORT}&pin={self.server.pin}"
        qr = qrcode.QRCode(border=2, error_correction=qrcode.constants.ERROR_CORRECT_M)
        qr.add_data(payload)
        qr.make(fit=True)
        img = qr.make_image(fill_color="black", back_color="white").get_image().convert("RGB")
        size = int(self.cfg["qr_size"])
        self.qr_image = ctk.CTkImage(light_image=img, dark_image=img, size=(size, size))
        self.qr_label.configure(image=self.qr_image)
        self.pin_label.configure(text=" ".join(self.server.pin[i:i + 3] for i in (0, 3)))
        self.ip_label.configure(text="IP: " + (", ".join(ips) or "(tidak ada jaringan)") + f"   Port {PORT}")

    def renew(self):
        self.server.pin = Server.new_pin()
        self.refresh_qr()
        self.set_status("PIN diganti, pindai QR baru", "#22c55e")

    def set_status(self, text, color="#22c55e"):
        self.status.configure(text=text)
        self.status_color = color
        self.dot.configure(text_color=color)

    def check_driver(self, first=False):
        ok, err = driver_ready()
        self.ready = ok
        if ok:
            self.drv_label.configure(text="✅  Terpasang dan siap", text_color="#22c55e")
            self.drv_btn.configure(state="disabled")
            self.set_status("Siap. Menunggu HP... pindai QR", "#22c55e")
            return
        self.drv_label.configure(text="⚠️  Belum terpasang: " + (err or ""), text_color="#ef4444")
        self.drv_btn.configure(state="normal")
        if first:
            self.set_status("Driver ViGEmBus belum terpasang", "#ef4444")
            self.after(400, self.ask_driver)
        elif time.time() > self.wait_driver_until:
            self.set_status("Driver belum terdeteksi", "#ef4444")

    def ask_driver(self):
        if messagebox.askyesno("Upad PC", "Driver gamepad virtual (ViGEmBus) belum terpasang.\nPasang sekarang?"):
            self.install_driver()

    def install_driver(self):
        if run_installer():
            self.wait_driver_until = time.time() + 240
            self.next_driver_check = time.time() + 3
            self.set_status("Memasang driver... selesaikan jendela installer", "#eab308")
        else:
            messagebox.showinfo("ViGEmBus", "Installer gagal dijalankan (izin admin ditolak?). Coba lagi.")

    def connect_phone(self, ip):
        for pip, _n, slotno in self.server.phone_list():
            if pip == ip and slotno:
                self.set_status(f"HP ini sudah terhubung (Pemain {slotno})", "#22c55e")
                return
        try:
            self.server.request_phone(ip)
            self.set_status(f"Permintaan dikirim ke {ip}. Tap Izinkan di HP.", "#eab308")
        except OSError as e:
            self.set_status(f"Gagal mengirim: {e}", "#ef4444")

    def show_window(self):
        self.deiconify()
        self.state("normal")
        self.lift()
        self.attributes("-topmost", True)
        self.after(400, lambda: self.attributes("-topmost", False))
        self.focus_force()

    def on_map(self, event):
        # Setelah minimize lalu dibuka lagi: paksa ukuran dan gambar ulang.
        if event.widget is self:
            self.after(60, self.fix_window)

    def fix_window(self):
        try:
            self.geometry(self.geo)
            self.update_idletasks()
            self.refresh_qr()
        except tk.TclError:
            pass

    # ---------- animasi ----------

    def fade_in(self, a):
        a = min(1.0, a + 0.08)
        try:
            self.attributes("-alpha", a)
        except tk.TclError:
            return
        if a < 1.0:
            self.after(18, lambda: self.fade_in(a))

    def pulse(self):
        self.pulse_on = not self.pulse_on
        waiting = self.status_color in ("#22c55e", "#eab308")
        try:
            self.dot.configure(text_color=self.status_color if (self.pulse_on or not waiting) else
                               lerp_hex(self.status_color, "#808080", 0.55))
        except tk.TclError:
            return
        self.after(650, self.pulse)

    def flash(self, widget, step=0):
        if step > 12:
            try:
                widget.configure(fg_color=("gray86", "gray17"))
            except tk.TclError:
                pass
            return
        t = step / 12.0
        base = "#2b2b2b" if ctk.get_appearance_mode() == "Dark" else "#dbdbdb"
        try:
            widget.configure(fg_color=lerp_hex(self.accent(), base, t))
        except tk.TclError:
            return
        self.after(30, lambda: self.flash(widget, step + 1))

    # ---------- loop ----------

    def rebuild_phones(self, phones):
        for w in self.phone_frame.winfo_children():
            w.destroy()
        if not phones:
            ctk.CTkLabel(self.phone_frame, text="Buka Upad di HP (satu Wi-Fi) ...",
                         text_color=("gray35", "gray65")).pack(pady=14)
            return
        for ip, name, slotno in phones:
            row = ctk.CTkFrame(self.phone_frame, corner_radius=12)
            row.pack(fill="x", padx=2, pady=3)
            ctk.CTkLabel(row, text="📱", font=ctk.CTkFont(size=20)).pack(side="left", padx=(10, 6), pady=8)
            info = ctk.CTkFrame(row, fg_color="transparent")
            info.pack(side="left", fill="x", expand=True)
            ctk.CTkLabel(info, text=name, anchor="w", font=ctk.CTkFont(size=13, weight="bold")).pack(anchor="w")
            ctk.CTkLabel(info, text=ip, anchor="w", font=ctk.CTkFont(size=11),
                         text_color=("gray35", "gray65")).pack(anchor="w")
            if slotno:
                ctk.CTkLabel(row, text=f"Pemain {slotno}", fg_color=PLAYER_COLORS[slotno - 1], corner_radius=12,
                             text_color="white", width=80, height=28).pack(side="right", padx=10)
            else:
                b = ctk.CTkButton(row, text="Sambungkan", width=110, height=30, corner_radius=15,
                                  fg_color=self.accent(), hover_color=self.accent("hover"),
                                  command=lambda i=ip: self.connect_phone(i))
                b.pack(side="right", padx=10)

    def poll(self):
        try:
            while True:
                kind, val = self.events.get_nowait()
                if kind == "show":
                    self.show_window()
                elif kind == "error":
                    self.set_status(val, "#ef4444")
                elif kind == "status":
                    self.set_status(val, "#eab308")
        except queue.Empty:
            pass

        for i, ((row, lab), text) in enumerate(zip(self.slot_rows, self.server.slot_text())):
            conn = self.server.slots[i].conn is not None
            shown = text.split(": ", 1)[1].replace("terhubung", "Terhubung").replace("kosong", "Kosong")
            if lab.cget("text") != shown:
                lab.configure(text=shown, text_color=("black", "white") if conn else ("gray35", "gray65"))
            if conn and not self.prev_conn[i]:
                self.flash(row)
                self.set_status(f"Pemain {i + 1} terhubung", "#22c55e")
            self.prev_conn[i] = conn

        phones = self.server.phone_list()
        sig = tuple(phones)
        if sig != self.phone_sig:
            self.phone_sig = sig
            self.rebuild_phones(phones)

        if not self.ready and time.time() < self.wait_driver_until and time.time() >= self.next_driver_check:
            self.next_driver_check = time.time() + 3
            self.check_driver()
        self.after(250, self.poll)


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
    App().mainloop()


if __name__ == "__main__":
    main()
