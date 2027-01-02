package io.github.ender121.smpsplayer;

import java.util.ArrayList;
import java.util.List;

/** Decodificador de GIF con todos sus frames (Android solo lee el primero). Sin dependencias de Android. */
final class Gif {
    private Gif() {}

    static final class Anim {
        int w, h;
        final List<int[]> frames = new ArrayList<int[]>();   // cada frame ya compuesto, ARGB, w*h
    }

    static boolean isGif(byte[] f) {
        return f.length > 13 && f[0] == 'G' && f[1] == 'I' && f[2] == 'F' && f[3] == '8';
    }

    static Anim decode(byte[] f, int maxPixels) throws Exception {
        if (!isGif(f)) throw new Exception("no es un GIF");
        Anim a = new Anim();
        a.w = le16(f, 6); a.h = le16(f, 8);
        if (a.w <= 0 || a.h <= 0 || (long) a.w * a.h > maxPixels) throw new Exception("tamaño de GIF no válido (" + a.w + "×" + a.h + ")");
        int p = 13;
        int[] global = null;
        if ((f[10] & 0x80) != 0) {
            int n = 2 << (f[10] & 7);
            global = colors(f, p, n);
            p += n * 3;
        }
        int[] canvas = new int[a.w * a.h];
        int transparent = -1, disposal = 0;
        while (p < f.length) {
            int b = f[p++] & 255;
            if (b == 0x3B) break;                              // fin
            if (b == 0x21) {                                   // extensión
                int label = f[p++] & 255;
                if (label == 0xF9 && p + 5 < f.length && (f[p] & 255) >= 4) {
                    disposal = f[p + 1] >> 2 & 7;
                    transparent = (f[p + 1] & 1) != 0 ? f[p + 4] & 255 : -1;
                }
                p = skipBlocks(f, p);
                continue;
            }
            if (b != 0x2C) break;                              // basura al final
            if (p + 10 > f.length) break;
            int x0 = le16(f, p), y0 = le16(f, p + 2), w = le16(f, p + 4), h = le16(f, p + 6), flags = f[p + 8] & 255;
            p += 9;
            int[] pal = global;
            if ((flags & 0x80) != 0) {
                int n = 2 << (flags & 7);
                pal = colors(f, p, n);
                p += n * 3;
            }
            if (pal == null) throw new Exception("GIF sin paleta");
            if (w <= 0 || h <= 0 || (long) w * h > maxPixels) throw new Exception("frame de GIF no válido");
            if ((long) a.w * a.h * (a.frames.size() + 1) > maxPixels)
                throw new Exception("el GIF tiene demasiados frames para su tamaño (" + a.w + "×" + a.h + ")");
            int minCode = f[p++] & 255;
            byte[] data = new byte[f.length - p];
            int len = 0;
            while (p < f.length) {
                int n = f[p++] & 255;
                if (n == 0) break;
                int c = Math.min(n, f.length - p);
                System.arraycopy(f, p, data, len, c);
                len += c; p += c;
            }
            byte[] idx = lzw(data, len, minCode, w * h);
            int[] before = disposal == 3 ? canvas.clone() : null;
            boolean inter = (flags & 0x40) != 0;
            int row = 0;
            int[] start = {0, 4, 2, 1}, step = {8, 8, 4, 2};
            for (int pass = 0; pass < (inter ? 4 : 1); pass++)
                for (int y = inter ? start[pass] : 0; y < h; y += inter ? step[pass] : 1, row++)
                    for (int x = 0; x < w; x++) {
                        int v = idx[row * w + x] & 255;
                        if (v == transparent || v >= pal.length) continue;
                        if (x0 + x < a.w && y0 + y < a.h) canvas[(y0 + y) * a.w + x0 + x] = pal[v];
                    }
            a.frames.add(canvas.clone());
            if (disposal == 2) {                               // limpiar el rectángulo del frame
                for (int y = y0; y < Math.min(a.h, y0 + h); y++)
                    for (int x = x0; x < Math.min(a.w, x0 + w); x++) canvas[y * a.w + x] = 0;
            } else if (before != null) canvas = before;
            transparent = -1; disposal = 0;
        }
        if (a.frames.isEmpty()) throw new Exception("el GIF no tiene frames");
        return a;
    }

    private static byte[] lzw(byte[] d, int len, int minCode, int count) throws Exception {
        if (minCode < 1 || minCode > 11) throw new Exception("GIF dañado");
        byte[] out = new byte[count], suffix = new byte[4096], stack = new byte[4097];
        int[] prefix = new int[4096];
        int clear = 1 << minCode, end = clear + 1, next = clear + 2, size = minCode + 1, prev = -1, first = 0;
        for (int i = 0; i < clear; i++) suffix[i] = (byte) i;
        int bits = 0, nbits = 0, pos = 0, n = 0;
        while (n < count) {
            while (nbits < size) {
                if (pos >= len) return out;                    // cortado: el resto queda en 0
                bits |= (d[pos++] & 255) << nbits;
                nbits += 8;
            }
            int code = bits & ((1 << size) - 1);
            bits >>>= size; nbits -= size;
            if (code == clear) { next = clear + 2; size = minCode + 1; prev = -1; continue; }
            if (code == end) break;
            if (code > next || (prev < 0 && code >= clear)) throw new Exception("GIF dañado");
            int sp = 0, c = code;
            if (prev >= 0 && code == next) { stack[sp++] = (byte) first; c = prev; }
            while (c >= clear) { stack[sp++] = suffix[c]; c = prefix[c]; }
            first = suffix[c] & 255;
            stack[sp++] = (byte) first;
            while (sp > 0 && n < count) out[n++] = stack[--sp];
            if (prev >= 0 && next < 4096) {
                prefix[next] = prev; suffix[next] = (byte) first; next++;
                if (next == 1 << size && size < 12) size++;
            }
            prev = code;
        }
        return out;
    }

    private static int skipBlocks(byte[] f, int p) {
        while (p < f.length) {
            int n = f[p++] & 255;
            if (n == 0) break;
            p += n;
        }
        return p;
    }

    private static int[] colors(byte[] f, int p, int n) throws Exception {
        if (p + n * 3 > f.length) throw new Exception("GIF dañado");
        int[] c = new int[n];
        for (int i = 0; i < n; i++) c[i] = 0xFF000000 | (f[p + i * 3] & 255) << 16 | (f[p + i * 3 + 1] & 255) << 8 | (f[p + i * 3 + 2] & 255);
        return c;
    }

    private static int le16(byte[] f, int o) { return (f[o] & 255) | (f[o + 1] & 255) << 8; }
}
