# smcprobe — TrustZone SMC probe for AI2201 (ROG Phone 6)

Status: **WORKING.** A rooted-kernel module that issues raw ARM `smc #0` calls and
reports x0..x3, giving the normal world a direct read/write channel into TrustZone.
Used to hunt the SCM call that flips the bootloader-unlock state in TZ.

Device: ASUS ROG Phone 6 (AI2201 / CN_AI2201), kernel
`5.10.205-android12-9-00034-g4f7845197313-ab11959366`, KernelSU root, SB=fused.

## Interface

`/proc/smcprobe`

- write `FN A0 A1 A2 A3` (hex) → issues `smc #0` with x0=FN, x1..x4=args.
- read → last `fn=.. x0=.. x1=.. x2=.. x3=..`.
- every call also logged to dmesg as `smcprobe: fn=.. x0=..`.

Round-trip proof:

```
# echo 1 0 0 0 0 > /proc/smcprobe ; cat /proc/smcprobe
fn=00000001 x0=ffffffffffffffff x1=00000000 x2=00000000 x3=00000000
```

`x0=ffffffffffffffff` is the TZ "unknown function" error — the SMC reached EL3 and
returned. The channel works.

SMCCC mode (added 2026-12-13, matches `qcom_scm-smc.c`'s `__scm_smc_call`):
write `E T C O S N A0..A7` (hex) — T=type bit (0=std, 1=fast), C=convention
(0=SMC_32, 1=SMC_64), O=owner, S=svc, N=cmd; x0 is built with
`ARM_SMCCC_CALL_VAL(T, C, O, (S<<8)|N)`, not a raw FN. Buffer mode is always
on: x1 = PA of a zeroed page | N (low nibble = arg count), register args in
x2..x5; N>4 → extended le64 buffer (args from A3) PA in x5. Read returns id,
status, x1..x3 and the shared page's first 4 words.

## Source / build

- Source: `tools/smcprobe/smcprobe.c` + `Makefile` (copied from the working tree;
  also at `/home/lebenoa/Projects/smcprobe/` and `/mnt/saori/smcprobe-bti/`).
- Kernel tree: `/mnt/saori/asus-kernel/kernel_platform/common` (ASUS
  `ASUS_AI2201-34.0210.0210.276-kernel-src`), objtree
  `out/msm-waipio-waipio-gki/gki_kernel/common`.
- Build (env matters):

```
TC=/mnt/saori/asus-kernel/asus_tool/prebuilts/clang/host/linux-x86/clang-r416183b/bin
cd /mnt/saori/asus-kernel/kernel_platform/common
PATH=$TC:$PATH CROSS_COMPILE=aarch64-linux-gnu- \
  make LLVM=1 LLVM_IAS=1 ARCH=arm64 \
  O=/mnt/saori/asus-kernel/out/msm-waipio-waipio-gki/gki_kernel/common \
  M=/mnt/saori/smcprobe-bti modules
```

- Must use clang **r416183b (12.0.5)** — the `.config` records
  `CC_VERSION_TEXT "Android (7284624, based on r416183b) 12.0.5"`; 12.0.7 changes
  `CC_HAS_*` probes.
- Must pass `CROSS_COMPILE=aarch64-linux-gnu-`; without it `CLANG_FLAGS` has empty
  `--target=` and kconfig probes compile for the host, silently degrading config to
  LTO_NONE + no-BTI + no-CFI.

## Two root causes of the earlier load failures

1. **struct module offset (init never ran).** Running kernel has
   `CONFIG_CFI_CLANG=y`, so `struct module` carries a `cfi_check` field before
   `init`; the kernel reads `init` at offset **400**. A CFI-off build put it at
   **392** → `mod->init` NULL → module loaded "Live" but init skipped (no pr_info,
   no /proc entry). Fix: pad one 8-byte field (`cfi_check_pad`) before `init` in
   `include/linux/module.h` → init reloc 0x190 (400), exit 0x3c0 (960), matching
   vendor `adsp_loader_dlkm.ko` exactly.

2. **BTI mismatch (non-deterministic hang / reboot).** Kernel is
   `CONFIG_ARM64_BTI_KERNEL=y` (+ PTR_AUTH, SHADOW_CALL_STACK, CFI_CLANG_SHADOW,
   LTO_CLANG_FULL). `module_enable_x()` marks every module text page `PTE_GP`
   (guarded). Vendor modules are built `-mbranch-protection=pac-ret+leaf+bti` (BTI
   landing pads at every entry + `.cfi_jt` thunks, `.note.gnu.property "BTI, PAC"`,
   SCS). The old smcprobe was `-mbranch-protection=none` (0 BTI instrs), so the
   first indirect call into module code (`mod->init` → cfi_jt thunk) hit a non-BTI
   instruction on a guarded page → BTI exception → hang (rc=124, no panic text) or
   oops→reboot (rc=255). Non-deterministic, no CFI text — matched all symptoms.
   Fix: build with `-mbranch-protection=pac-ret+leaf+bti` (+
   `-fsanitize=shadow-call-stack`), i.e. the vendor flag mix.

Verification before insmod: `llvm-readelf -n smcprobe.ko` shows
`.note.gnu.property … aarch64 feature: BTI, PAC`; `llvm-objdump -d` shows hint #34
(BTI c) at `__cfi_check` and hint #25 (BTI j) + `str x30,[x18],#8` (SCS) at
`init_module`; cfi jt thunks present; init@400/exit@960.

## Load notes

- vermagic differs (mine `5.10.81 SMP…`, phone `5.10.81-gki…`) but MODVERSIONS
  skips the version part, so it is not a blocker.
- Module has empty `__versions` (no Module.symvers) → per-symbol CRC checks
  warn-and-allow; load does not fail on CRCs.
- Do NOT `rmmod`+`insmod` in one shell command and do not run two adb shells at
  once — the phone hangs/reboots otherwise. Push the fresh .ko before each insmod.
- The wireless adb connect port changes after every reboot.

## Next

Find the SCM function id that writes the unlock state in TZ (the ABL
`VBRw`/`ResetDeviceState`/`SetUnlocked` path), then call it through the probe and
confirm the devinfo/TZ unlock bit flips. Candidate ids to sweep come from the ABL
RE (see `docs/DEVINFO_UNLOCK_VERDICT.md`) and the kernel `qcom_scm` driver.
