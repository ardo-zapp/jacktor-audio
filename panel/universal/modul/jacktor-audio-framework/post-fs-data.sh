#!/system/bin/sh
# Jacktor Audio Framework (Universal) - Post-FS-Data
# Vendor-neutral early-boot setup & safe SELinux policy additions

CURR_USB="$(getprop persist.sys.usb.config 2>/dev/null)"
if [ -z "$CURR_USB" ] || [ "$CURR_USB" = "none" ]; then
    setprop persist.sys.usb.config adb 2>/dev/null
fi

if [ -x /data/adb/ap/bin/magiskpolicy ]; then
    /data/adb/ap/bin/magiskpolicy --live \
        "allow hal_audio_default system_prop file { read open getattr map }" \
        "allow untrusted_app usb_device dir { open read search getattr }" \
        "allow untrusted_app usb_device chr_file { open read write ioctl getattr }" \
        "allow untrusted_app device dir { open read search getattr }" 2>/dev/null
fi
