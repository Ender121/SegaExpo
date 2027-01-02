#!/usr/bin/env python3
"""Genera tests/beep_z80.bin: cancion SMPS Z80 (estilo Sonic 2) minima y propia, base 0x1380."""
import struct, sys
out = sys.argv[1] if len(sys.argv) > 1 else "tests/beep_z80.bin"
BASE = 0x1380
nfm, npsg = 2, 1                      # DAC + 1 FM, 1 PSG
hdr = 6 + 4 * nfm + 6 * npsg
dac = bytes([0xF2])
fm = bytes([0xEF, 0x00, 0xE0, 0xC0, 0xA5, 24, 0xA9, 24, 0xAC, 24, 0xB1, 48, 0xF2])
psg = bytes([0xF5, 0x01, 0xB5, 24, 0xB9, 24, 0xBC, 24, 0xC1, 48, 0xF2])
p_dac = BASE + hdr
p_fm = p_dac + len(dac)
p_psg = p_fm + len(fm)
vptr = p_psg + len(psg)
b = struct.pack("<HBBBB", vptr, nfm, npsg, 1, 0xC0)     # voz, canales, divisor, tempo
b += struct.pack("<HBB", p_dac, 0, 0)
b += struct.pack("<HBB", p_fm, 0, 0x08)
b += struct.pack("<HBBBB", p_psg, 12, 0x02, 0, 1)
b += dac + fm + psg
voice = bytes([0x04, 0x01,0x01,0x02,0x01, 0x1F,0x1F,0x1F,0x1F, 0,0,0,0, 0,0,0,0,
               0x0F,0x0F,0x0F,0x0F, 0x20,0x28,0x00,0x00])
assert len(voice) == 25
b += voice
open(out, "wb").write(b)
print(out, len(b), "bytes")
