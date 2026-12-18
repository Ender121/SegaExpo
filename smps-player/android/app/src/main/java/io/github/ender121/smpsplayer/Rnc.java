package io.github.ender121.smpsplayer;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/**
 * Compresión RNC método 1 («Rob Northen Compression», Huffman + LZ), la de los gráficos, objetos y colisión de Sonic 3D Blast (Mega Drive).
 * Cabecera: "RNC" 01, tamaño descomprimido (4, BE), tamaño comprimido (4), CRC16 descomprimido (2), CRC16 comprimido (2), holgura (1), nº de bloques (1).
 * Flujo de bits: palabras de 16 bits little-endian, bit bajo primero; los bytes literales van intercalados en el flujo.
 * Cada bloque: 3 tablas de Huffman (literales, distancias, longitudes), nº de repeticiones (16 bits) y los pares literales/copia.
 */
final class Rnc {
    private Rnc() {}

    static final class Block { byte[] data; int consumed; }

    static int crc16(byte[] d, int off, int len) {
        int[] t = new int[256];
        for (int i = 0; i < 256; i++) { int c = i; for (int k = 0; k < 8; k++) c = (c & 1) != 0 ? (c >>> 1) ^ 0xA001 : c >>> 1; t[i] = c; }
        int c = 0;
        for (int i = 0; i < len; i++) c = (c >>> 8) ^ t[(c ^ d[off + i]) & 0xFF];
        return c & 0xFFFF;
    }

    private static final class Bits {
        final byte[] d; int pos, buf, cnt;
        Bits(byte[] d, int pos) { this.d = d; this.pos = pos; }
        int bit() throws Exception {
            if (cnt == 0) {
                if (pos >= d.length) throw new Exception("RNC truncado");
                buf = (d[pos] & 255) | (pos + 1 < d.length ? (d[pos + 1] & 255) << 8 : 0);
                pos += 2; cnt = 16;
            }
            int v = buf & 1; buf >>>= 1; cnt--;
            return v;
        }
        int bits(int n) throws Exception { int v = 0; for (int i = 0; i < n; i++) v |= bit() << i; return v; }
    }

    private static int[][] table(Bits b) throws Exception {
        int n = b.bits(5);
        int[] lens = new int[n];
        for (int i = 0; i < n; i++) lens[i] = b.bits(4);
        int[][] codes = new int[n][];            // {longitud, código en el orden en que se leen los bits}
        int val = 0;
        for (int l = 1; l <= 16; l++) {
            for (int i = 0; i < n; i++) if (lens[i] == l) {
                int r = 0;
                for (int k = 0; k < l; k++) r |= ((val >> k) & 1) << (l - 1 - k);
                codes[i] = new int[] {l, r};
                val++;
            }
            val <<= 1;
        }
        return codes;
    }

    private static int sym(Bits b, int[][] t) throws Exception {
        int code = 0;
        for (int l = 1; l <= 16; l++) {
            code |= b.bit() << (l - 1);
            for (int i = 0; i < t.length; i++) {
                int[] c = t[i];
                if (c != null && c[0] == l && c[1] == code) {
                    int v = i;
                    if (v >= 2) v = (1 << (v - 1)) | b.bits(v - 1);
                    return v;
                }
            }
        }
        throw new Exception("código Huffman no válido");
    }

    /** Descomprime un RNC método 1 que empieza en off; null si no es RNC1 o falla (también si no cuadra el CRC). */
    static Block decode(byte[] d, int off) {
        try {
            if (off < 0 || off + 18 > d.length || d[off] != 'R' || d[off + 1] != 'N' || d[off + 2] != 'C' || d[off + 3] != 1) return null;
            int ulen = be32(d, off + 4), plen = be32(d, off + 8), ucrc = ((d[off + 12] & 255) << 8) | (d[off + 13] & 255);
            if (ulen < 0 || ulen > 16 << 20 || plen < 0) return null;
            Bits b = new Bits(d, off + 18);
            b.bits(2);
            byte[] o = new byte[ulen]; int n = 0;
            while (n < ulen) {
                int[][] raw = table(b), dist = table(b), len = table(b);
                int cnt = b.bits(16);
                while (true) {
                    int rl = sym(b, raw);
                    if (n + rl > ulen || b.pos + rl > d.length) return null;
                    for (int i = 0; i < rl; i++) o[n++] = d[b.pos++];
                    if (--cnt <= 0) break;
                    int back = sym(b, dist) + 1, l = sym(b, len) + 2;
                    if (back > n || n + l > ulen) return null;
                    for (int i = 0; i < l; i++) { o[n] = o[n - back]; n++; }
                }
            }
            if (crc16(o, 0, o.length) != ucrc) return null;
            Block r = new Block();
            r.data = o; r.consumed = 18 + plen;
            return r;
        } catch (Exception e) { return null; }
    }

    private static int be32(byte[] d, int p) { return ((d[p] & 255) << 24) | ((d[p + 1] & 255) << 16) | ((d[p + 2] & 255) << 8) | (d[p + 3] & 255); }

    // ---------- compresión (solo literales: el flujo es válido, pero no reduce el tamaño) ----------
    private static final class W {
        int cur = 0, cnt = 0; int slot = -1;                                // palabra de bits en curso y su hueco en la salida
        byte[] buf = new byte[1 << 20]; int len = 0;
        void bit(int v) {
            if (cnt == 0) { slot = len; len += 2; if (len + 4 > buf.length) buf = Arrays.copyOf(buf, buf.length * 2); cur = 0; }
            cur |= (v & 1) << cnt; cnt++;
            if (cnt == 16) { buf[slot] = (byte) cur; buf[slot + 1] = (byte) (cur >> 8); cnt = 0; }
        }
        void bits(int v, int n) { for (int i = 0; i < n; i++) bit(v >> i); }
        void rawByte(byte v) { if (len + 2 > buf.length) buf = Arrays.copyOf(buf, buf.length * 2); buf[len++] = v; }
        byte[] finish() {
            if (cnt > 0) { buf[slot] = (byte) cur; buf[slot + 1] = (byte) (cur >> 8); cnt = 0; }
            return Arrays.copyOf(buf, len);
        }
    }

    /**
     * Cada bloque lleva hasta 32768 bytes como un único tramo literal (tabla de literales con un solo símbolo; sin copias).
     * ATENCIÓN: no está comprobado con el cargador del juego, solo con el descompresor de esta clase.
     */
    static byte[] encode(byte[] d) {
        W w = new W();
        w.bits(0, 2);
        int pos = 0, chunks = 0;
        do {
            int n = Math.min(32768, d.length - pos);
            int s = n < 2 ? n : 32 - Integer.numberOfLeadingZeros(n);        // símbolo: n en [2^(s-1), 2^s-1]
            // tabla de literales: s+1 entradas, solo la s con longitud 1 (código «0»)
            w.bits(s + 1, 5);
            for (int i = 0; i <= s; i++) w.bits(i == s ? 1 : 0, 4);
            w.bits(0, 5);                                                    // distancias: vacía
            w.bits(0, 5);                                                    // longitudes: vacía
            w.bits(1, 16);                                                   // una sola repetición
            w.bit(0);                                                        // código del símbolo
            if (s >= 2) w.bits(n & ((1 << (s - 1)) - 1), s - 1);
            for (int i = 0; i < n; i++) w.rawByte(d[pos + i]);
            pos += n; chunks++;
        } while (pos < d.length);
        byte[] body = w.finish();
        byte[] out = new byte[18 + body.length];
        out[0] = 'R'; out[1] = 'N'; out[2] = 'C'; out[3] = 1;
        put32(out, 4, d.length); put32(out, 8, body.length);
        int uc = crc16(d, 0, d.length), pc = crc16(body, 0, body.length);
        out[12] = (byte) (uc >> 8); out[13] = (byte) uc; out[14] = (byte) (pc >> 8); out[15] = (byte) pc;
        out[16] = 0; out[17] = (byte) chunks;
        System.arraycopy(body, 0, out, 18, body.length);
        return out;
    }

    private static void put32(byte[] b, int p, int v) { b[p] = (byte) (v >> 24); b[p + 1] = (byte) (v >> 16); b[p + 2] = (byte) (v >> 8); b[p + 3] = (byte) v; }
}
