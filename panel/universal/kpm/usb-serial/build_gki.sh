#!/bin/bash
set -euo pipefail

# Build helper for generic GKI usb-serial.kpm families (5.10 / 5.15 / 6.1 / 6.6)
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
MOD_KPM_DIR="$SCRIPT_DIR/../../modul/jacktor-audio-framework/kpm"

GKI_FAMILIES=("5.10:510" "5.15:515" "6.1:601" "6.6:606")
REQ_GKI="${1:-all}"
if [ "$REQ_GKI" = "--gki" ] && [ -n "${2:-}" ]; then
    REQ_GKI="$2"
fi

case "$REQ_GKI" in
    all|5.10|5.15|6.1|6.6) ;;
    *) echo "Unsupported GKI family: $REQ_GKI" >&2; exit 2 ;;
esac

if [ ! -d "${KP_KERNEL_DIR:-/tmp/KernelPatch/kernel}" ]; then
    echo "[ERROR] KernelPatch headers not found at KP_KERNEL_DIR=${KP_KERNEL_DIR:-/tmp/KernelPatch/kernel}"
    echo "Clone KernelPatch and set KP_KERNEL_DIR before building GKI KPM modules."
    exit 1
fi

trap 'make -C "$SCRIPT_DIR" clean >/dev/null' EXIT
for entry in "${GKI_FAMILIES[@]}"; do
    FAM="${entry%%:*}"
    CODE="${entry##*:}"
    if [ "$REQ_GKI" != "all" ] && [ "$REQ_GKI" != "$FAM" ]; then
        continue
    fi
    echo "[BUILD] Compiling usb-serial.kpm for GKI $FAM (KERNEL_GKI_VER=$CODE)..."
    make -C "$SCRIPT_DIR" clean
    make -C "$SCRIPT_DIR" GKI_VER="$CODE"
    mkdir -p "$MOD_KPM_DIR/gki-$FAM"
    cp -f "$SCRIPT_DIR/usb-serial.kpm" "$MOD_KPM_DIR/gki-$FAM/usb-serial.kpm"
    echo "[OK] Installed to $MOD_KPM_DIR/gki-$FAM/usb-serial.kpm"
done
