package io.github.ender121.smpsplayer;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/** Kosinski y Kosinski con módulos (KosinskiM, el de Sonic 3&K), según KosDec de s2disasm y el cargador de módulos de S3K. */
final class Kosinski {
    private Kosinski() {}

    static final class Block { byte[] data; int consumed; }

    /** Descomprime un flujo Kosinski que empieza en off. null si está truncado o es inválido. */
    static Block decode(byte[] s, int off) {
        return decode0(Arrays.copyOf(s, s.length + 4), off, s.length);
    }

    /**
     * Prueba rápida para escanear ROMs: recorre el flujo sin guardar nada. s debe llevar 4 bytes de relleno.
     * Devuelve el tamaño descomprimido (y deja en used[0] los bytes comprimidos) o -1 si no es un flujo válido.
     */
    static int probe(byte[] s, int off, int srcLen, int maxOut, int maxIn, int[] used) {
        int n = 0, p = off, desc, left;
        try {
            if (p + 2 > srcLen) return -1;
            desc = (s[p] & 255) | ((s[p + 1] & 255) << 8); p += 2; left = 16;
            while (true) {
                if (p - off > maxIn) return -1;
                int bit = desc & 1; desc >>= 1;
                if (--left == 0) { desc = (s[p] & 255) | ((s[p + 1] & 255) << 8); p += 2; left = 16; }
                if (bit != 0) { p++; if (++n > maxOut) return -1; continue; }
                int dist, len;
                bit = desc & 1; desc >>= 1;
                if (--left == 0) { desc = (s[p] & 255) | ((s[p + 1] & 255) << 8); p += 2; left = 16; }
                if (bit == 0) {
                    int c = 0;
                    for (int i = 0; i < 2; i++) {
                        c = (c << 1) | (desc & 1); desc >>= 1;
                        if (--left == 0) { desc = (s[p] & 255) | ((s[p + 1] & 255) << 8); p += 2; left = 16; }
                    }
                    len = c + 2;
                    dist = 256 - (s[p++] & 255);
                } else {
                    int d0 = s[p++] & 255, d1 = s[p++] & 255;
                    dist = 0x2000 - (((d1 & 0xF8) << 5) | d0);
                    int c = d1 & 7;
                    if (c != 0) len = c + 2;
                    else {
                        int b = s[p++] & 255;
                        if (b == 0) break;
                        if (b == 1) continue;
                        len = b + 1;
                    }
                }
                if (dist > n || dist < 1) return -1;
                n += len;
                if (n > maxOut) return -1;
            }
        } catch (ArrayIndexOutOfBoundsException e) {
            return -1;
        }
        if (p > srcLen) return -1;
        used[0] = p - off;
        return n;
    }

    // s lleva 4 bytes de relleno: al consumir el último bit de un descriptor se lee el siguiente aunque ya no haga falta.
    private static Block decode0(byte[] s, int off, int srcLen) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] out = new byte[1 << 16];
        int n = 0, p = off;
        int desc = 0, left = 0;
        try {
            if (p + 2 > srcLen) return null;
            desc = (s[p] & 255) | ((s[p + 1] & 255) << 8); p += 2; left = 16;
            while (true) {
                int bit = desc & 1; desc >>= 1;
                if (--left == 0) { desc = (s[p] & 255) | ((s[p + 1] & 255) << 8); p += 2; left = 16; }
                if (bit != 0) { out = put(out, n++, s[p++]); if (n > (4 << 20)) return null; continue; }
                int dist, len;
                bit = desc & 1; desc >>= 1;
                if (--left == 0) { desc = (s[p] & 255) | ((s[p + 1] & 255) << 8); p += 2; left = 16; }
                if (bit == 0) {                                   // copia corta: 2 bits de longitud + 1 byte de distancia
                    int c = 0;
                    for (int i = 0; i < 2; i++) {
                        c = (c << 1) | (desc & 1); desc >>= 1;
                        if (--left == 0) { desc = (s[p] & 255) | ((s[p + 1] & 255) << 8); p += 2; left = 16; }
                    }
                    len = c + 2;
                    dist = 256 - (s[p++] & 255);
                } else {                                          // copia larga: 13 bits de distancia + longitud
                    int d0 = s[p++] & 255, d1 = s[p++] & 255;
                    dist = 0x2000 - (((d1 & 0xF8) << 5) | d0);
                    int c = d1 & 7;
                    if (c != 0) len = c + 2;
                    else {
                        int b = s[p++] & 255;
                        if (b == 0) break;                        // fin
                        if (b == 1) continue;                     // «nuevo descriptor»: sin copia
                        len = b + 1;
                    }
                }
                if (dist > n || dist < 1) return null;
                for (int i = 0; i < len; i++) { out = put(out, n, out[n - dist]); n++; }
                if (n > (4 << 20)) return null;
            }
        } catch (ArrayIndexOutOfBoundsException e) {
            return null;
        }
        Block b = new Block();
        b.data = Arrays.copyOf(out, n);
        b.consumed = p - off;
        return b;
    }

    private static byte[] put(byte[] a, int i, byte v) {
        if (i >= a.length) a = Arrays.copyOf(a, a.length * 2);
        a[i] = v;
        return a;
    }

    // ---- compresión ----
    private static final class W {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 12]; int n;
        int descAt = -1, bits, cur;
        void raw(int b) { if (n == buf.length) buf = Arrays.copyOf(buf, n * 2); buf[n++] = (byte) b; }
        // Como KosDec: el descriptor siguiente se lee justo al consumir el bit 16, antes de los datos de esa instrucción.
        void bit(int b) {
            if (descAt < 0) newDesc();
            cur |= (b & 1) << bits; bits++;
            if (bits == 16) newDesc();
        }
        void newDesc() { flush(); descAt = n; raw(0); raw(0); bits = 0; cur = 0; }
        void flush() { if (descAt >= 0) { buf[descAt] = (byte) cur; buf[descAt + 1] = (byte) (cur >> 8); } }
        byte[] done() { flush(); return Arrays.copyOf(buf, n); }
    }

    static byte[] encode(byte[] d) {
        W w = new W();
        int n = d.length;
        int[] head = new int[1 << 16];
        int[] prev = new int[Math.max(1, n)];
        Arrays.fill(head, -1);
        int i = 0;
        while (i < n) {
            int bestLen = 0, bestDist = 0;
            if (i + 1 < n) {
                int maxLen = Math.min(256, n - i);
                // candidatos por hash de 3 bytes (o de 2 para copias cortas)
                if (i + 2 < n) {
                    int h = hash(d, i);
                    int c = head[h], tries = 0;
                    while (c >= 0 && i - c <= 8192 && tries++ < 128) {
                        int l = 0;
                        while (l < maxLen && d[c + l] == d[i + l]) l++;
                        if (l > bestLen) { bestLen = l; bestDist = i - c; if (l == maxLen) break; }
                        c = prev[c];
                    }
                }
                if (bestLen < 3) {                      // copia corta (2..5 bytes, distancia <= 256)
                    for (int dist = 1; dist <= 256 && dist <= i; dist++) {
                        int l = 0;
                        int ml = Math.min(5, maxLen);
                        while (l < ml && d[i - dist + l] == d[i + l]) l++;
                        if (l >= 2 && l > bestLen) { bestLen = l; bestDist = dist; if (l == ml) break; }
                    }
                }
            }
            int len = bestLen;
            if (len >= 2 && bestDist <= 256 && len <= 5) {
                w.bit(0); w.bit(0); w.bit((len - 2) >> 1); w.bit((len - 2) & 1);
                w.raw(256 - bestDist);
            } else if (len >= 3) {
                w.bit(0); w.bit(1);
                int o = (0x10000 - bestDist) & 0xFFFF;
                w.raw(o & 0xFF);
                if (len <= 9) { w.raw(((o >> 5) & 0xF8) | (len - 2)); }
                else { w.raw((o >> 5) & 0xF8); w.raw(len - 1); }
            } else {
                w.bit(1); w.raw(d[i]);
                len = 1;
            }
            for (int k = 0; k < len; k++, i++) if (i + 2 < n) { int h = hash(d, i); prev[i] = head[h]; head[h] = i; }
        }
        w.bit(0); w.bit(1); w.raw(0); w.raw(0xF0); w.raw(0);     // marca de fin
        return w.done();
    }

    private static int hash(byte[] d, int i) {
        return ((d[i] & 255) * 0x9E5 ^ (d[i + 1] & 255) * 0x3D1 ^ (d[i + 2] & 255) * 0x1F3F) & 0xFFFF;
    }

    // ---- KosinskiM ----
    static final int MODULE = 0x1000;

    static Block decodeModuled(byte[] s, int off) {
        if (off + 2 > s.length) return null;
        int total = ((s[off] & 255) << 8) | (s[off + 1] & 255);
        if (total == 0) return null;
        byte[] out = new byte[total];
        byte[] pad = Arrays.copyOf(s, s.length + 4);
        int n = 0, p = off + 2;
        while (n < total) {
            Block b = decode0(pad, p, s.length);
            if (b == null) return null;
            int want = Math.min(MODULE, total - n);
            // El último módulo puede traer más datos de los que declara la cabecera (pasa en Starpost Stars): se recorta.
            if (b.data.length < want || (b.data.length > want && n + want < total)) return null;
            System.arraycopy(b.data, 0, out, n, want);
            n += want;
            p += n < total ? (b.consumed + 15) & ~15 : b.consumed;
        }
        Block r = new Block();
        r.data = out; r.consumed = p - off;
        return r;
    }

    static byte[] encodeModuled(byte[] d) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(d.length >> 8); o.write(d.length);
        for (int p = 0; p < d.length; p += MODULE) {
            byte[] c = encode(Arrays.copyOfRange(d, p, Math.min(d.length, p + MODULE)));
            o.write(c, 0, c.length);
            if (p + MODULE < d.length) for (int k = c.length; (k & 15) != 0; k++) o.write(0);
        }
        return o.toByteArray();
    }
}
