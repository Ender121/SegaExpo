package io.github.ender121.smpsplayer;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Datos de un nivel de Sonic 1 / 2 / 3&K ya descomprimidos y listos para editar (sin dependencias de Android).
 * Formatos tomados de s1disasm, s2disasm y skdisasm:
 *  - bloques 16×16: 4 palabras (arriba-izq, arriba-der, abajo-izq, abajo-der) de baldosa: prioridad 0x8000, paleta 0x6000, flip Y 0x1000, flip X 0x800, baldosa 0x7FF
 *  - chunks: S1 256×256 (16×16 palabras), S2/S3K 128×128 (8×8 palabras); palabra S2/S3K: bloque 0x3FF, flip X 0x400, flip Y 0x800, sólido 0xF000; S1: bloque 0x3FF, flip X 0x800, flip Y 0x1000, sólido 0x6000 (confirmado con el código de SonLVL)
 *  - layout: bytes con el número de chunk
 *  - objetos: 6 bytes (x, y+flips, id+bit de respawn, subtipo); anillos: 4 bytes
 */
final class LevelData {
    enum Game { S1, S2, S3K, SCD, KC, S2NA, SPIN }

    static final class Obj {
        int x, y, id, sub;
        int bit12;                // bit 0x1000 del valor Y, se conserva tal cual
        boolean xflip, yflip, respawn;
        int sub2;                                   // SCD / KC: segundo subtipo
        boolean present = true, past = true, future = true;   // SCD: zonas de tiempo en las que aparece
        Obj copy() { Obj o = new Obj(); o.x = x; o.y = y; o.id = id; o.sub = sub; o.bit12 = bit12; o.xflip = xflip; o.yflip = yflip; o.respawn = respawn;
            o.sub2 = sub2; o.present = present; o.past = past; o.future = future; return o; }
    }

    static final class Ring { int x, y; }

    Game game = Game.S2;
    /** Tope de chunks de 256 px guardados al convertir a S1/CD (el chunk «vacío» no cuenta); 0 = el del juego ($7F). */
    static int chunkLimit = 0;
    int[] blocks = new int[0];        // 4 palabras por bloque
    int[] chunks = new int[0];        // chunkSide()² palabras por chunk
    int fgW, fgH, bgW, bgH;
    int startX = -1, startY = -1;       // posición inicial (marcador en el mapa), -1 = sin definir
    int[] bounds;                        // límites de cámara {izq, der, arriba, abajo} o null
    int[] fg = new int[0], bg = new int[0];          // una celda por chunk: índice (+ flags según el juego: bit 7 de loop en S1, flips en Spinball)
    final List<Obj> objs = new ArrayList<Obj>();
    final List<Ring> rings = new ArrayList<Ring>();

    LevelData(Game g) { game = g; }

    /** Estilo Sonic 1: chunks 256x256, chunk 0 en blanco, flag de loop (S1 y Sonic CD). */
    boolean s1() { return game == Game.S1 || game == Game.SCD; }
    static boolean isS1(Game g) { return g == Game.S1 || g == Game.SCD; }
    /** Layout FG y BG en archivos separados con cabecera [ancho-1, alto-1]. */
    boolean sepLayout() { return s1() || game == Game.KC || game == Game.S2NA; }
    /** Objetos de 6 bytes con el formato de Sonic 1 (también Sonic 2 Nick Arcade): flip X 0x4000, flip Y 0x8000, id de 7 bits + bit de recordar. */
    boolean objS1Fmt() { return game == Game.S1 || game == Game.S2NA; }
    /** Objetos de 8 bytes (Sonic CD y Chaotix). */
    boolean obj8() { return game == Game.SCD || game == Game.KC; }
    /** Sin archivo de anillos propio (S1 y SCD usan objetos; KC no tiene). */
    boolean noRingFile() { return s1() || game == Game.KC; }

    static boolean objId7(Game g) { return g == Game.S1 || g == Game.SCD || g == Game.S2NA; }

    /** Sonic Spinball: un «pincel» de 4×4 baldosas (32×32 px) es un chunk de 2×2 bloques; el layout tiene 1 celda por pincel con flips propios. */
    boolean spin() { return game == Game.SPIN; }
    int chunkSide() { return s1() ? 16 : spin() ? 2 : 8; }          // en bloques de 16 px
    int chunkPx() { return chunkSide() * 16; }
    int chunkWords() { int s = chunkSide(); return s * s; }
    int numBlocks() { return blocks.length / 4; }
    int numChunks() { return chunks.length / chunkWords(); }

    /** Máscaras de flip de la palabra de bloque dentro de un chunk (S1 usa otros bits que S2/S3K). */
    int chunkFlipXMask() { return s1() ? 0x800 : spin() ? 0x1000 : 0x400; }
    int chunkFlipYMask() { return s1() ? 0x1000 : spin() ? 0x2000 : 0x800; }
    /** Bits del número de bloque en la palabra de un chunk (Spinball tiene más bloques distintos y no usa solidez ahí). */
    int blockMask() { return spin() ? 0xFFF : 0x3FF; }

    // ---------- celdas del layout ----------
    static final int SPIN_FLIPH = 0x800, SPIN_FLIPV = 0x1000, SPIN_IDX = 0x3FF;
    /** Chunks distintos que puede nombrar el layout (el 0 de S1 es «vacío» y no cuenta como chunk). */
    int maxChunks() { return s1() ? 0x7F : spin() ? 0x400 : 0x100; }
    /** Índice de chunk de una celda del layout (-1 = vacío en S1). */
    int cellChunk(int v) { return s1() ? (v & 0x7F) - 1 : spin() ? v & SPIN_IDX : v & 0xFF; }
    /** Bits extra de la celda: loop (S1) o flips (Spinball). */
    int cellFlags(int v) { return s1() ? v & 0x80 : spin() ? v & (SPIN_FLIPH | SPIN_FLIPV) : 0; }
    int cellOf(int chunk, int flags) { return (s1() ? chunk + 1 : chunk) | cellFlags(flags); }

    // ---------- palabras de 16 bits (big-endian) ----------
    static int[] words(byte[] b) {
        int[] w = new int[b.length / 2];
        for (int i = 0; i < w.length; i++) w[i] = ((b[i * 2] & 255) << 8) | (b[i * 2 + 1] & 255);
        return w;
    }

    static byte[] bytes(int[] w) {
        byte[] b = new byte[w.length * 2];
        for (int i = 0; i < w.length; i++) { b[i * 2] = (byte) (w[i] >> 8); b[i * 2 + 1] = (byte) w[i]; }
        return b;
    }

    void setBlocks(byte[] raw) { blocks = words(raw); blocks = java.util.Arrays.copyOf(blocks, blocks.length / 4 * 4); }
    void setChunks(byte[] raw) { int[] w = words(raw); chunks = java.util.Arrays.copyOf(w, w.length / chunkWords() * chunkWords()); }

    // ---------- Sonic Spinball ----------
    private static int spinFlipTile(int w, boolean x, boolean y) { return w ^ (x ? 0x800 : 0) ^ (y ? 0x1000 : 0); }

    /**
     * Pinceles de Spinball: 32 bytes cada uno = 16 palabras de baldosa (4×4, por filas). Los bloques de 2×2 baldosas se unifican
     * (sin flips: son los de las baldosas tal cual) y cada pincel pasa a ser un chunk de 2×2 bloques.
     */
    void setBrushes(byte[] raw) throws Exception {
        int n = raw.length / 32;
        int[] t = words(java.util.Arrays.copyOf(raw, n * 32));
        java.util.ArrayList<int[]> pool = new java.util.ArrayList<int[]>();
        java.util.HashMap<String, Integer> idx = new java.util.HashMap<String, Integer>();
        int[] ch = new int[n * 4];
        for (int b = 0; b < n; b++)
            for (int by = 0; by < 2; by++)
                for (int bx = 0; bx < 2; bx++) {
                    int o = b * 16 + by * 8 + bx * 2;
                    int k = intern(pool, idx, new int[] {t[o], t[o + 1], t[o + 4], t[o + 5]});
                    if (k > 0xFFF) throw new Exception("hay más de 4096 bloques de 16×16 distintos en los pinceles");
                    ch[b * 4 + by * 2 + bx] = k;
                }
        blocks = new int[pool.size() * 4];
        for (int i = 0; i < pool.size(); i++) System.arraycopy(pool.get(i), 0, blocks, i * 4, 4);
        chunks = ch;
    }

    /** Inverso de setBrushes: aplica los flips de cada bloque del chunk a sus baldosas. */
    byte[] encodeBrushes() {
        int n = numChunks();
        int[] t = new int[n * 16];
        for (int b = 0; b < n; b++)
            for (int by = 0; by < 2; by++)
                for (int bx = 0; bx < 2; bx++) {
                    int w = chunks[b * 4 + by * 2 + bx], blk = w & blockMask();
                    boolean fx = (w & chunkFlipXMask()) != 0, fy = (w & chunkFlipYMask()) != 0;
                    int[] q = new int[4];
                    for (int i = 0; i < 4; i++) {
                        int sx = (i & 1) ^ (fx ? 1 : 0), sy = (i >> 1) ^ (fy ? 1 : 0);
                        q[i] = blk < numBlocks() ? spinFlipTile(blocks[blk * 4 + sy * 2 + sx], fx, fy) : 0;
                    }
                    int o = b * 16 + by * 8 + bx * 2;
                    t[o] = q[0]; t[o + 1] = q[1]; t[o + 4] = q[2]; t[o + 5] = q[3];
                }
        return bytes(t);
    }

    /** Layout de Spinball: palabras (índice de pincel 10 bits, flip H 0x800, flip V 0x1000), sin cabecera; el ancho viene aparte. */
    static void parseLayoutSpin(byte[] f, int w, int[] wh, int[][] data) {
        int n = f.length / 2, h = Math.max(1, (n + w - 1) / w);
        wh[0] = w; wh[1] = h;
        int[] c = new int[w * h];
        for (int i = 0; i < n; i++) c[i] = (((f[i * 2] & 255) << 8) | (f[i * 2 + 1] & 255)) & (SPIN_IDX | SPIN_FLIPH | SPIN_FLIPV);
        data[0] = c;
    }

    static byte[] encodeLayoutSpin(int w, int h, int[] d) {
        byte[] o = new byte[w * h * 2];
        for (int i = 0; i < w * h && i < d.length; i++) { o[i * 2] = (byte) (d[i] >> 8); o[i * 2 + 1] = (byte) d[i]; }
        return o;
    }

    /** Ancho más probable de un layout de Spinball de n celdas: el mayor divisor «razonable» (≤256) con proporción apaisada. */
    static int guessSpinWidth(int cells) {
        int best = 1;
        for (int w = 1; w <= 256; w++) if (cells % w == 0 && cells / w <= w * 4 && cells / w >= 1) best = w;
        return best;
    }

    // ---------- layout ----------
    /** S1: [ancho-1, alto-1] + filas. Solo un plano (el FG y el BG son archivos distintos). */
    static byte[] encodeLayoutS1(int w, int h, int[] d) {
        byte[] o = new byte[2 + w * h];
        o[0] = (byte) (w - 1); o[1] = (byte) (h - 1);
        for (int i = 0; i < w * h; i++) o[2 + i] = (byte) d[i];
        return o;
    }

    /** Bytes → celdas (0..255). */
    static int[] toCells(byte[] b, int off, int n) {
        int[] r = new int[n];
        for (int i = 0; i < n && off + i < b.length; i++) r[i] = b[off + i] & 255;
        return r;
    }

    /** Celdas → bytes (se pierde todo salvo los 8 bits bajos). */
    static byte[] fromCells(int[] c, int n) {
        byte[] r = new byte[n];
        for (int i = 0; i < n && i < c.length; i++) r[i] = (byte) c[i];
        return r;
    }

    /** Chaotix: plano sin cabecera, 1 byte por chunk, filas de w bytes. */
    static void parseLayoutRaw(byte[] f, int w, int[] wh, int[][] data) {
        int h = Math.max(1, (f.length + w - 1) / w);
        wh[0] = w; wh[1] = h;
        data[0] = toCells(f, 0, w * h);
    }

    /** Ancho más probable de un plano de Chaotix a partir de su tamaño. */
    static int guessRawWidth(int len) {
        int[] c = {64, 128, 32, 16, 8, 4, 2, 256};
        for (int w : c) if (len % w == 0 && len / w <= 64) return w;
        return 64;
    }

    /** Lee un plano de S1. out[0]=ancho, out[1]=alto; datos en out2. */
    static boolean parseLayoutS1(byte[] f, int[] wh, int[][] data) {
        if (f.length < 3) return false;
        int w = (f[0] & 255) + 1, h = (f[1] & 255) + 1;
        if (f.length < 2 + w * h) return false;
        wh[0] = w; wh[1] = h;
        data[0] = toCells(f, 2, w * h);
        return true;
    }

    /** S2: 0x1000 bytes, 16 filas de 0x100: [FG 128][BG 128]. */
    boolean parseLayoutS2(byte[] f) {
        if (f.length < 0x1000) return false;
        fgW = bgW = 128; fgH = bgH = 16;
        fg = new int[128 * 16]; bg = new int[128 * 16];
        for (int y = 0; y < 16; y++) {
            System.arraycopy(toCells(f, y * 0x100, 128), 0, fg, y * 128, 128);
            System.arraycopy(toCells(f, y * 0x100 + 0x80, 128), 0, bg, y * 128, 128);
        }
        return true;
    }

    byte[] encodeLayoutS2() {
        byte[] o = new byte[0x1000];
        for (int y = 0; y < 16; y++) {
            if (y < fgH) System.arraycopy(fromCells(java.util.Arrays.copyOfRange(fg, y * fgW, y * fgW + fgW), fgW), 0, o, y * 0x100, Math.min(128, fgW));
            if (y < bgH) System.arraycopy(fromCells(java.util.Arrays.copyOfRange(bg, y * bgW, y * bgW + bgW), bgW), 0, o, y * 0x100 + 0x80, Math.min(128, bgW));
        }
        return o;
    }

    /** S3K: palabras ancho FG, ancho BG, alto FG, alto BG; 32 pares de punteros (0x8000+desplazamiento); filas de bytes. */
    boolean parseLayoutS3K(byte[] f) {
        if (f.length < 0x88) return false;
        int[] h = words(java.util.Arrays.copyOf(f, 8));
        fgW = h[0]; bgW = h[1]; fgH = h[2]; bgH = h[3];
        if (fgW <= 0 || fgH <= 0 || fgH > 32 || bgH > 32) return false;
        fg = new int[fgW * fgH]; bg = new int[bgW * bgH];
        for (int y = 0; y < fgH; y++) {
            int p = (((f[8 + y * 4] & 255) << 8) | (f[9 + y * 4] & 255)) - 0x8000;
            if (p < 0 || p + fgW > f.length) return false;
            System.arraycopy(toCells(f, p, fgW), 0, fg, y * fgW, fgW);
        }
        for (int y = 0; y < bgH; y++) {
            int p = (((f[10 + y * 4] & 255) << 8) | (f[11 + y * 4] & 255)) - 0x8000;
            if (p < 0 || p + bgW > f.length) return false;
            System.arraycopy(toCells(f, p, bgW), 0, bg, y * bgW, bgW);
        }
        return true;
    }

    byte[] encodeLayoutS3K() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] head = new byte[0x88];
        int[] hw = {fgW, bgW, fgH, bgH};
        for (int i = 0; i < 4; i++) { head[i * 2] = (byte) (hw[i] >> 8); head[i * 2 + 1] = (byte) hw[i]; }
        int pos = 0x88;
        int[] fgp = new int[32], bgp = new int[32];
        for (int y = 0; y < fgH; y++) { fgp[y] = 0x8000 + pos; pos += fgW; }
        for (int y = 0; y < bgH; y++) { bgp[y] = 0x8000 + pos; pos += bgW; }
        for (int y = 0; y < 32; y++) {
            head[8 + y * 4] = (byte) (fgp[y] >> 8); head[9 + y * 4] = (byte) fgp[y];
            head[10 + y * 4] = (byte) (bgp[y] >> 8); head[11 + y * 4] = (byte) bgp[y];
        }
        o.write(head, 0, head.length);
        byte[] fb = fromCells(fg, fgW * fgH), bb = fromCells(bg, bgW * bgH);
        o.write(fb, 0, fb.length);
        o.write(bb, 0, bb.length);
        if ((o.size() & 1) != 0) o.write(0);
        return o.toByteArray();
    }

    // ---------- objetos y anillos ----------
    void parseObjects(byte[] f) {
        objs.clear();
        int step = obj8() ? 8 : 6;
        for (int p = 0; p + step <= f.length; p += step) {
            int x = ((f[p] & 255) << 8) | (f[p + 1] & 255);
            if (x == 0xFFFF) break;
            int yw = ((f[p + 2] & 255) << 8) | (f[p + 3] & 255);
            Obj o = new Obj();
            o.x = x;
            if (game == Game.KC) {
                // Chaotix: X, Y (16 bits), 4*ID (palabra), [flags+subtipo2 (3 bits altos: sin comprobar Y, flip Y, flip X)] [subtipo]
                o.y = yw;
                o.id = (((f[p + 4] & 255) << 8) | (f[p + 5] & 255)) >> 2;
                int v = ((f[p + 6] & 255) << 8) | (f[p + 7] & 255);
                o.respawn = (v & 0x8000) != 0; o.yflip = (v & 0x4000) != 0; o.xflip = (v & 0x2000) != 0;
                o.sub = v & 0xFF; o.sub2 = (v >> 8) & 0x1F;
                objs.add(o);
                continue;
            }
            o.y = yw & 0xFFF; o.bit12 = yw & 0x1000;
            int id = f[p + 4] & 255;
            if (game == Game.SCD) {          // SCD: flip X 0x4000, flip Y 0x8000, id 7 bits + recordar; Y de 12 bits
                o.bit12 = 0;
                o.xflip = (yw & 0x4000) != 0; o.yflip = (yw & 0x8000) != 0; o.respawn = (id & 0x80) != 0; o.id = id & 0x7F;
                int t = f[p + 6] & 255;
                o.present = (t & 0x40) != 0; o.past = (t & 0x20) != 0; o.future = (t & 0x80) != 0;
                o.sub2 = f[p + 7] & 255;
            } else if (!objS1Fmt()) {    // S2 y S3K: flip X 0x2000, flip Y 0x4000, bit 15 = marca extra, id de 8 bits
                o.xflip = (yw & 0x2000) != 0; o.yflip = (yw & 0x4000) != 0; o.respawn = (yw & 0x8000) != 0; o.id = id;
            } else {                         // S1: flip X 0x4000, flip Y 0x8000, bit 7 del id = recordar estado
                o.xflip = (yw & 0x4000) != 0; o.yflip = (yw & 0x8000) != 0; o.respawn = (id & 0x80) != 0; o.id = id & 0x7F;
            }
            o.sub = f[p + 5] & 255;
            objs.add(o);
        }
    }

    byte[] encodeObjects() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        // El juego recorre los objetos en orden de X creciente: uno fuera de orden no aparece nunca.
        java.util.List<Obj> sorted = new java.util.ArrayList<Obj>(objs);
        java.util.Collections.sort(sorted, new java.util.Comparator<Obj>() { public int compare(Obj a, Obj b) { return (a.x & 0xFFFF) - (b.x & 0xFFFF); } });
        for (Obj ob : sorted) {
            if (game == Game.KC) {
                int idw = (ob.id & 0xFF) << 2;
                int v = (ob.sub & 0xFF) | ((ob.sub2 & 0x1F) << 8) | (ob.xflip ? 0x2000 : 0) | (ob.yflip ? 0x4000 : 0) | (ob.respawn ? 0x8000 : 0);
                o.write(ob.x >> 8); o.write(ob.x); o.write(ob.y >> 8); o.write(ob.y);
                o.write(idw >> 8); o.write(idw); o.write(v >> 8); o.write(v);
                continue;
            }
            int yw, idb;
            if (game == Game.SCD) {
                yw = (ob.y & 0xFFF) | (ob.xflip ? 0x4000 : 0) | (ob.yflip ? 0x8000 : 0); idb = (ob.id & 0x7F) | (ob.respawn ? 0x80 : 0);
            } else if (!objS1Fmt()) {
                yw = (ob.y & 0xFFF) | ob.bit12 | (ob.xflip ? 0x2000 : 0) | (ob.yflip ? 0x4000 : 0) | (ob.respawn ? 0x8000 : 0); idb = ob.id & 255;
            } else {
                yw = (ob.y & 0xFFF) | ob.bit12 | (ob.xflip ? 0x4000 : 0) | (ob.yflip ? 0x8000 : 0); idb = (ob.id & 0x7F) | (ob.respawn ? 0x80 : 0);
            }
            o.write(ob.x >> 8); o.write(ob.x);
            o.write(yw >> 8); o.write(yw);
            o.write(idb);
            o.write(ob.sub);
            if (game == Game.SCD) { o.write((ob.present ? 0x40 : 0) | (ob.past ? 0x20 : 0) | (ob.future ? 0x80 : 0)); o.write(ob.sub2); }
        }
        // S2 no lleva terminador en el .bin (lo añade el .asm); S1 y S3K: FFFF 0000 0000; SCD: 8 bytes FF; KC: FFFF + ceros.
        if (game == Game.SCD) { for (int i = 0; i < 8; i++) o.write(0xFF); }
        else if (game == Game.KC) { o.write(0xFF); o.write(0xFF); for (int i = 0; i < 6; i++) o.write(0); }
        else if (game != Game.S2) { o.write(0xFF); o.write(0xFF); o.write(0); o.write(0); o.write(0); o.write(0); }
        return o.toByteArray();
    }

    void parseRings(byte[] f) {
        rings.clear();
        for (int p = 0; p + 4 <= f.length; p += 4) {
            int x = ((f[p] & 255) << 8) | (f[p + 1] & 255);
            if (x == 0xFFFF) break;
            Ring r = new Ring();
            r.x = x; r.y = ((f[p + 2] & 255) << 8) | (f[p + 3] & 255);
            rings.add(r);
        }
    }

    byte[] encodeRings() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        java.util.List<Ring> sr = new java.util.ArrayList<Ring>(rings);
        java.util.Collections.sort(sr, new java.util.Comparator<Ring>() { public int compare(Ring a, Ring b) { return (a.x & 0xFFFF) - (b.x & 0xFFFF); } });
        for (Ring r : sr) { o.write(r.x >> 8); o.write(r.x); o.write(r.y >> 8); o.write(r.y); }
        o.write(0xFF); o.write(0xFF);
        if ((o.size() & 1) != 0) o.write(0);
        return o.toByteArray();
    }

    // ---------- conversión entre juegos ----------
    /** Palabra de chunk de S1/CD (256 px) → S2/S3K/KC: flips en otros bits; sólido arriba 0x2000 → 0x1000, izq/der/abajo 0x4000 → 0x2000 (primera ruta de colisión). */
    static int chunkWordS1toS2(int w) {
        return (w & 0x3FF) | ((w & 0x800) != 0 ? 0x400 : 0) | ((w & 0x1000) != 0 ? 0x800 : 0)
            | ((w & 0x2000) != 0 ? 0x1000 : 0) | ((w & 0x4000) != 0 ? 0x2000 : 0);
    }

    /** Inverso; en S2 se usa solo la primera ruta de colisión (0x1000 y 0x2000). */
    static int chunkWordS2toS1(int w) {
        return (w & 0x3FF) | ((w & 0x400) != 0 ? 0x800 : 0) | ((w & 0x800) != 0 ? 0x1000 : 0)
            | ((w & 0x1000) != 0 ? 0x2000 : 0) | ((w & 0x2000) != 0 ? 0x4000 : 0);
    }

    private static String key(int[] w) {
        char[] c = new char[w.length];
        for (int i = 0; i < w.length; i++) c[i] = (char) w[i];
        return new String(c);
    }

    private static int intern(java.util.ArrayList<int[]> pool, java.util.HashMap<String, Integer> idx, int[] w) {
        String k = key(w);
        Integer i = idx.get(k);
        if (i != null) return i;
        pool.add(w);
        idx.put(k, pool.size() - 1);
        return pool.size() - 1;
    }

    /**
     * Copia de este nivel en el formato de otro juego, sin tocar este. Lo que no tiene equivalente se anota en log.
     * Chunks: S1/CD usan 256 px y S2/S3K/KC 128 px, así que se reparten en 4 (o se juntan de 4 en 4) y el layout cambia de tamaño.
     */
    LevelData convertTo(Game t, StringBuilder log) throws Exception {
        if ((game == Game.SPIN) != (t == Game.SPIN)) throw new Exception("Sonic Spinball tiene otro tipo de nivel (pinceles de 4×4 baldosas): no se puede convertir de ni hacia otros juegos");
        LevelData o = new LevelData(t);
        o.blocks = blocks.clone();
        o.startX = startX; o.startY = startY; o.bounds = bounds;
        boolean from1 = s1(), to1 = isS1(t);
        int lostId = 0;
        for (Obj ob : objs) {
            Obj c = ob.copy();
            if (t != Game.KC) c.y &= 0xFFF;
            if (objId7(t) && c.id > 0x7F) lostId++;
            o.objs.add(c);
        }
        if (lostId > 0) log.append(lostId).append(" objetos tienen un id mayor que $7F y ").append(t == Game.SCD ? "Sonic CD" : t == Game.S2NA ? "Sonic 2 Nick Arcade" : "Sonic 1").append(" solo guarda 7 bits: cambiarán de objeto.\n");
        if (!o.noRingFile()) for (Ring r : rings) { Ring c = new Ring(); c.x = r.x; c.y = r.y; o.rings.add(c); }
        else if (!rings.isEmpty() && !noRingFile()) log.append(rings.size()).append(" anillos descartados: ").append(t == Game.KC ? "Chaotix" : t == Game.SCD ? "Sonic CD" : "Sonic 1").append(" no tiene archivo de anillos (usa objetos).\n");
        if (game == Game.KC && t != Game.KC) log.append("Los objetos de Chaotix tienen subtipo 2 y marcas propias que no se copian.\n");
        if (game == Game.SCD && t != Game.SCD) log.append("Se pierden las marcas de zona de tiempo (pasado/presente/futuro) de los objetos de Sonic CD.\n");
        if (t == Game.SCD) log.append("Los objetos aparecen en las 3 zonas de tiempo.\n");
        if (from1 != to1 || game != t) log.append("Los ids de objeto son propios de cada juego: se copian tal cual y habrá que revisarlos.\n");

        int[] ofw = {fgW}, ofh = {fgH};
        int[] nfg = fg, nbg = bg;
        int nfw = fgW, nfh = fgH, nbw = bgW, nbh = bgH;
        if (from1 == to1) {
            o.chunks = chunks.clone();
        } else {
            java.util.ArrayList<int[]> pool = new java.util.ArrayList<int[]>();
            java.util.HashMap<String, Integer> idx = new java.util.HashMap<String, Integer>();
            int cw = chunkWords();
            intern(pool, idx, new int[to1 ? 256 : 64]);          // el chunk 0 queda en blanco
            int n = numChunks();
            if (from1) {                                           // 256 px → cuatro de 128 px
                int[][] pl = {fg, bg}; int[][] dim = {{fgW, fgH}, {bgW, bgH}};
                int[][] outp = new int[2][]; int[][] od = new int[2][2];
                for (int p = 0; p < 2; p++) {
                    int w = dim[p][0], h = dim[p][1];
                    outp[p] = new int[w * 2 * h * 2]; od[p][0] = w * 2; od[p][1] = h * 2;
                    for (int y = 0; y < h && pl[p].length >= w * h; y++)
                        for (int x = 0; x < w; x++) {
                            int id = (pl[p][y * w + x] & 0x7F) - 1;           // el valor k del layout es el chunk k-1 (0 = vacío)
                            for (int q = 0; q < 4; q++) {
                                int dx = q & 1, dy = q >> 1;
                                int[] c = new int[64];
                                if (id >= 0 && id < n) for (int by = 0; by < 8; by++) for (int bx = 0; bx < 8; bx++)
                                    c[by * 8 + bx] = chunkWordS1toS2(chunks[id * cw + (dy * 8 + by) * 16 + dx * 8 + bx]);
                                int k = intern(pool, idx, c);
                                if (k > 255) throw new Exception("salen más de 256 chunks de 128 px y el layout solo puede nombrar 256");
                                outp[p][(2 * y + dy) * w * 2 + 2 * x + dx] = k;
                            }
                        }
                }
                nfg = outp[0]; nfw = od[0][0]; nfh = od[0][1]; nbg = outp[1]; nbw = od[1][0]; nbh = od[1][1];
                if (n > 0) log.append("Cada chunk de 256 px se reparte en 4 de 128 px (los repetidos se juntan): el layout pasa a tener el doble de ancho y de alto.\n");
                log.append("Se pierde la marca de loop (bit 7) del layout de ").append(game == Game.SCD ? "Sonic CD" : "Sonic 1").append(".\n");
            } else {                                               // 128 px → de 4 en 4 a 256 px, según cómo están colocados en el layout
                int[][] pl = {fg, bg}; int[][] dim = {{fgW, fgH}, {bgW, bgH}};
                int limit = 0x80;                                  // S1/CD: ids 0..$7F (el 0 es el chunk en blanco)
                if (chunkLimit > 0 && chunkLimit + 1 < limit) limit = chunkLimit + 1;   // tope propio (p. ej. por la RAM de chunks del hack): chunks guardados en el archivo; el vacío (pool 0) no se guarda
                // El 2×2 puede empezar en cualquier chunk: se prueban las 4 alineaciones del FG y del BG y se elige la que
                // da menos chunks de 256 px distintos (el FG se desplaza 128 px, y con él objetos, anillos, inicio y límites).
                int bestF = 0, bestB = 0, bestN = Integer.MAX_VALUE;
                for (int fo = 0; fo < 4 && n > 0; fo++) for (int bo = 0; bo < 4; bo++) {
                    java.util.ArrayList<int[]> tp = new java.util.ArrayList<int[]>();
                    java.util.HashMap<String, Integer> ti = new java.util.HashMap<String, Integer>();
                    intern(tp, ti, new int[256]);
                    merge4(fg, fgW, fgH, fo & 1, fo >> 1, n, tp, ti, null);
                    merge4(bg, bgW, bgH, bo & 1, bo >> 1, n, tp, ti, null);
                    if (tp.size() < bestN) { bestN = tp.size(); bestF = fo; bestB = bo; }
                }
                int[][] ids = new int[2][]; int[][] od = new int[2][2];
                ids[0] = merge4(fg, fgW, fgH, bestF & 1, bestF >> 1, n, pool, idx, od[0]);
                ids[1] = merge4(bg, bgW, bgH, bestB & 1, bestB >> 1, n, pool, idx, od[1]);
                if (bestF != 0) {
                    int sx = (bestF & 1) * 128, sy = (bestF >> 1) * 128;
                    for (Obj c : o.objs) { c.x += sx; c.y += sy; }
                    for (Ring r : o.rings) { r.x += sx; r.y += sy; }
                    if (o.startX >= 0) { o.startX += sx; o.startY += sy; }
                    if (bounds != null) o.bounds = new int[] {bounds[0] + sx, bounds[1] + sx, bounds[2] + sy, bounds[3] + sy};
                    log.append("Los chunks se agruparon desplazando el layout ").append(sx).append(" px a la derecha y ").append(sy).append(" px hacia abajo (así salen menos chunks de 256 px); objetos, anillos, inicio y límites se movieron igual.\n");
                }
                if (pool.size() > limit) {                         // no entran: se funden de a pares los más parecidos y menos usados
                    final int P = pool.size();
                    long[] wt = new long[P];                       // peso = usos (el FG pesa 3 veces más que el BG)
                    for (int v : ids[0]) wt[v] += 3;
                    for (int v : ids[1]) wt[v] += 1;
                    int[] parent = new int[P];
                    boolean[] alive = new boolean[P];
                    for (int i = 0; i < P; i++) { parent[i] = i; alive[i] = true; }
                    int[] near = new int[P]; int[] nd = new int[P];
                    for (int i = 1; i < P; i++) nearest(pool, alive, i, near, nd);
                    int count = P, replaced = 0;
                    long lost = 0;
                    while (count > limit) {
                        int a = -1; long bc = Long.MAX_VALUE;
                        for (int i = 1; i < P; i++) if (alive[i]) {
                            long c = wt[i] * nd[i];
                            if (c < bc || c == bc && wt[i] < wt[a]) { bc = c; a = i; }
                        }
                        int b2 = near[a];
                        alive[a] = false; parent[a] = b2; wt[b2] += wt[a]; count--; replaced++;
                        if (nd[a] > 0) lost += wt[a];
                        for (int i = 1; i < P; i++) if (alive[i] && near[i] == a) nearest(pool, alive, i, near, nd);
                    }
                    int[] map = new int[P]; int[] newIdx = new int[P];
                    java.util.ArrayList<int[]> np = new java.util.ArrayList<int[]>();
                    for (int i = 0; i < P; i++) if (alive[i]) { newIdx[i] = np.size(); np.add(pool.get(i)); }
                    for (int i = 0; i < P; i++) { int r = i; while (!alive[r]) r = parent[r]; map[i] = newIdx[r]; }
                    pool.clear(); pool.addAll(np);
                    for (int[] pl2 : ids) for (int i = 0; i < pl2.length; i++) pl2[i] = map[pl2[i]];
                    log.append("ATENCIÓN: ").append(replaced).append(" chunks de 256 px no entraban (")
                        .append(chunkLimit > 0 && chunkLimit < 0x7F ? "tope elegido" : t == Game.SCD ? "Sonic CD" : "Sonic 1").append(": ").append(limit - 1).append(" chunks guardados): se fundieron de a pares los más parecidos, empezando por los menos usados y dando prioridad al plano FG; revisá las zonas con detalle raro.\n");
                }
                int[][] outp = ids;
                nfg = outp[0]; nfw = od[0][0]; nfh = od[0][1]; nbg = outp[1]; nbw = od[1][0]; nbh = od[1][1];
                if (n > 0) log.append("Los chunks de 128 px se juntan de 4 en 4 (2×2 en el layout) en chunks de 256 px y los repetidos se unifican; el layout pasa a la mitad de ancho y de alto (redondeado hacia arriba).\n");
                log.append("Solo se usa la primera ruta de colisión de los chunks.\n");
            }
            // En S1/CD el valor k del layout es el chunk k-1 (el 0 es «vacío» y no ocupa lugar en el archivo): el chunk en blanco del pool no se guarda.
            int first = to1 ? 1 : 0, cwOut = to1 ? 256 : 64;
            int[] flat = new int[(pool.size() - first) * cwOut];
            for (int i = first; i < pool.size(); i++) System.arraycopy(pool.get(i), 0, flat, (i - first) * cwOut, cwOut);
            o.chunks = n > 0 ? flat : new int[0];
        }
        // límites del layout de cada formato
        int maxW = t == Game.S2 || t == Game.S2NA ? 128 : 256, maxH = t == Game.S2 || t == Game.S2NA ? 16 : t == Game.S3K ? 32 : 256;
        if (t == Game.KC) { maxW = 256; maxH = 256; }
        o.fgW = Math.min(nfw, maxW); o.fgH = Math.min(nfh, maxH);
        o.bgW = Math.min(nbw, maxW); o.bgH = Math.min(nbh, maxH);
        o.fg = crop(nfg, nfw, nfh, o.fgW, o.fgH); o.bg = crop(nbg, nbw, nbh, o.bgW, o.bgH);
        if (o.fgW < nfw || o.fgH < nfh || o.bgW < nbw || o.bgH < nbh)
            log.append("El layout no cabe en el formato de destino (máximo ").append(maxW).append("×").append(maxH).append(" chunks) y se recortó.\n");
        return o;
    }

    /**
     * Junta de 4 en 4 (2×2) los chunks de 128 px de un plano, empezando ox/oy celdas antes del origen (esas celdas cuentan como en blanco).
     * Devuelve el id (índice en pool) de cada chunk de 256 px y deja el tamaño nuevo en dims (si no es null).
     */
    private int[] merge4(int[] pl, int w, int h, int ox, int oy, int n, java.util.ArrayList<int[]> pool, java.util.HashMap<String, Integer> idx, int[] dims) {
        int nw = (w + ox + 1) / 2, nh = (h + oy + 1) / 2, cw = chunkWords();
        if (dims != null) { dims[0] = nw; dims[1] = nh; }
        int[] out = new int[nw * nh];
        if (n == 0 || pl.length < w * h) return out;
        for (int y = 0; y < nh; y++)
            for (int x = 0; x < nw; x++) {
                int[] c = new int[256];
                for (int q = 0; q < 4; q++) {
                    int sx = 2 * x + (q & 1) - ox, sy = 2 * y + (q >> 1) - oy, dx = q & 1, dy = q >> 1;
                    if (sx < 0 || sy < 0 || sx >= w || sy >= h) continue;
                    int id = pl[sy * w + sx] & 255;
                    if (id >= n) continue;
                    for (int by = 0; by < 8; by++) for (int bx = 0; bx < 8; bx++)
                        c[(dy * 8 + by) * 16 + dx * 8 + bx] = chunkWordS2toS1(chunks[id * cw + by * 8 + bx]);
                }
                out[y * nw + x] = intern(pool, idx, c);
            }
        return out;
    }

    /** Chunk vivo más parecido a pool[i] (4 por bloque distinto, 1 por solo flips distintos); el 0 (en blanco) también cuenta. */
    private static void nearest(java.util.ArrayList<int[]> pool, boolean[] alive, int i, int[] near, int[] nd) {
        int[] a = pool.get(i); int best = 0, bd = Integer.MAX_VALUE;
        for (int j = 0; j < pool.size(); j++) {
            if (j == i || !alive[j]) continue;
            int[] b = pool.get(j); int d = 0;
            for (int k = 0; k < 256 && d < bd; k++) if (a[k] != b[k]) d += (a[k] & 0x3FF) != (b[k] & 0x3FF) ? 4 : 1;
            if (d < bd) { bd = d; best = j; }
        }
        near[i] = best; nd[i] = bd;
    }

    private static int[] crop(int[] d, int w, int h, int nw, int nh) {
        int[] r = new int[nw * nh];
        if (d.length < w * h) return r;
        for (int y = 0; y < nh; y++) System.arraycopy(d, y * w, r, y * nw, nw);
        return r;
    }
}
