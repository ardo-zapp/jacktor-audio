#!/system/bin/sh
# Strict Device-Model Guard for panel/realme-bengal
# Allowlist: Realme C15 Qualcomm Edition (RMX2195 / RECE4244 / bengal)
# Supports JACKTOR_MOCK_* overrides for dry-run verification.

set -u

MODEL="${JACKTOR_MOCK_MODEL:-$(getprop ro.product.model 2>/dev/null || true)}"
DEVICE="${JACKTOR_MOCK_DEVICE:-$(getprop ro.product.device 2>/dev/null || true)}"
PLATFORM="${JACKTOR_MOCK_PLATFORM:-$(getprop ro.board.platform 2>/dev/null || true)}"
HARDWARE="${JACKTOR_MOCK_HARDWARE:-$(getprop ro.hardware 2>/dev/null || true)}"

MODEL_UP="$(echo "$MODEL" | tr '[:lower:]' '[:upper:]')"
DEVICE_UP="$(echo "$DEVICE" | tr '[:lower:]' '[:upper:]')"
PLAT_LO="$(echo "$PLATFORM" | tr '[:upper:]' '[:lower:]')"
HW_LO="$(echo "$HARDWARE" | tr '[:upper:]' '[:lower:]')"

MODEL_OK=0
case "$MODEL_UP" in
    RMX2195|RMX2195*) MODEL_OK=1 ;;
esac

DEVICE_OK=0
case "$DEVICE_UP" in
    RECE4244|RMX2195*) DEVICE_OK=1 ;;
esac

PLAT_OK=0
case "$PLAT_LO:$HW_LO" in
    bengal:*|*:bengal|qcom:bengal) PLAT_OK=1 ;;
esac

if [ "$MODEL_OK" = "1" ] && { [ "$DEVICE_OK" = "1" ] || [ "$PLAT_OK" = "1" ]; }; then
    echo "[GUARD-OK] Verified Realme C15 Bengal target (model=$MODEL, device=$DEVICE, platform=$PLATFORM, hw=$HARDWARE)."
    exit 0
fi

echo "[GUARD-BLOCK] Refusing to install/run panel/realme-bengal on incompatible device!"
echo "  Detected : model='${MODEL:-unknown}', device='${DEVICE:-unknown}', platform='${PLATFORM:-unknown}', hardware='${HARDWARE:-unknown}'"
echo "  Allowlist: Realme C15 (RMX2195 / RECE4244 / bengal)"
echo "  Action   : Use panel/universal/ (Root + APatch/AAPatch) or panel/bridge/ (Non-Root / no APatch)."
exit 1
