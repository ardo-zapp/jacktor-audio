PROJECT_ROOT ?= $(abspath $(CURDIR)/../../../..)
TOOLCHAIN ?= $(PROJECT_ROOT)/tools/aarch64-linux-musl-cross
CROSS_COMPILE ?= $(TOOLCHAIN)/bin/aarch64-linux-musl-
GKI_VER ?= 601

ifndef KP_KERNEL_DIR
    KP_KERNEL_DIR = /tmp/KernelPatch/kernel
endif

CC = $(CROSS_COMPILE)gcc
STRIP = $(CROSS_COMPILE)strip

INCLUDE_DIRS := . $(KP_KERNEL_DIR)/include $(KP_KERNEL_DIR)/patch/include $(KP_KERNEL_DIR)/linux/include $(KP_KERNEL_DIR)/linux/arch/arm64/include
INCLUDE_FLAGS := $(foreach dir,$(INCLUDE_DIRS),-I$(dir))

CFLAGS = $(INCLUDE_FLAGS) -DKERNEL_GKI_VER=$(GKI_VER) -Wall -O2 -fno-PIC -mno-outline-atomics \
         -fno-asynchronous-unwind-tables -fno-unwind-tables -fno-exceptions -fno-stack-protector \
         -fno-common -ffixed-x18

all: usb-serial.kpm

usb-serial.kpm: usb_serial_gki.o
	$(CC) -r -o $@ $^
	$(STRIP) -g --strip-unneeded -R .eh_frame -R .rela.eh_frame -R .comment -R .note.GNU-stack $@

usb_serial_gki.o: usb_serial_gki.c
	$(CC) $(CFLAGS) -c -o $@ $<

.PHONY: clean
clean:
	rm -f usb-serial.kpm usb_serial_gki.o
