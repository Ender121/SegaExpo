package io.github.ender121.smpsplayer;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/**
 * Compresión «SSC» de Sonic Spinball (Mega Drive): LZSS con ventana circular de 4096 bytes.
 * Formato tomado de SpinTool (Eggplant891/SonicSpintool, ssc_decompressor.cpp / ssc_compressor.cpp):
 *  - cada grupo empieza con un byte de 8 banderas (bit 0 primero): 1 = un byte literal, 0 = copia de 2 bytes
 *  - copia: byte bajo de la posición de origen; byte alto = 4 bits altos de la posición (bits 4-7) + longitud-2 (bits 0-3, longitud 2..17)
 *  - la posición es un índice de la ventana: el byte número n de la salida (desde 0) está en la casilla (n+1)&0xFFF; la ventana empieza a cero
 *  - la posición 0 no se puede usar: una copia con origen 0 es el final del flujo
 */
final class Ssc {
    private Ssc() {}

    static final class Block { byte[] data; int consumed; }

    /** Descomprime desde off; null si el flujo está truncado. */
    static Block decode(byte[] in, int off) {
        byte[] win = new byte[0x1000];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int n = 0, p = off;
        boolean end = false;
        while (!end) {
            if (p >= in.length) return null;
            int hdr = in[p++] & 255;
            for (int i = 0; i < 8; i++) {
                boolean raw = (hdr & 1) != 0;
                hdr >>= 1;
                if (raw) {
                    if (p >= in.length) return null;
                    byte v = in[p++];
                    out.write(v); n++;
                    win[n & 0xFFF] = v;
                } else {
                    if (p + 2 > in.length) return null;
                    int src = in[p] & 255, ctl = in[p + 1] & 255;
                    p += 2;
                    src |= (ctl & 0xF0) << 4;
                    if (src == 0) { end = true; break; }
                    int cnt = (ctl & 0x0F) + 2;
                    for (int k = 0; k < cnt; k++) {
                        byte v = win[src & 0xFFF];
                        out.write(v); n++;
                        win[n & 0xFFF] = v;
                        src = (src + 1) & 0xFFF;
                    }
                    if (out.size() > 16 << 20) return null;
                }
            }
        }
        Block b = new Block();
        b.data = out.toByteArray();
        b.consumed = p - off;
        return b;
    }

    /** Escritor de grupos de 8 fragmentos. */
    private static final class W {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] buf = new byte[16];
        int len = 0, bit = 0, hdr = 0;
        private void open() { if (bit == 8) flush(); }
        private void flush() { out.write(hdr); out.write(buf, 0, len); hdr = 0; len = 0; bit = 0; }
        void lit(byte v) { open(); hdr |= 1 << bit; bit++; buf[len++] = v; }
        void copy(int src, int cnt) { open(); bit++; buf[len++] = (byte) src; buf[len++] = (byte) (((src >> 4) & 0xF0) | (cnt - 2)); }
        byte[] end() {
            copy(0, 2);                       // origen 0 = fin del flujo
            flush();
            out.write(0);                     // relleno, como SpinTool
            return out.toByteArray();
        }
    }

    /** Comprime buscando repeticiones en la ventana (SpinTool solo escribe literales; esto ocupa menos y se lee igual). */
    static byte[] encode(byte[] d) {
        W w = new W();
        int n = d.length, i = 0, inserted = 0;
        int[] head = new int[0x10000]; Arrays.fill(head, -1);
        int[] prev = new int[Math.max(n, 1)];
        while (i < n) {
            for (; inserted < i && inserted + 1 < n; inserted++) {
                int h = ((d[inserted] & 255) << 8) | (d[inserted + 1] & 255);
                prev[inserted] = head[h]; head[h] = inserted;
            }
            int best = 0, bestJ = -1;
            if (i + 1 < n) {
                int h = ((d[i] & 255) << 8) | (d[i + 1] & 255);
                int tries = 128, max = Math.min(17, n - i);
                for (int j = head[h]; j >= 0 && tries-- > 0; j = prev[j]) {
                    if (i - j > 4095) break;
                    if (((j + 1) & 0xFFF) == 0) continue;           // la casilla 0 es el terminador
                    int l = 0;
                    while (l < max && d[j + l] == d[i + l]) l++;     // j+l puede pasar de i: copia solapada, igual que al decodificar
                    if (l > best) { best = l; bestJ = j; if (l == max) break; }
                }
            }
            if (best >= 2) { w.copy((bestJ + 1) & 0xFFF, best); i += best; }
            else { w.lit(d[i]); i++; }
        }
        return w.end();
    }
}
