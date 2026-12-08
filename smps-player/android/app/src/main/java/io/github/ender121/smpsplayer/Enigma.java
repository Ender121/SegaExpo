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

    // ---- compresión ----
    private static final class Bits {
        final java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        int acc, n;
        void put(int v, int bits) {           // MSB primero
            for (int b = bits - 1; b >= 0; b--) {
                acc = (acc << 1) | ((v >> b) & 1);
                if (++n == 8) { o.write(acc); acc = 0; n = 0; }
            }
        }
        void flush() { while (n != 0) put(0, 1); }
    }

    /** Comprime entradas de mapa (palabras de 16 bits, con baldosa inicial 0). Siempre produce un flujo válido para EniDec. */
    static byte[] encode(int[] w) {
        int maxIdx = 0, flags = 0;
        for (int v : w) { maxIdx = Math.max(maxIdx, v & 0x7FF); flags |= v & 0xF800; }
        int a5 = 1;
        while ((1 << a5) <= maxIdx) a5++;
        int hdr = ((flags & 0x8000) != 0 ? 16 : 0) | ((flags & 0x4000) != 0 ? 8 : 0) | ((flags & 0x2000) != 0 ? 4 : 0)
                | ((flags & 0x1000) != 0 ? 2 : 0) | ((flags & 0x0800) != 0 ? 1 : 0);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        out.write(a5); out.write(hdr);
        java.util.HashMap<Integer, Integer> freq = new java.util.HashMap<Integer, Integer>();
        int a4 = 0, best4 = 0;
        for (int v : w) { Integer c = freq.get(v); c = c == null ? 1 : c + 1; freq.put(v, c); if (c > best4) { best4 = c; a4 = v; } }
        out.write(0); out.write(0);                                        // base de copia incremental (sin usar)
        out.write(a4 >> 8); out.write(a4);                                 // valor más repetido: se copia con códigos de 6 bits
        Bits b = new Bits();
        int n = w.length, i = 0;
        while (i < n) {
            int rep = 1, inc = 1, dec = 1;
            while (i + rep < n && rep < 16 && w[i + rep] == w[i]) rep++;
            while (i + inc < n && inc < 16 && w[i + inc] == ((w[i] + inc) & 0xFFFF)) inc++;
            while (i + dec < n && dec < 16 && w[i + dec] == ((w[i] - dec) & 0xFFFF)) dec++;
            int best = Math.max(rep, Math.max(inc, dec));
            if (w[i] == a4) {
                b.put(0x10 | (rep - 1), 6);
                i += rep;
            } else if (best >= 2) {
                int type = rep == best ? 0 : inc == best ? 1 : 2;
                b.put(1, 1); b.put(type, 2); b.put(best - 1, 4);
                putInline(b, w[i], hdr, a5);
                i += best;
            } else {
                int cnt = 1;      // serie de valores sueltos hasta que empiece una repetición, máx. 15 (16 = marca de fin)
                while (i + cnt < n && cnt < 15 && w[i + cnt] != a4 && !(i + cnt + 1 < n && (w[i + cnt + 1] == w[i + cnt] || w[i + cnt + 1] == ((w[i + cnt] + 1) & 0xFFFF)))) cnt++;
                b.put(1, 1); b.put(3, 2); b.put(cnt - 1, 4);
                for (int k = 0; k < cnt; k++) putInline(b, w[i + k], hdr, a5);
                i += cnt;
            }
        }
        b.put(0x7F, 7);                                                    // fin
        b.flush();
        byte[] bs = b.o.toByteArray();
        out.write(bs, 0, bs.length);
        if ((out.size() & 1) != 0) out.write(0);
        return out.toByteArray();
    }

    private static void putInline(Bits b, int v, int hdr, int a5) {
        if ((hdr & 16) != 0) b.put((v >> 15) & 1, 1);
        if ((hdr & 8) != 0) b.put((v >> 14) & 1, 1);
        if ((hdr & 4) != 0) b.put((v >> 13) & 1, 1);
        if ((hdr & 2) != 0) b.put((v >> 12) & 1, 1);
        if ((hdr & 1) != 0) b.put((v >> 11) & 1, 1);
        b.put(v & ((1 << a5) - 1), a5);
    }
}
