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
    # A generic usbserial core or an unrelated ttyUSB driver cannot bind CP210x.
    if [ -d /sys/bus/usb/drivers/cp210x ] || [ -d /sys/module/cp210x ]; then
        echo cp210x
        return 0
    fi
    for node in /sys/class/tty/ttyUSB*/device/driver; do
        case "$(readlink "$node" 2>/dev/null)" in
            */cp210x|*/usb-serial-gki) echo cp210x; return 0 ;;
        esac
    done
    if [ -r /proc/config.gz ] && command -v zgrep >/dev/null 2>&1 &&
       zgrep -q '^CONFIG_USB_SERIAL_CP210X=y$' /proc/config.gz 2>/dev/null; then
        echo built-in-cp210x
        return 0
    fi
    return 1
}

if has_native_usb_serial >/dev/null; then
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
            grep -qF "$MODDIR/webroot" "/proc/$p/cmdline" 2>/dev/null && kill "$p" 2>/dev/null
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

# Respect the same SSH opt-out as the Realme profile.
if [ ! -f /data/adb/ssh/no-autostart ] && ! pidof sshd >/dev/null 2>&1; then
    "$MODDIR/system/bin/opensshd.init" start >> "$LOG_FILE" 2>&1 || log "SSH startup failed"
fi
grant_panel_app_permissions() {
    (
        i=0
        while [ "$i" -lt 30 ] && [ "$(getprop sys.boot_completed)" != "1" ]; do
            sleep 1
            i=$((i + 1))
        done
        PKG="com.jacktor.audiopanel"
        LISTENER="${PKG}/${PKG}.service.MediaNotificationListenerService"
        pm path "$PKG" >/dev/null 2>&1 || exit 0
        for p in \
            android.permission.POST_NOTIFICATIONS \
            android.permission.READ_EXTERNAL_STORAGE \
            android.permission.WRITE_EXTERNAL_STORAGE; do
            pm grant "$PKG" "$p" >/dev/null 2>&1 || true
        done
        for op in \
            SYSTEM_ALERT_WINDOW \
            WRITE_SECURE_SETTINGS \
            MANAGE_EXTERNAL_STORAGE \
            REQUEST_INSTALL_PACKAGES \
            RUN_IN_BACKGROUND \
            RUN_ANY_IN_BACKGROUND; do
            appops set "$PKG" "$op" allow >/dev/null 2>&1 || true
        done
        dumpsys deviceidle whitelist "+$PKG" >/dev/null 2>&1 || true
        CURR="$(settings get secure enabled_notification_listeners 2>/dev/null)"
        case "$CURR" in
            *"$LISTENER"*) ;;
            ""|"null") settings put secure enabled_notification_listeners "$LISTENER" >/dev/null 2>&1 || true ;;
            *) settings put secure enabled_notification_listeners "${CURR}:${LISTENER}" >/dev/null 2>&1 || true ;;
        esac
        log "Granted default panel app permissions (Tier 1: Module)."
    ) >/dev/null 2>&1 &
}

start_webui_server
start_serial_bridge
grant_panel_app_permissions

# Background watchdog (generic USB keepalive, httpd, serial-bridge, UDP 42424 beacon)
(
    unset LD_PRELOAD
    while true; do
        sleep 5
        # Keep only the Silicon Labs adapter awake.
        for d in /sys/bus/usb/devices/*; do
            [ "$(cat "$d/idVendor" 2>/dev/null)" = "10c4" ] || continue
            [ -w "$d/power/control" ] && echo on > "$d/power/control"
        done

        if ! pgrep -f "busybox httpd -p 80 " >/dev/null 2>&1; then
            start_webui_server
        fi
        if [ ! -f /tmp/jacktor_flashing.lock ] && [ ! -f /data/local/tmp/jacktor_flashing.lock ] && ! pgrep -f "serial-bridge" >/dev/null 2>&1; then
            start_serial_bridge
        fi

        IP_WLAN="$(ip -4 addr show wlan0 2>/dev/null | grep -oE 'inet [0-9.]+' | awk '{print $2}')"
        if [ -n "$IP_WLAN" ] && pidof sshd >/dev/null 2>&1; then
            MODEL="$(getprop ro.product.model 2>/dev/null | tr ' ' '_')"
            echo -n "JACKTOR_AUDIO_PANEL:$IP_WLAN:22:${MODEL:-Generic_Android}" | "$MODDIR/system/bin/busybox" nc -u -w1 -b 255.255.255.255 42424 >/dev/null 2>&1
        fi
    done
) >/dev/null 2>&1 &

log "=== Jacktor Audio Framework (Universal) Initialized ==="
