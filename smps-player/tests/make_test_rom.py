#!/usr/bin/env python3
"""Genera tests/pico_test.bin: una 'ROM' de Mega Drive minima y propia (sin datos de ningun juego) que carga un
programa Z80 de ejemplo. El Z80 hace sonar una nota FM cuando el 68k/anfitrion escribe un numero en 0x1C0A (el mismo
buzon que usa el driver de Sonic 3 & Knuckles), para probar el camino ROM -> PicoDrive -> audio."""
import struct, sys
out = sys.argv[1] if len(sys.argv) > 1 else "tests/pico_test.bin"

def w(reg, val, port=0):        # escribir un registro del YM2612 (puerto 0)
    return bytes([0x3E, reg, 0x32, 0x00 + 2*port, 0x40, 0x3E, val, 0x32, 0x01 + 2*port, 0x40])

z = bytearray()
z += bytes([0xF3, 0x31, 0xF0, 0x1F])                          # di ; ld sp,1FF0h
for reg, val in [(0x30,0x01),(0x34,0x01),(0x38,0x01),(0x3C,0x01),   # DT/MUL
                 (0x40,0x10),(0x44,0x7F),(0x48,0x7F),(0x4C,0x7F),   # TL (solo el operador 1 suena)
                 (0x50,0x1F),(0x54,0x1F),(0x58,0x1F),(0x5C,0x1F),   # RS/AR
                 (0x60,0x08),(0x64,0x00),(0x68,0x00),(0x6C,0x00),   # D1R
                 (0x70,0x00),(0x74,0x00),(0x78,0x00),(0x7C,0x00),   # D2R
                 (0x80,0x0F),(0x84,0x0F),(0x88,0x0F),(0x8C,0x0F),   # D1L/RR
                 (0xB0,0x07),(0xB4,0xC0)]:                          # algoritmo 7, salida L+R
    z += w(reg, val)
loop = len(z)
z += bytes([0x3A, 0x0A, 0x1C, 0xB7, 0x28, 0xFA])             # main: ld a,(1C0Ah) ; or a ; jr z,main
z += bytes([0x47, 0xAF, 0x32, 0x0A, 0x1C])                    # ld b,a ; xor a ; ld (1C0Ah),a
z += w(0xA4, 0x22)
z += bytes([0x3E, 0xA0, 0x32, 0x00, 0x40, 0x78, 0x87, 0x87, 0x87, 0xC6, 0x40, 0x32, 0x01, 0x40])
z += w(0x28, 0x00) + w(0x28, 0xF0)                            # key off ; key on (canal 1)
back = loop - (len(z) + 2)
z += bytes([0x18, back & 0xFF])                                # jr main

# --- codigo 68k ---
c = bytearray()
c += bytes.fromhex("33FC010000A11100")        # move.w #$100,$A11100   (pedir bus Z80)
c += bytes.fromhex("33FC010000A11200")        # move.w #$100,$A11200   (soltar reset)
c += bytes.fromhex("083900000 0A11100".replace(" ", ""))  # btst #0,$A11100
c += bytes.fromhex("66F6")                    # bne.s (esperar)
lea_pos = len(c)
c += bytes.fromhex("41FA0000")                # lea z80prog(pc),a0   (se ajusta abajo)
c += bytes.fromhex("43F900A00000")            # lea $A00000,a1
c += bytes.fromhex("303C") + struct.pack(">H", len(z) - 1)     # move.w #len-1,d0
c += bytes.fromhex("12D851C8FFFC")            # move.b (a0)+,(a1)+ ; dbra d0,-4
c += bytes.fromhex("33FC000000A11200")        # reset Z80
c += bytes.fromhex("33FC000000A11100")        # liberar bus
c += bytes.fromhex("33FC010000A11200")        # soltar reset
c += bytes.fromhex("60FE")                    # bra.s *
# desplazamiento de lea: destino = fin del codigo; pc = direccion de la palabra de desplazamiento
disp = len(c) - (lea_pos + 2)
c[lea_pos + 2:lea_pos + 4] = struct.pack(">H", disp)
code = bytes(c) + bytes(z)

rom = bytearray(0x200) + code
rom += bytes(0x8000 - len(rom))
vec = [0x00FFFFFE, 0x200] + [0x200] * 62
rom[0:256] = b"".join(struct.pack(">I", v) for v in vec)
rom[0x100:0x110] = b"SEGA MEGA DRIVE "
rom[0x110:0x120] = b"(C)TEST 2026.NOV"
name = b"SONIC THE HEDGEHOG 3 (PRUEBA SINTETICA)"
rom[0x120:0x150] = name.ljust(0x30)
rom[0x150:0x180] = name.ljust(0x30)
rom[0x180:0x18E] = b"GM 00000000-00"
rom[0x190:0x1A0] = b"J               "
struct.pack_into(">II", rom, 0x1A0, 0, len(rom) - 1)
struct.pack_into(">II", rom, 0x1A8, 0xFF0000, 0xFFFFFF)
rom[0x1F0:0x1F3] = b"JUE"
open(out, "wb").write(rom)
print(out, len(rom), "bytes")
