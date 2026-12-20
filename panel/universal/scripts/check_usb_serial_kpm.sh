#!/system/bin/sh
# Jacktor Audio Framework (Universal) - Conditional USB-Serial KPM Detector
# Testable standalone script (supports JACKTOR_MOCK_* overrides for dry-runs).
#
# Exit codes:
#   0 = Safe (either native /dev/ttyUSB* exists and KPM is skipped,
#             a matching GKI KPM is ready to load,
#             or KPM load was safely aborted without crash/bootloop)

set -u

KPM_BASE_DIR="${1:-}"
MOCK_NATIVE="${JACKTOR_MOCK_NATIVE_TTYUSB:-}"
MOCK_UNAME_R="${JACKTOR_MOCK_UNAME_R:-}"
MOCK_UNAME_M="${JACKTOR_MOCK_UNAME_M:-}"
MOCK_APATCH="${JACKTOR_MOCK_APATCH:-}"

has_native_usb_serial() {
    if [ "$MOCK_NATIVE" = "1" ]; then
        echo "mock:native_usb_serial"
        return 0
    elif [ "$MOCK_NATIVE" = "0" ]; then
        return 1
    fi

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

NATIVE_REASON="$(has_native_usb_serial || true)"
if [ -n "$NATIVE_REASON" ]; then
    echo "[KPM-SKIP] Native /dev/ttyUSB* support detected via ($NATIVE_REASON). Skipping usb-serial.kpm."
    exit 0
fi

ARCH="${MOCK_UNAME_M:-$(uname -m 2>/dev/null || echo unknown)}"
KREL="${MOCK_UNAME_R:-$(uname -r 2>/dev/null || echo unknown)}"
KVER_MAJMIN="$(echo "$KREL" | sed -E 's/^([0-9]+\.[0-9]+).*/\1/')"

echo "[KPM-CHECK] No native /dev/ttyUSB* detected. Kernel=$KREL (GKI family=$KVER_MAJMIN), Arch=$ARCH"

if [ "$ARCH" != "aarch64" ] && [ "$ARCH" != "arm64" ]; then
    echo "[KPM-ABORT] Unsupported architecture ($ARCH). Safe skip. Use panel/bridge/ (Non-Root USB Host)."
    exit 0
fi

if [ "$MOCK_APATCH" = "0" ] || { [ -z "$MOCK_APATCH" ] && [ ! -d /data/adb/ap ]; }; then
    echo "[KPM-ABORT] APatch/AAPatch (/data/adb/ap) not detected. Safe skip. Use panel/bridge/ for non-APatch devices."
    exit 0
fi

CANDIDATE=""
if [ -n "$KPM_BASE_DIR" ] && [ -f "$KPM_BASE_DIR/gki-${KVER_MAJMIN}/usb-serial.kpm" ]; then
    CANDIDATE="$KPM_BASE_DIR/gki-${KVER_MAJMIN}/usb-serial.kpm"
fi

if [ -z "$CANDIDATE" ]; then
    echo "[KPM-ABORT] No matching GKI KPM binary found for kernel ${KVER_MAJMIN} (${KREL})."
    echo "[KPM-ABORT] Build one with panel/universal/kpm/usb-serial/build_gki.sh --gki ${KVER_MAJMIN} or use panel/bridge/."
    exit 0
fi

echo "[KPM-READY] Compatible GKI KPM found: $CANDIDATE"
exit 0
