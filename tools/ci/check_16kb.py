#!/usr/bin/env python3
"""Fails if a 64-bit native library in an APK is not ready for 16 KB memory pages.

Android 15+ phones may use 16 KB memory pages, and Google Play requires apps
that target Android 15+ to support them. A native library (.so) supports them
when every loadable ELF segment is aligned to at least 16 KB (p_align >= 0x4000).
32-bit libraries (armeabi-v7a, x86) never run on 16 KB devices and are only listed.

This reads the ELF program headers directly (standard library only), so it
needs no NDK on the CI machine. Zip-level alignment of uncompressed libraries
is checked separately with `zipalign -c -P 16`.

Usage: tools/ci/check_16kb.py APK [APK...]
"""
import struct
import sys
import zipfile

PT_LOAD = 1
REQUIRED = 0x4000
SIXTY_FOUR_BIT_ABIS = ("arm64-v8a", "x86_64")


def load_alignments(data):
    """Returns the p_align of every PT_LOAD segment, or raises ValueError."""
    if data[:4] != b"\x7fELF":
        raise ValueError("not an ELF file")
    elf_class, endian = data[4], data[5]
    if elf_class != 2:
        raise ValueError("not a 64-bit ELF file")
    order = "<" if endian == 1 else ">"
    # ELF64 header: e_phoff at 0x20 (8 bytes), e_phentsize at 0x36, e_phnum at 0x38.
    (phoff,) = struct.unpack_from(order + "Q", data, 0x20)
    phentsize, phnum = struct.unpack_from(order + "HH", data, 0x36)
    aligns = []
    for i in range(phnum):
        base = phoff + i * phentsize
        # Elf64_Phdr: p_type (I), p_flags (I), p_offset, p_vaddr, p_paddr, p_filesz, p_memsz, p_align (Q each).
        p_type = struct.unpack_from(order + "I", data, base)[0]
        if p_type == PT_LOAD:
            aligns.append(struct.unpack_from(order + "Q", data, base + 48)[0])
    if not aligns:
        raise ValueError("no loadable segments")
    return aligns


def check(apk):
    ok = True
    with zipfile.ZipFile(apk) as z:
        libs = [n for n in z.namelist() if n.startswith("lib/") and n.endswith(".so")]
        if not libs:
            print(f"{apk}: no native libraries")
        for name in sorted(libs):
            abi = name.split("/")[1]
            if abi not in SIXTY_FOUR_BIT_ABIS:
                print(f"  skip (32-bit): {name}")
                continue
            try:
                aligns = load_alignments(z.read(name))
            except (ValueError, struct.error) as e:
                print(f"::error::{name}: cannot read ELF headers: {e}")
                ok = False
                continue
            smallest = min(aligns)
            status = "ok" if smallest >= REQUIRED else "NOT 16 KB ALIGNED"
            print(f"  {status}: {name} (smallest LOAD alignment {smallest:#x})")
            if smallest < REQUIRED:
                print(f"::error::{name} in {apk} is not aligned for 16 KB pages")
                ok = False
    return ok


def main(argv):
    if len(argv) < 2:
        print(__doc__)
        return 2
    results = [check(apk) for apk in argv[1:]]
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
