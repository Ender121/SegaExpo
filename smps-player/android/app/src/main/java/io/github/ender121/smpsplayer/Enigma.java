package io.github.ender121.smpsplayer;

/** Descompresor Enigma (mapas de baldosas de Sonic 1/2/3&K), traducido paso a paso del EniDec de s2disasm. */
final class Enigma {
    private Enigma() {}

    static final class Map {
        int[] words;      // entradas de 16 bits (prioridad, paleta, flips, índice de baldosa)
        int consumed;     // bytes que ocupa el bloque comprimido
    }

    private static final int[] AND = {1, 3, 7, 0xF, 0x1F, 0x3F, 0x7F, 0xFF, 0x1FF, 0x3FF, 0x7FF, 0xFFF, 0x1FFF, 0x3FFF, 0x7FFF, 0xFFFF};

    private static final class St {
        byte[] s; int a0; int d5, d6, d4, a2, a3, a4, a5;
        int[] out = new int[1024]; int n;
        int rd() { int v = a0 < s.length ? s[a0] & 255 : 0; a0++; return v; }
        void put(int w) { if (n == out.length) out = java.util.Arrays.copyOf(out, n * 2); out[n++] = w & 0xFFFF; }
        void chk(int d0) {                       // EniDec_ChkGetNextByte
            d6 -= d0;
            if (d6 < 9) { d6 += 8; d5 = ((d5 << 8) & 0xFFFF) | rd(); }
        }
        boolean bit(int b) { return ((d5 >> b) & 1) != 0; }
        int inline() {                           // EniDec_GetInlineCopyVal
            int d3 = a3, d1 = d4 & 255;
            if ((d1 & 0x80) != 0) { d6--; if (bit(d6)) d3 |= 0x8000; }
            d1 = (d1 << 1) & 255;
            if ((d1 & 0x80) != 0) { d6--; if (bit(d6)) d3 += 0x4000; }
            d1 = (d1 << 1) & 255;
            if ((d1 & 0x80) != 0) { d6--; if (bit(d6)) d3 += 0x2000; }
            d1 = (d1 << 1) & 255;
            if ((d1 & 0x80) != 0) { d6--; if (bit(d6)) d3 |= 0x1000; }
            d1 = (d1 << 1) & 255;
            if ((d1 & 0x80) != 0) { d6--; if (bit(d6)) d3 |= 0x800; }
            d3 &= 0xFFFF;
            int v = d5;
            int d7 = d6 - a5;
            if (d7 >= 0) {
                if (d7 == 0) {                   // .justenough
                    d6 = 16;
                } else {
                    v >>= d7;
                    v &= AND[a5 - 1];
                    v = (v + d3) & 0xFFFF;
                    chk(a5);
                    return v;
                }
            } else {
                d6 = d7 + 16;
                d7 = -d7;
                v = (v << d7) & 0xFFFF;
                int b = a0 < s.length ? s[a0] & 255 : 0;
                int r = ((b << d7) | (b >> (8 - d7))) & 255;      // rol.b d7
                r &= AND[d7 - 1];
                v = (v + r) & 0xFFFF;
            }
            v &= AND[a5 - 1];                    // .maskvalue
            v = (v + d3) & 0xFFFF;
            d5 = (rd() << 8); d5 |= rd();
            return v;
        }
    }

    /** Descomprime el mapa que empieza en off; startTile se suma a cada baldosa (el d0 de EniDec). null si no es válido. */
    static Map decode(byte[] src, int off, int startTile) {
        if (off < 0 || off + 8 > src.length) return null;
        St t = new St();
        t.s = src; t.a0 = off;
        t.a3 = startTile & 0xFFFF;
        t.a5 = (byte) t.rd() & 0xFFFF;           // ext.w: se conserva el signo, pero un valor sano es 1..16
        if (t.a5 < 1 || t.a5 > 16) return null;
        t.d4 = (t.rd() << 3) & 255;
        t.a2 = ((t.rd() << 8) | t.rd()); t.a2 = (t.a2 + t.a3) & 0xFFFF;
        t.a4 = ((t.rd() << 8) | t.rd()); t.a4 = (t.a4 + t.a3) & 0xFFFF;
        t.d5 = (t.rd() << 8); t.d5 |= t.rd();
        t.d6 = 16;
        while (true) {
            if (t.a0 > src.length + 4 || t.n > (1 << 20)) return null;     // datos truncados o corruptos
            int d0 = 7;
            int d1 = (t.d5 >> (t.d6 - 7)) & 0x7F;
            int d2 = d1;
            if (d1 < 0x40) { d0 = 6; d2 >>= 1; }
            t.chk(d0);
            d2 &= 0xF;
            d1 >>= 4;
            int cnt = d2 + 1;
            switch (d1) {
                case 0: case 1:
                    for (int i = 0; i < cnt; i++) { t.put(t.a2); t.a2 = (t.a2 + 1) & 0xFFFF; }
                    break;
                case 2: case 3:
                    for (int i = 0; i < cnt; i++) t.put(t.a4);
                    break;
                case 4: { int v = t.inline(); for (int i = 0; i < cnt; i++) t.put(v); break; }
                case 5: { int v = t.inline(); for (int i = 0; i < cnt; i++) { t.put(v); v = (v + 1) & 0xFFFF; } break; }
                case 6: { int v = t.inline(); for (int i = 0; i < cnt; i++) { t.put(v); v = (v - 1) & 0xFFFF; } break; }
                default:
                    if (d2 == 0xF) {                // fin del bloque
                        int a0 = t.a0 - 1;
                        if (t.d6 == 16) a0--;
                        if (((a0 - off) & 1) != 0) a0++;
                        Map m = new Map();
                        m.words = java.util.Arrays.copyOf(t.out, t.n);
                        m.consumed = a0 - off;
                        return m;
                    }
                    for (int i = 0; i < cnt; i++) t.put(t.inline());
            }
        }
    }
}
