#!/usr/bin/env python3
"""Genera tests/gfx_test.bin: una 'ROM' propia (sin datos de ningun juego) que dibuja unas baldosas en el plano A y un
sprite de 2x2 baldosas. Sirve para probar el video y el visor de VRAM."""
import struct, sys
out = sys.argv[1] if len(sys.argv) > 1 else "tests/gfx_test.bin"
c = bytearray()
c += bytes.fromhex("41F900C00004")      # lea $C00004,a0
c += bytes.fromhex("43F900C00000")      # lea $C00000,a1
def reg(r, v): c.extend(bytes.fromhex("30BC") + struct.pack(">H", 0x8000 | r << 8 | v))
def ctl(v): c.extend(bytes.fromhex("20BC") + struct.pack(">I", v))
def dl(v): c.extend(bytes.fromhex("22BC") + struct.pack(">I", v))
def dw(v): c.extend(bytes.fromhex("32BC") + struct.pack(">H", v))
for r, v in [(0, 4), (1, 0x44), (2, 0x30), (5, 0x6C), (11, 0), (12, 0x81), (15, 2), (16, 1)]: reg(r, v)
ctl(0xC0000000)                         # CRAM
for col in [0x0000, 0x000E, 0x00E0, 0x0E00, 0x0EE0, 0x00EE, 0x0E0E, 0x0EEE]: dw(col)
ctl(0x40200000)                         # VRAM 0x20: baldosas 1..5
for _ in range(8): dl(0x11111111)       # 1: rojo liso
for i in range(8): dl(0x12121212 if i % 2 == 0 else 0x21212121)   # 2: tablero rojo/verde
for i in range(8): dl([0x33333333, 0x30000003, 0x30000003, 0x30333303, 0x30333303, 0x30000003, 0x30000003, 0x33333333][i])  # 3: caja azul
for i in range(8): dl(0x44444444 if i < 4 else 0x40404040)         # 4
ctl(0x40000003)                         # plano A en 0xC000: fila de baldosas 2 y 3
for i in range(40): dw(2 if i % 2 == 0 else 3)
ctl(0x58000003)                         # SAT en 0xD800: un sprite 2x2 con las baldosas 3,4,... y enlace 0
dw(168); dw(0x0500); dw(0x0003); dw(188)
c += bytes.fromhex("60FE")              # bra.s *
rom = bytearray(0x200) + c
rom += bytes(0x8000 - len(rom))
vec = [0x00FFFFFE, 0x200] + [0x200] * 62
rom[0:256] = b"".join(struct.pack(">I", v) for v in vec)
rom[0x100:0x110] = b"SEGA MEGA DRIVE "
rom[0x110:0x120] = b"(C)TEST 2026.NOV"
rom[0x120:0x150] = b"PRUEBA GRAFICA SINTETICA".ljust(0x30)
rom[0x150:0x180] = b"PRUEBA GRAFICA SINTETICA".ljust(0x30)
rom[0x180:0x18E] = b"GM 00000000-00"
rom[0x190:0x1A0] = b"J               "
rom[0x1A0:0x1A8] = struct.pack(">II", 0, 0x7FFF)
rom[0x1F0:0x1F3] = b"JUE"
open(out, "wb").write(rom)
