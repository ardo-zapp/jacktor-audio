#!/system/bin/sh
##########################################################################################
# Jacktor Audio Framework (Universal Root / APatch / GKI) - Module Installer
# Vendor-neutral: NO device-specific tweaks, NO .img flashing, conditional GKI KPM only.
##########################################################################################

SKIPUNZIP=0

ui_print "********************************************************"
ui_print "    JACKTOR AUDIO FRAMEWORK - UNIVERSAL ROOT / GKI      "
ui_print "      APatch / AAPatch / KernelSU / Magisk Edition      "
ui_print "********************************************************"

DEVICE_MODEL=$(getprop ro.product.model 2>/dev/null)
KREL=$(uname -r 2>/dev/null)
ARCH=$(uname -m 2>/dev/null)
ui_print "- Device: ${DEVICE_MODEL:-Unknown} | Kernel: ${KREL:-Unknown} (${ARCH:-Unknown})"

# 1. Permissions Setup
mkdir -p "$MODPATH/config" "$MODPATH/webroot/cgi-bin"
set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm_recursive "$MODPATH/config" 0 0 0755 0644
set_perm_recursive "$MODPATH/system/bin" 0 0 0755 0755
set_perm_recursive "$MODPATH/system/usr/libexec" 0 0 0755 0755
set_perm_recursive "$MODPATH/webroot" 0 0 0755 0644
set_perm_recursive "$MODPATH/webroot/cgi-bin" 0 0 0755 0755
set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$MODPATH/post-fs-data.sh" 0 0 0755
chmod 755 "$MODPATH/system/bin/"* 2>/dev/null

# 2. CGI & OpenSSH Symlinks
rm -f "$MODPATH/webroot/cgi-bin/api.sh" "$MODPATH/webroot/cgi-bin/api" 2>/dev/null
ln -sf ../../system/bin/jacktor-api "$MODPATH/webroot/cgi-bin/jacktor-api" 2>/dev/null
chmod 755 "$MODPATH/webroot/cgi-bin/jacktor-api" 2>/dev/null

for tool in scp sftp sftp-server ssh ssh-keygen sshd sshd-auth sshd-session rsync; do
    rm -f "$MODPATH/system/bin/$tool" 2>/dev/null
    ln -sf /system/usr/libexec/ssh-core/wrapper "$MODPATH/system/bin/$tool" 2>/dev/null
done

# 3. BusyBox Dynamic Applet Symlinks
if [ -x "$MODPATH/system/bin/busybox" ]; then
    sysbin="$(ls /system/bin 2>/dev/null)"
    (
        cd "$MODPATH/system/bin" || exit 1
        for applet in $(./busybox --list 2>/dev/null); do
            if [ ! "$(echo "$sysbin" | ./busybox grep -xF "$applet")" ]; then
                ./busybox ln -sf busybox "$applet"
            fi
        done
    )
fi

# 4. Default Configs
[ ! -f "$MODPATH/config/cpu_profile" ] && echo "balanced" > "$MODPATH/config/cpu_profile"
[ ! -f "$MODPATH/config/stay_on_mode" ] && echo "normal" > "$MODPATH/config/stay_on_mode"
[ ! -f "$MODPATH/config/resampler_mode" ] && echo "highest" > "$MODPATH/config/resampler_mode"
[ ! -f "$MODPATH/config/usb_mode_state" ] && echo "auto" > "$MODPATH/config/usb_mode_state"
[ ! -f "$MODPATH/config/httpd.conf" ] && printf "A:*\n" > "$MODPATH/config/httpd.conf"
if [ ! -f "$MODPATH/config/auth.conf" ]; then
    cat << 'EOF' > "$MODPATH/config/auth.conf"
username=root
password=furry2026
EOF
fi
chmod 600 "$MODPATH/config/auth.conf" 2>/dev/null

# 5. Conditional GKI usb-serial.kpm Check (never force-load on kernels with native ttyUSB)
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
    ui_print "- Native /dev/ttyUSB* support detected; SKIPPING usb-serial.kpm."
else
    KVER_MAJMIN="$(echo "$KREL" | sed -E 's/^([0-9]+\.[0-9]+).*/\1/')"
    KPM_SRC="$MODPATH/kpm/gki-${KVER_MAJMIN}/usb-serial.kpm"
    if [ -d /data/adb/ap ] && { [ "$ARCH" = "aarch64" ] || [ "$ARCH" = "arm64" ]; } && [ -f "$KPM_SRC" ]; then
        ui_print "- Installing matching GKI KPM for kernel ${KVER_MAJMIN}..."
        mkdir -p /data/adb/ap/kpm/usb-serial-gki
        cp -f "$KPM_SRC" /data/adb/ap/kpm/usb-serial-gki/usb-serial-gki.kpm
        chmod 644 /data/adb/ap/kpm/usb-serial-gki/usb-serial-gki.kpm
    else
        ui_print "- No native /dev/ttyUSB* and no matching GKI KPM for ${KVER_MAJMIN}."
        ui_print "- Safe skip (no crash). Build GKI KPM or use panel/bridge/ (Non-Root)."
    fi
fi

# 6. Cleanup installer artifacts
rm -rf "$MODPATH/META-INF" "$MODPATH/customize.sh" 2>/dev/null
ui_print "- Installation completed successfully."
