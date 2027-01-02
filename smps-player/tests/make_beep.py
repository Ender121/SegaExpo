#!/usr/bin/env python3
"""Genera tests/beep.bin: una cancion SMPS 68k minima y propia (FM + PSG), sin datos de ningun juego."""
import struct, sys
out = sys.argv[1] if len(sys.argv) > 1 else "tests/beep.bin"
# cabecera: voz@?, nfm=2 (DAC+1 FM), npsg=1, divisor 1, tempo 2
nfm, npsg = 2, 1
hdr = 6 + 4 * nfm + 6 * npsg
dac = bytes([0xF2])
# FM: voz 0, notas C4.. con duracion 24 ; luego F2
fm = bytes([0xEF, 0x00, 0xE0, 0xC0, 0xA5, 24, 0xA9, 24, 0xAC, 24, 0xB1, 48, 0xF2])
psg = bytes([0xF5, 0x01, 0xEC, 0x02, 0xB5, 24, 0xB9, 24, 0xBC, 24, 0xC1, 48, 0xF2])
p_dac = hdr
p_fm = p_dac + len(dac)
p_psg = p_fm + len(fm)
vptr = p_psg + len(psg)
b = struct.pack(">HBBBB", vptr, nfm, npsg, 1, 2)
b += struct.pack(">HBB", p_dac, 0, 0)
b += struct.pack(">HBB", p_fm, 0, 0x08)
b += struct.pack(">HBBBB", p_psg, 12, 0x02, 0, 1)
b += dac + fm + psg
# voz FM: algoritmo 4, operadores simples
voice = bytes([0x04,
  0x01,0x01,0x02,0x01,    # DT/MUL
  0x1F,0x1F,0x1F,0x1F,    # RS/AR
  0x00,0x00,0x00,0x00,    # AM/D1R
  0x00,0x00,0x00,0x00,    # D2R
  0x0F,0x0F,0x0F,0x0F,    # D1L/RR
  0x20,0x28,0x00,0x00])   # TL
assert len(voice) == 25
b += voice
open(out, "wb").write(b)
print(out, len(b), "bytes")
