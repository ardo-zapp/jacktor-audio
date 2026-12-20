#!/system/bin/sh
# Jacktor Audio Framework (Universal Root / APatch / GKI) - Runtime Service
# Vendor-neutral: NO device-specific sysfs nodes or vendor spoofing.

MODDIR="${0%/*}"
CONF_DIR="$MODDIR/config"
LOG_FILE="/data/local/tmp/jacktor-audio.log"
mkdir -p "$CONF_DIR"

log() {
    echo "[$(date '+%Y-%m-%d %H:%M:%S')] $*" >> "$LOG_FILE" 2>/dev/null
}

log "=== Jacktor Audio Framework (Universal) Starting ==="

while [ "$(getprop sys.boot_completed)" != "1" ]; do
    sleep 2
done

# Ensure default credentials exist
if [ ! -f "$CONF_DIR/auth.conf" ]; then
    printf "username=root\npassword=furry2026\n" > "$CONF_DIR/auth.conf"
    chmod 600 "$CONF_DIR/auth.conf" 2>/dev/null
fi
[ ! -f "$CONF_DIR/httpd.conf" ] && printf "A:*\n" > "$CONF_DIR/httpd.conf"

# Conditional KPM verification (skip if kernel already provides /dev/ttyUSB*)
has_native_usb_serial() {
    for node in /dev/ttyUSB*; do [ -e "$node" ] && return 0; done
    [ -r /proc/tty/drivers ] && grep -qiE "usbserial|ttyUSB" /proc/tty/drivers 2>/dev/null && return 0
    [ -d /sys/bus/usb-serial ] || [ -d /sys/module/usbserial ] && return 0
    for drv in ch341 cp210x ftdi_sio pl2303; do [ -d "/sys/bus/usb/drivers/$drv" ] && return 0; done
    if [ -r /proc/config.gz ] && command -v zgrep >/dev/null 2>&1; then
        zgrep -qE "^CONFIG_USB_SERIAL(=y|=m)" /proc/config.gz 2>/dev/null && return 0
    fi
    return 1
}

if has_native_usb_serial; then
    log "[KPM-SKIP] Native /dev/ttyUSB* support active; skipping usb-serial.kpm."
else
    KREL="$(uname -r 2>/dev/null)"
    ARCH="$(uname -m 2>/dev/null)"
    KVER_MAJMIN="$(echo "$KREL" | sed -E 's/^([0-9]+\.[0-9]+).*/\1/')"
    KPM_SRC="$MODDIR/kpm/gki-${KVER_MAJMIN}/usb-serial.kpm"
    if [ -d /data/adb/ap ] && { [ "$ARCH" = "aarch64" ] || [ "$ARCH" = "arm64" ]; } && [ -f "$KPM_SRC" ]; then
        log "[KPM-READY] Matching GKI KPM available: $KPM_SRC"
    else
        log "[KPM-ABORT] No native ttyUSB and no matching GKI KPM for ${KVER_MAJMIN} (${KREL}). Use panel/bridge/ if needed."
    fi
fi

# Define service launchers BEFORE watchdog subshell
start_webui_server() {
    if [ -d "$MODDIR/webroot" ] && [ -x "$MODDIR/system/bin/busybox" ]; then
        for p in $(pidof busybox 2>/dev/null); do
            grep -q "httpd" "/proc/$p/cmdline" 2>/dev/null && kill "$p" 2>/dev/null
        done
        sleep 1
        log "Starting WebUI server on port 80..."
        "$MODDIR/system/bin/busybox" httpd -p 80 -h "$MODDIR/webroot" -c "$CONF_DIR/httpd.conf" 2>/dev/null
    fi
}

start_serial_bridge() {
    if [ -x "$MODDIR/system/bin/serial-bridge" ]; then
        log "Starting Serial Telemetry Bridge daemon..."
        "$MODDIR/system/bin/serial-bridge" autostart >/dev/null 2>&1 &
    fi
}

start_webui_server
start_serial_bridge

# Background watchdog (generic USB keepalive, httpd, serial-bridge, UDP 42424 beacon)
(
    unset LD_PRELOAD
    echo -1 > /sys/module/usbcore/parameters/autosuspend 2>/dev/null
    while true; do
        sleep 5
        for d in /sys/bus/usb/devices/*; do
            if [ -f "$d/power/control" ] && [ "$(cat "$d/power/control" 2>/dev/null)" != "on" ]; then
                echo on > "$d/power/control" 2>/dev/null
                echo -1 > "$d/power/autosuspend_delay_ms" 2>/dev/null
            fi
        done

        if ! pgrep -f "busybox httpd -p 80 " >/dev/null 2>&1; then
            start_webui_server
        fi
        if ! pgrep -f "serial-bridge" >/dev/null 2>&1; then
            start_serial_bridge
        fi

        IP_WLAN="$(ip -4 addr show wlan0 2>/dev/null | grep -oE 'inet [0-9.]+' | awk '{print $2}')"
        if [ -n "$IP_WLAN" ]; then
            MODEL="$(getprop ro.product.model 2>/dev/null | tr ' ' '_')"
            echo -n "JACKTOR_AUDIO_PANEL:$IP_WLAN:22:${MODEL:-Generic_Android}" | "$MODDIR/system/bin/busybox" nc -u -w1 -b 255.255.255.255 42424 >/dev/null 2>&1
        fi
    done
) >/dev/null 2>&1 &

log "=== Jacktor Audio Framework (Universal) Initialized ==="
