# AI2201 devinfo-patch unlock feasibility — REJECTED after full validation
Date: 2026-11-10. Device: NCAIOC2142478NH (AI2201, slot _b, fused SB=Y, KernelSU 3.3.1).
Question: can we flip devinfo bytes (with root) to unlock the bootloader without ASUS's token?

## What I mapped (Ghidra, abl_pe.bin)

**RAM DeviceInfo struct:** base `0x314328`, size `0xba8` (2984 B), .data-backed, zero-init at boot.
Accessor cluster 0x4a5b8–0x4dbf0 (get/set pairs). Key fields:

| Field | RAM addr | struct offset | devinfo file offset |
|---|---|---|---|
| unlocked | 0x314335 | +0x0D | 0x0D |
| critical unlocked | 0x314336 | +0x0E | 0x0E |
| charger screen | 0x3143b8 | +0x90 | 0x90 |
| authorized | 0x314daa | +0xa82 | 0xa82 |
| authorized2 | 0x314dab | +0xa83 | 0xa83 |
| authorized3/WaterMask | 0x314e18 | +0xaf0 | 0xaf0 |

**Persistence:** VBRw protocol (GUID 8e5eff91-21b6-47d3-af2b-c15a01e020ec), wrapper 0x29fd4:
`VBRw[+8](op, buf, 0xba8)` — op 0 = read, op 1 = write. Methods: +0x30 ResetDeviceState (TZ),
+0x38 ReadSecureState (TZ/SCM). Every setter writes the whole struct to the devinfo partition.

**Boot reconcile:** dispatcher 0x3a6bc → 0x3abd8 (boot-mode cases) → 0x3b164:
allocates a temp 0xba8 buffer, `VBRw(0, temp, 0xba8)` reads the partition — **the buffer is then freed, never copied to 0x314328** — then calls UpdateUnlockStatus(op, value) from a static table `DAT_002f86b0[mode*0x10]`:

| boot mode | op | value | effect |
|---|---|---|---|
| 5 | 0 | 1 | SetUnlocked(1) + TZ ResetDeviceState + data wipe |
| 7 | 1 | 1 | SetCriticalUnlocked(1) + TZ reset + wipe |
| 8 | 0 | 0 | SetUnlocked(0) (relock) |
| 9 | 1 | 0 | SetCriticalUnlocked(0) |

Boot mode comes from the XBL boot-entry table (+0x114 per 0x118-byte entry), not from devinfo flag bytes.

## Why the devinfo patch cannot work

1. **Partition flags are write-only cache.** ABL never loads devinfo bytes into the RAM flag struct; the boot read goes to a discarded temp buffer. Flipping `devinfo[0x0D]` cannot set RAM unlocked=1.
2. **Empirical proof already on disk:** our dump has `devinfo[0x0D]=1, [0x0E]=1` (stale bytes, version string `0.0.029.0-10-OPEN-FTM` vs live ABL `0.0.037.0-22-WW-user`) — yet the device boots LOCKED. The partition flags are demonstrably not honored.
3. **The unlock transition is a TZ operation.** SetUnlocked(1) is only reachable via (a) fastboot `flashing unlock` with a valid ASUS RSA token (key unavailable, tool discontinued), or (b) boot-mode 5, selected by XBL boot entries — and both paths also call VBRw+0x30 `ResetDeviceState`, flipping the authoritative state inside TrustZone on a security-fused (SB=Y) device.
4. VBRw's provider lives in the DXE FV (GUID found in uefi_dxe_fv.bin @0x848d4); its own validation governs the partition, and the TZ-side state is not derivable from partition bytes.

## Actions taken
- `fastboot flashing unlock` → `FAILED (remote: 'permission denied')` — clean refusal, nothing changed (LOCK_COUNT 0, still locked).
- Full backups pulled to `rea_workspace/`: `devinfo.bin`, `asuskey.bin`, `asuskey2–5.bin`, `asusrecord.bin` (100 boot records), `ftm.bin` (256 MB).
- **No writes were made to the device.**

## Conclusion
Option 3 is dead: root-based devinfo patching cannot unlock this device. The unlock state's source of truth is TrustZone (fused device); the devinfo partition is a non-authoritative mirror that ABL deliberately does not read back. Remaining realistic paths: ASUS official unlock (discontinued), or a signed-token leak — neither actionable.
