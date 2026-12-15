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
    enum Game { S1, S2, S3K, SCD, KC }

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
    int[] blocks = new int[0];        // 4 palabras por bloque
    int[] chunks = new int[0];        // chunkSide()² palabras por chunk
    int fgW, fgH, bgW, bgH;
    int startX = -1, startY = -1;       // posición inicial (marcador en el mapa), -1 = sin definir
    int[] bounds;                        // límites de cámara {izq, der, arriba, abajo} o null
    byte[] fg = new byte[0], bg = new byte[0];
    final List<Obj> objs = new ArrayList<Obj>();
    final List<Ring> rings = new ArrayList<Ring>();

    LevelData(Game g) { game = g; }

    /** Estilo Sonic 1: chunks 256x256, chunk 0 en blanco, flag de loop (S1 y Sonic CD). */
    boolean s1() { return game == Game.S1 || game == Game.SCD; }
    static boolean isS1(Game g) { return g == Game.S1 || g == Game.SCD; }
    /** Layout FG y BG en archivos separados con cabecera [ancho-1, alto-1]. */
    boolean sepLayout() { return s1() || game == Game.KC; }
    /** Objetos de 8 bytes (Sonic CD y Chaotix). */
    boolean obj8() { return game == Game.SCD || game == Game.KC; }
    /** Sin archivo de anillos propio (S1 y SCD usan objetos; KC no tiene). */
    boolean noRingFile() { return s1() || game == Game.KC; }

    int chunkSide() { return s1() ? 16 : 8; }          // en bloques de 16 px
    int chunkPx() { return chunkSide() * 16; }
    int chunkWords() { int s = chunkSide(); return s * s; }
    int numBlocks() { return blocks.length / 4; }
    int numChunks() { return chunks.length / chunkWords(); }

    /** Máscaras de flip de la palabra de bloque dentro de un chunk (S1 usa otros bits que S2/S3K). */
    int chunkFlipXMask() { return s1() ? 0x800 : 0x400; }
    int chunkFlipYMask() { return s1() ? 0x1000 : 0x800; }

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

    // ---------- layout ----------
    /** S1: [ancho-1, alto-1] + filas. Solo un plano (el FG y el BG son archivos distintos). */
    static byte[] encodeLayoutS1(int w, int h, byte[] d) {
        byte[] o = new byte[2 + w * h];
        o[0] = (byte) (w - 1); o[1] = (byte) (h - 1);
        System.arraycopy(d, 0, o, 2, w * h);
        return o;
    }

    /** Chaotix: plano sin cabecera, 1 byte por chunk, filas de w bytes. */
    static void parseLayoutRaw(byte[] f, int w, int[] wh, byte[][] data) {
        int h = Math.max(1, (f.length + w - 1) / w);
        wh[0] = w; wh[1] = h;
        data[0] = java.util.Arrays.copyOf(f, w * h);
    }

    /** Ancho más probable de un plano de Chaotix a partir de su tamaño. */
    static int guessRawWidth(int len) {
        int[] c = {64, 128, 32, 16, 8, 4, 2, 256};
        for (int w : c) if (len % w == 0 && len / w <= 64) return w;
        return 64;
    }

    /** Lee un plano de S1. out[0]=ancho, out[1]=alto; datos en out2. */
    static boolean parseLayoutS1(byte[] f, int[] wh, byte[][] data) {
        if (f.length < 3) return false;
        int w = (f[0] & 255) + 1, h = (f[1] & 255) + 1;
        if (f.length < 2 + w * h) return false;
        wh[0] = w; wh[1] = h;
        data[0] = java.util.Arrays.copyOfRange(f, 2, 2 + w * h);
        return true;
    }

    /** S2: 0x1000 bytes, 16 filas de 0x100: [FG 128][BG 128]. */
    boolean parseLayoutS2(byte[] f) {
        if (f.length < 0x1000) return false;
        fgW = bgW = 128; fgH = bgH = 16;
        fg = new byte[128 * 16]; bg = new byte[128 * 16];
        for (int y = 0; y < 16; y++) {
            System.arraycopy(f, y * 0x100, fg, y * 128, 128);
            System.arraycopy(f, y * 0x100 + 0x80, bg, y * 128, 128);
        }
        return true;
    }

    byte[] encodeLayoutS2() {
        byte[] o = new byte[0x1000];
        for (int y = 0; y < 16; y++) {
            if (y < fgH) System.arraycopy(fg, y * fgW, o, y * 0x100, Math.min(128, fgW));
            if (y < bgH) System.arraycopy(bg, y * bgW, o, y * 0x100 + 0x80, Math.min(128, bgW));
        }
        return o;
    }

    /** S3K: palabras ancho FG, ancho BG, alto FG, alto BG; 32 pares de punteros (0x8000+desplazamiento); filas de bytes. */
    boolean parseLayoutS3K(byte[] f) {
        if (f.length < 0x88) return false;
        int[] h = words(java.util.Arrays.copyOf(f, 8));
        fgW = h[0]; bgW = h[1]; fgH = h[2]; bgH = h[3];
        if (fgW <= 0 || fgH <= 0 || fgH > 32 || bgH > 32) return false;
        fg = new byte[fgW * fgH]; bg = new byte[bgW * bgH];
        for (int y = 0; y < fgH; y++) {
            int p = (((f[8 + y * 4] & 255) << 8) | (f[9 + y * 4] & 255)) - 0x8000;
            if (p < 0 || p + fgW > f.length) return false;
            System.arraycopy(f, p, fg, y * fgW, fgW);
        }
        for (int y = 0; y < bgH; y++) {
            int p = (((f[10 + y * 4] & 255) << 8) | (f[11 + y * 4] & 255)) - 0x8000;
            if (p < 0 || p + bgW > f.length) return false;
            System.arraycopy(f, p, bg, y * bgW, bgW);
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
        o.write(fg, 0, fgW * fgH);
        o.write(bg, 0, bgW * bgH);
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
            } else if (game != Game.S1) {    // S2 y S3K: flip X 0x2000, flip Y 0x4000, bit 15 = marca extra, id de 8 bits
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
            } else if (game != Game.S1) {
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
}
