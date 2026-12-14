# CVE-2026-99491 - Android TOOL / KernelSU build
# Usage: make [target] [NDK=/path] [API=24] [ARCH=arm64]
#
# Mode:
#   real_cred    [verified]      forged-cred + inline KSU (verified target full success)

NDK        ?= $(if $(ANDROID_NDK_HOME),$(ANDROID_NDK_HOME),/opt/android-ndk-r29)
API        ?= 24
ARCH       ?= arm64
BUILD      ?= build
SRC        ?= src
ADB        ?= adb
MODE       ?= real_cred

ALLOWED_MODES := real_cred
ifeq ($(filter $(MODE),$(ALLOWED_MODES)),)
$(error MODE must be one of: $(ALLOWED_MODES))
endif

NDK_BIN := $(NDK)/toolchains/llvm/prebuilt/linux-x86_64/bin

ifeq ($(ARCH),arm64)
TRIPLE := aarch64-linux-android$(API)
else ifeq ($(ARCH),arm)
TRIPLE := armv7a-linux-androideabi$(API)
else
$(error ARCH must be "arm64" or "arm")
endif

CC       := $(NDK_BIN)/$(TRIPLE)-clang
CFLAGS   ?= -O2 -Wall -Wextra -Wno-unused-parameter -fPIE -fstack-protector-strong
# 产物里不许出现构建机路径：__FILE__ 与调试信息都会带绝对路径
# （发布检查禁止）。DEBUG=1 时保留调试信息，只做路径重写。
ifeq ($(DEBUG),1)
CFLAGS   += -g
endif
CFLAGS   += -ffile-prefix-map=$(CURDIR)=. -fmacro-prefix-map=$(CURDIR)=.
CPPFLAGS ?=
LDFLAGS  ?= -pie
LDLIBS   ?=

PROBE_SRC := $(SRC)/probe.c
TOOL_SRC := $(SRC)/tool.c
KSU_SRC := $(SRC)/ko_patch.c
KSU_BOOT_SRC := $(SRC)/ksu_boot.c
SRC_HDRS := $(wildcard $(SRC)/*.h)
PROBE     := $(BUILD)/probe
TOOL     := $(BUILD)/tool
TOOL_OBJ := $(BUILD)/tool.o
KSU_OBJ := $(BUILD)/ko_patch.o
KSU_BOOT_OBJ := $(BUILD)/ksu_boot.o

.DELETE_ON_ERROR:
.PHONY: all probe tool logs clean help

all: tool

$(BUILD):
	@mkdir -p $@

$(PROBE): $(PROBE_SRC) $(SRC_HDRS) | $(BUILD)
	$(CC) $(CPPFLAGS) $(CFLAGS) $(LDFLAGS) -o $@ $< $(LDLIBS)

probe: $(PROBE)

tool:
	@if [ ! -f "$(TOOL_SRC)" ]; then \
		echo "[-] $(TOOL_SRC) not found"; \
		exit 1; \
	fi
	@$(MAKE) --no-print-directory $(TOOL)

$(TOOL_OBJ): $(TOOL_SRC) $(SRC_HDRS) | $(BUILD)
	$(CC) $(CPPFLAGS) $(CFLAGS) -c -o $@ $<

$(KSU_OBJ): $(KSU_SRC) $(SRC_HDRS) | $(BUILD)
	$(CC) $(CPPFLAGS) $(CFLAGS) -c -o $@ $<

$(KSU_BOOT_OBJ): $(KSU_BOOT_SRC) $(SRC_HDRS) | $(BUILD)
	$(CC) $(CPPFLAGS) $(CFLAGS) -c -o $@ $<

$(TOOL): $(TOOL_OBJ) $(KSU_OBJ) $(KSU_BOOT_OBJ)
	$(CC) $(LDFLAGS) -o $@ $^ $(LDLIBS)

logs:
	@mkdir -p logs
	$(ADB) logcat -d -b all -v threadtime > logs/logcat-$$(date +%Y%m%d-%H%M%S).log
	-$(ADB) shell dmesg > logs/dmesg-$$(date +%Y%m%d-%H%M%S).log

clean:
	rm -rf $(BUILD)

help:
	@echo "Usage: make [target] [NDK=...] [API=...] [ARCH=...]"
	@echo "       NDK defaults to \$$ANDROID_NDK_HOME when set"
	@echo "Targets:"
	@echo "  all/tool   build the TOOL (default; $(ARCH), API $(API))"
	@echo "  probe       build the standalone probe"
	@echo "  logs      dump logcat and dmesg into logs/"
	@echo "  clean     remove $(BUILD)/"
	@echo "Variables:"
	@echo "  NDK=$(NDK)  ADB=$(ADB)"
	@echo "Mode (MODE=, default real_cred; only real_cred is supported):"
	@echo "  real_cred    [verified]      forged-cred + inline KSU (verified target full success)"
