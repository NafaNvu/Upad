/* Helper root untuk NekoPad Host: membuat gamepad virtual (uinput) dari report 9 byte di stdin.
 * Pemakaian: su -c "libnekouinput.so <nomor pemain>" */
#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <unistd.h>

static int fd = -1;

static void emit(int type, int code, int val) {
    struct input_event e;
    memset(&e, 0, sizeof(e));
    e.type = type;
    e.code = code;
    e.value = val;
    if (write(fd, &e, sizeof(e)) < 0) { /* abaikan */ }
}

static int read_full(int in, unsigned char *buf, int n) {
    int got = 0;
    while (got < n) {
        int r = read(in, buf + got, n - got);
        if (r <= 0) return 0;
        got += r;
    }
    return 1;
}

static void set_abs(struct uinput_user_dev *u, int code, int mn, int mx, int flat) {
    ioctl(fd, UI_SET_ABSBIT, code);
    u->absmin[code] = mn;
    u->absmax[code] = mx;
    u->absflat[code] = flat;
}

int main(int argc, char **argv) {
    int slot = argc > 1 ? atoi(argv[1]) : 1;
    fd = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
    if (fd < 0) fd = open("/dev/input/uinput", O_WRONLY | O_NONBLOCK);
    if (fd < 0) { perror("uinput"); return 1; }

    /* kode tombol gaya xpad: A B X Y L1 R1 SELECT START MODE THUMBL THUMBR */
    static const int keymap[11] = {304, 305, 307, 308, 310, 311, 314, 315, 317, 318, 316};
    ioctl(fd, UI_SET_EVBIT, EV_KEY);
    ioctl(fd, UI_SET_EVBIT, EV_ABS);
    ioctl(fd, UI_SET_EVBIT, EV_SYN);
    for (int i = 0; i < 11; i++) ioctl(fd, UI_SET_KEYBIT, keymap[i]);

    struct uinput_user_dev u;
    memset(&u, 0, sizeof(u));
    snprintf(u.name, UINPUT_MAX_NAME_SIZE, "NekoPad Gamepad %d", slot);
    u.id.bustype = BUS_USB;
    u.id.vendor = 0x045e;   /* meniru Xbox 360 agar Android memakai keylayout gamepad */
    u.id.product = 0x028e;
    u.id.version = 0x0110;
    set_abs(&u, ABS_X, -32768, 32767, 128);
    set_abs(&u, ABS_Y, -32768, 32767, 128);
    set_abs(&u, ABS_RX, -32768, 32767, 128);
    set_abs(&u, ABS_RY, -32768, 32767, 128);
    set_abs(&u, ABS_Z, 0, 255, 0);
    set_abs(&u, ABS_RZ, 0, 255, 0);
    set_abs(&u, ABS_HAT0X, -1, 1, 0);
    set_abs(&u, ABS_HAT0Y, -1, 1, 0);
    if (write(fd, &u, sizeof(u)) < 0) { perror("write dev"); return 1; }
    if (ioctl(fd, UI_DEV_CREATE) < 0) { perror("create"); return 1; }

    static const int hx[9] = {0, 1, 1, 1, 0, -1, -1, -1, 0};
    static const int hy[9] = {-1, -1, 0, 1, 1, 1, 0, -1, 0};
    int last_btn = -1, last_hat = -2;
    int last[6] = {-99999, -99999, -99999, -99999, -1, -1};
    unsigned char b[9];
    while (read_full(0, b, 9)) {
        int mask = b[0] | (b[1] << 8);
        if (mask != last_btn) {
            for (int i = 0; i < 11; i++) {
                int now = (mask >> i) & 1;
                int was = last_btn < 0 ? -1 : (last_btn >> i) & 1;
                if (now != was) emit(EV_KEY, keymap[i], now);
            }
            last_btn = mask;
        }
        int hat = b[2] & 0x0F;
        if (hat > 8) hat = 8;
        if (hat != last_hat) {
            emit(EV_ABS, ABS_HAT0X, hx[hat]);
            emit(EV_ABS, ABS_HAT0Y, hy[hat]);
            last_hat = hat;
        }
        int v[6] = {(signed char)b[3] * 258, (signed char)b[4] * 258,
                    (signed char)b[5] * 258, (signed char)b[6] * 258, b[7], b[8]};
        static const int codes[6] = {ABS_X, ABS_Y, ABS_RX, ABS_RY, ABS_Z, ABS_RZ};
        for (int i = 0; i < 6; i++) {
            if (v[i] != last[i]) { emit(EV_ABS, codes[i], v[i]); last[i] = v[i]; }
        }
        emit(EV_SYN, SYN_REPORT, 0);
    }
    ioctl(fd, UI_DEV_DESTROY);
    close(fd);
    return 0;
}
