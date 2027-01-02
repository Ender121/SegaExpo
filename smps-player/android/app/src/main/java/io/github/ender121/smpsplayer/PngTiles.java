package io.github.ender121.smpsplayer;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.zip.Inflater;

/** PNG → baldosas de Mega Drive (8x8, 4 bits). Basado en BitmapToTiles/BmpToTile de SonLVL. Sin dependencias de Android. */
final class PngTiles {
    private PngTiles() {}

    static final int NEW_PALETTE = 0, MATCH = 1, KEEP_INDEX = 2;
    static final int MAX_TILES = 4096, MAX_MAP_TILES = 2048;

    /** PNG indexado leído a mano: Android descarta los índices al decodificar. */
    static final class Indexed {
        int w, h;
        int[] idx;      // índice por píxel
        int[] plte;     // 0xAARRGGBB
    }

    /** Devuelve null si no es un PNG indexado sin entrelazar (o está dañado). */
    static Indexed readIndexed(byte[] f) {
        try {
            if (f.length < 33 || f[0] != (byte) 0x89 || f[1] != 'P' || f[2] != 'N' || f[3] != 'G') return null;
            int w = be32(f, 16), h = be32(f, 20), depth = f[24] & 255;
            if ((f[25] & 255) != 3 || f[28] != 0) return null;
            if (depth != 1 && depth != 2 && depth != 4 && depth != 8) return null;
            if (w <= 0 || h <= 0 || (long) w * h > 4 << 20) return null;
            int[] plte = null;
            byte[] trns = null;
            ByteArrayOutputStream z = new ByteArrayOutputStream();
            int o = 8;
            while (o + 12 <= f.length) {
                int len = be32(f, o);
                if (len < 0 || o + 12L + len > f.length) return null;
                String t = new String(f, o + 4, 4, "ISO-8859-1");
                int d = o + 8;
                if (t.equals("PLTE")) {
                    plte = new int[len / 3];
                    for (int i = 0; i < plte.length; i++)
                        plte[i] = 0xFF000000 | (f[d + i * 3] & 255) << 16 | (f[d + i * 3 + 1] & 255) << 8 | (f[d + i * 3 + 2] & 255);
                } else if (t.equals("tRNS")) trns = Arrays.copyOfRange(f, d, d + len);
                else if (t.equals("IDAT")) z.write(f, d, len);
                else if (t.equals("IEND")) break;
                o += 12 + len;
            }
            if (plte == null || plte.length == 0) return null;
            if (trns != null)
                for (int i = 0; i < trns.length && i < plte.length; i++) plte[i] = (plte[i] & 0xFFFFFF) | (trns[i] & 255) << 24;
            int stride = (w * depth + 7) / 8;
            byte[] raw = new byte[(stride + 1) * h];
            Inflater inf = new Inflater();
            inf.setInput(z.toByteArray());
            int got = 0;
            while (got < raw.length) {
                int n = inf.inflate(raw, got, raw.length - got);
                if (n == 0) break;
                got += n;
            }
            inf.end();
            if (got != raw.length) return null;
            Indexed r = new Indexed();
            r.w = w; r.h = h; r.plte = plte; r.idx = new int[w * h];
            byte[] prev = new byte[stride], cur = new byte[stride];
            for (int y = 0; y < h; y++) {
                int filter = raw[y * (stride + 1)] & 255;
                if (filter > 4) return null;
                System.arraycopy(raw, y * (stride + 1) + 1, cur, 0, stride);
                for (int x = 0; x < stride; x++) {
                    int a = x > 0 ? cur[x - 1] & 255 : 0, b = prev[x] & 255, c = x > 0 ? prev[x - 1] & 255 : 0, p = 0;
                    if (filter == 1) p = a;
                    else if (filter == 2) p = b;
                    else if (filter == 3) p = (a + b) / 2;
                    else if (filter == 4) {
                        int q = a + b - c, pa = Math.abs(q - a), pb = Math.abs(q - b), pc = Math.abs(q - c);
                        p = pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
                    }
                    cur[x] = (byte) (cur[x] + p);
                }
                for (int x = 0; x < w; x++) {
                    int bit = x * depth;
                    int v = (cur[bit / 8] & 255) >> (8 - depth - bit % 8) & ((1 << depth) - 1);
                    if (v >= plte.length) return null;
                    r.idx[y * w + x] = v;
                }
                byte[] s = prev; prev = cur; cur = s;
            }
            return r;
        } catch (Exception e) {
            return null;
        }
    }

    private static int be32(byte[] f, int o) {
        return (f[o] & 255) << 24 | (f[o + 1] & 255) << 16 | (f[o + 2] & 255) << 8 | (f[o + 3] & 255);
    }

    static final class Opt {
        int mode;
        int[][] lines;          // MATCH: líneas de paleta candidatas, 16 colores 0xRRGGBB cada una
        int[] lineIds;          // MATCH: número de línea (0..3) de cada candidata
        boolean columns;        // baldosas por columnas (orden de sprite); no se usa con dedupe
        boolean dedupe;         // quitar repetidas (también espejadas) y generar mapa
        boolean cornerTransparent;
        int frameRows;          // alto en baldosas de cada frame apilado (GIF); 0 = una sola imagen
        byte[] existing = new byte[0];   // baldosas a continuación de las cuales se añade
    }

    static final class Result {
        byte[] tiles;           // existentes + nuevas
        int added;
        int cols, rows;         // tamaño de la imagen en baldosas
        int[] words;            // entradas de mapa Enigma (baldosa, flips, línea); null si no caben en un mapa
        byte[] palette;         // paleta MD generada (NEW_PALETTE) o la del PNG (KEEP_INDEX), big-endian
        int[] preview;          // ARGB, cols*8 x rows*8
    }

    static int level(int c8) { return (c8 * 7 + 127) / 255; }
    static int rgbOfLevels(int r, int g, int b) { return (r * 255 / 7) << 16 | (g * 255 / 7) << 8 | (b * 255 / 7); }
    static int mdWord(int rgb) { return level(rgb & 255) << 9 | level(rgb >> 8 & 255) << 5 | level(rgb >> 16 & 255) << 1; }

    private static int dist(int a, int b) {
        int r = (a >> 16 & 255) - (b >> 16 & 255), g = (a >> 8 & 255) - (b >> 8 & 255), bl = (a & 255) - (b & 255);
        return r * r + g * g + bl * bl;
    }

    /** Índice 1..15 más parecido. El 0 se deja fuera: en un sprite un píxel opaco ahí saldría transparente. */
    static int nearest(int rgb, int[] line) {
        int best = 1, bd = Integer.MAX_VALUE;
        for (int i = 1; i < 16; i++) {
            int d = dist(rgb, line[i]);
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }

    /** argb: píxeles de la imagen; ix: índices del PNG (solo KEEP_INDEX). */
    static Result convert(int[] argb, int w, int h, Indexed ix, Opt o) throws Exception {
        Result r = new Result();
        r.cols = (w + 7) / 8; r.rows = (h + 7) / 8;
        int W = r.cols * 8, H = r.rows * 8;
        boolean[] solid = new boolean[W * H];
        int[] rgb = new int[W * H], raw = new int[W * H];
        int key = argb[0] & 0xFFFFFF;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int k = y * W + x;
                if (o.mode == KEEP_INDEX) { raw[k] = ix.idx[y * w + x]; continue; }
                int c = argb[y * w + x];
                rgb[k] = c & 0xFFFFFF;
                solid[k] = (c >>> 24) >= 128 && !(o.cornerTransparent && rgb[k] == key);
            }

        int[][] lines = o.lines;
        int[] ids = o.lineIds;
        if (o.mode == NEW_PALETTE) {
            int[] line = makePalette(rgb, solid);
            lines = new int[][] {line}; ids = new int[] {0};
            r.palette = new byte[32];
            for (int i = 1; i < 16; i++) put16(r.palette, i * 2, mdWord(line[i]));
        } else if (o.mode == KEEP_INDEX) {
            int n = Math.min(4, (ix.plte.length + 15) / 16);
            r.palette = new byte[n * 32];
            lines = new int[4][16]; ids = new int[] {0, 1, 2, 3};
            for (int i = 0; i < ix.plte.length && i < n * 16; i++) {
                int m = mdWord(ix.plte[i]);
                put16(r.palette, i * 2, m);
                lines[i / 16][i % 16] = rgbOfLevels(m >> 1 & 7, m >> 5 & 7, m >> 9 & 7);
            }
        }

        int count = r.cols * r.rows;
        int base = o.existing.length / 32;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(o.existing, 0, base * 32);
        HashMap<String, Integer> seen = new HashMap<String, Integer>();
        r.words = new int[count];
        if (o.dedupe) {
            for (int t = base - 1; t >= 0; t--) seen.put(key(o.existing, t * 32), t);
        }
        r.preview = new int[W * H];
        int next = base;
        int[] px = new int[64];
        for (int n = 0; n < count; n++) {
            boolean byCol = o.columns && !o.dedupe;
            int tx = n % r.cols, ty = n / r.cols;
            if (byCol) {             // por columnas dentro de cada frame, para que cada frame quede junto
                int fr = o.frameRows > 0 ? o.frameRows : r.rows, m = n % (r.cols * fr);
                tx = m / fr; ty = n / (r.cols * fr) * fr + m % fr;
            }
            int line = 0;
            if (o.mode == KEEP_INDEX) {
                int[] votes = new int[16];
                for (int y = 0; y < 8; y++)
                    for (int x = 0; x < 8; x++) {
                        int v = raw[(ty * 8 + y) * W + tx * 8 + x];
                        if ((v & 15) != 0) votes[v >> 4]++;
                        px[y * 8 + x] = v & 15;
                    }
                for (int i = 1; i < 4; i++) if (votes[i] > votes[line]) line = i;
            } else {
                int best = 0;
                if (lines.length > 1) {      // como SonLVL: la línea con menos error total en esta baldosa
                    long min = Long.MAX_VALUE;
                    for (int l = 0; l < lines.length; l++) {
                        long tot = 0;
                        for (int y = 0; y < 8; y++)
                            for (int x = 0; x < 8; x++) {
                                int k = (ty * 8 + y) * W + tx * 8 + x;
                                if (solid[k]) tot += dist(rgb[k], lines[l][nearest(rgb[k], lines[l])]);
                            }
                        if (tot < min) { min = tot; best = l; }
                    }
                }
                for (int y = 0; y < 8; y++)
                    for (int x = 0; x < 8; x++) {
                        int k = (ty * 8 + y) * W + tx * 8 + x;
                        px[y * 8 + x] = solid[k] ? nearest(rgb[k], lines[best]) : 0;
                    }
                line = best;
            }
            for (int y = 0; y < 8; y++)
                for (int x = 0; x < 8; x++) {
                    int v = px[y * 8 + x];
                    r.preview[(ty * 8 + y) * W + tx * 8 + x] = v == 0 ? 0 : 0xFF000000 | lines[line][v];
                }
            byte[] tile = pack(px, false, false);
            if (!o.dedupe) {
                if (next < MAX_MAP_TILES) r.words[ty * r.cols + tx] = next | ids[line] << 13;
                out.write(tile, 0, 32); next++; continue;
            }
            int word = -1;
            for (int f = 0; f < 4 && word < 0; f++) {
                Integer t = seen.get(key(f == 0 ? tile : pack(px, (f & 1) != 0, (f & 2) != 0), 0));
                if (t != null) word = t | f << 11;      // bit 11 = flip X, bit 12 = flip Y
            }
            if (word < 0) {
                seen.put(key(tile, 0), next);
                out.write(tile, 0, 32);
                word = next++;
            }
            if ((word & 0x7FF) != (word & ~0x1800) || next > MAX_MAP_TILES)
                throw new Exception("salen más de " + MAX_MAP_TILES + " baldosas y un mapa no puede direccionarlas; usá una imagen más chica");
            r.words[ty * r.cols + tx] = word | ids[line] << 13;
        }
        if (next > MAX_TILES) throw new Exception("salen " + next + " baldosas y el máximo es " + MAX_TILES + "; usá una imagen más chica");
        if (!o.dedupe && next > MAX_MAP_TILES) r.words = null;     // demasiadas baldosas para direccionarlas con un mapa
        r.tiles = out.toByteArray();
        r.added = next - base;
        return r;
    }

    private static String key(byte[] b, int off) {
        char[] c = new char[32];
        for (int i = 0; i < 32; i++) c[i] = (char) (b[off + i] & 255);
        return new String(c);
    }

    private static byte[] pack(int[] px, boolean fx, boolean fy) {
        byte[] t = new byte[32];
        for (int y = 0; y < 8; y++)
            for (int x = 0; x < 8; x++) {
                int v = px[(fy ? 7 - y : y) * 8 + (fx ? 7 - x : x)];
                t[y * 4 + x / 2] |= (byte) ((x & 1) == 0 ? v << 4 : v);
            }
        return t;
    }

    private static void put16(byte[] b, int o, int v) { b[o] = (byte) (v >> 8); b[o + 1] = (byte) v; }

    /** 16 colores 0xRRGGBB (el 0 es el transparente) sacados de los píxeles opacos, ya en colores de Mega Drive. */
    static int[] makePalette(int[] rgb, boolean[] solid) {
        int[] hist = new int[512];
        for (int i = 0; i < rgb.length; i++)
            if (solid[i]) hist[level(rgb[i] >> 16 & 255) << 6 | level(rgb[i] >> 8 & 255) << 3 | level(rgb[i] & 255)]++;
        int n = 0;
        int[] col = new int[512], wt = new int[512];
        for (int i = 0; i < 512; i++)
            if (hist[i] > 0) { col[n] = rgbOfLevels(i >> 6, i >> 3 & 7, i & 7); wt[n++] = hist[i]; }
        int k = Math.min(15, n);
        int[] cen = new int[k];
        if (n <= 15) System.arraycopy(col, 0, cen, 0, n);
        else {
            int first = 0;
            for (int i = 1; i < n; i++) if (wt[i] > wt[first]) first = i;
            cen[0] = col[first];
            for (int c = 1; c < k; c++) {
                long far = -1;
                for (int i = 0; i < n; i++) {
                    int d = Integer.MAX_VALUE;
                    for (int j = 0; j < c; j++) d = Math.min(d, dist(col[i], cen[j]));
                    long score = (long) d * (long) Math.ceil(Math.sqrt(wt[i]));
                    if (score > far) { far = score; cen[c] = col[i]; }
                }
            }
            for (int it = 0; it < 24; it++) {
                long[][] sum = new long[k][4];
                for (int i = 0; i < n; i++) {
                    int b = 0;
                    for (int j = 1; j < k; j++) if (dist(col[i], cen[j]) < dist(col[i], cen[b])) b = j;
                    sum[b][0] += (long) (col[i] >> 16 & 255) * wt[i];
                    sum[b][1] += (long) (col[i] >> 8 & 255) * wt[i];
                    sum[b][2] += (long) (col[i] & 255) * wt[i];
                    sum[b][3] += wt[i];
                }
                for (int j = 0; j < k; j++)
                    if (sum[j][3] > 0)
                        cen[j] = rgbOfLevels(level((int) (sum[j][0] / sum[j][3])), level((int) (sum[j][1] / sum[j][3])), level((int) (sum[j][2] / sum[j][3])));
            }
        }
        int[] line = new int[16];
        // ordenados de oscuro a claro
        Integer[] order = new Integer[k];
        for (int i = 0; i < k; i++) order[i] = cen[i];
        Arrays.sort(order, new java.util.Comparator<Integer>() {
            public int compare(Integer a, Integer b) {
                return ((a >> 16 & 255) * 3 + (a >> 8 & 255) * 6 + (a & 255)) - ((b >> 16 & 255) * 3 + (b >> 8 & 255) * 6 + (b & 255));
            }
        });
        for (int i = 0; i < 15; i++) line[i + 1] = k == 0 ? 0 : order[Math.min(i, k - 1)];
        return line;
    }
}
