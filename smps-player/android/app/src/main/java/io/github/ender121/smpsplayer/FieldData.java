package io.github.ender121.smpsplayer;

import java.util.ArrayList;
import java.util.Arrays;

/**
 * Un "field" (mundo visto desde arriba) de w×h celdas de 8 px. Sin clases de Android.
 * Archivos: "NOMBRE art.unc", "NOMBRE map.bin", "NOMBRE pal.bin" (líneas 2 y 3),
 * "NOMBRE mask.bin" (0 piso, 1 pared, 2 agua, 3-10 salidas 1-8), "NOMBRE height.bin" (píxeles que sube),
 * "NOMBRE start.bin" (x, y en palabras: centro de Sonic),
 * "NOMBRE blocks.bin" (bloques de 16×16 de la lista: 4 palabras cada uno),
 * "NOMBRE anim.bin" (cantidad; por animación: velocidad, cuadros, 4 baldosas y 128 bytes por cuadro),
 * "NOMBRE cycle.bin" (cantidad; por ciclo: velocidad, línea, primer color, cantidad de colores;
 * el bit 15 de la velocidad invierte el sentido),
 * "NOMBRE size.bin" (ancho y alto en celdas; sin él, 64×64),
 * "NOMBRE exits.bin" (8 palabras: zona*256 + acto de cada salida),
 * "NOMBRE pack.bin": lo único del mapa que lee el juego. Palabras: ancho, alto, x, y del inicio,
 * 8 salidas, cantidad de bloques; luego 16 bytes por bloque (4 palabras, 4 bytes de colisión,
 * 4 de altura) y el mapa en bloques de 16×16 (una palabra: número de bloque).
 */
final class FieldData {
    static final int FEET = 19, TILE_BASE = 0x100;
    static final int REVERSE = 0x8000;                        // en la velocidad de un ciclo
    byte[] palRaw = new byte[64];                             // pal.bin; no se modifica en el lugar
    static final int MAX_CELLS = 256, MAX_PACK = 100000;     // lo que entra libre en la ROM
    static final int EXITS = 8, EXIT = 3;                    // máscara 3..10 = salida 1..8
    int w = 64, h = 64;                                      // celdas
    final int[] exits = new int[EXITS];                      // zona*256 + acto
    static final int MAX_TILES = 0x400;        // de VRAM $100 al plano B en $A000
    static final int MAX_ANIMS = 8, MAX_FRAMES = 8, MAX_CYCLES = 8;   // lo que reserva el juego en RAM
    ArrayList<int[]> blocks = new ArrayList<int[]>();
    ArrayList<Anim> anims = new ArrayList<Anim>();
    ArrayList<int[]> cycles = new ArrayList<int[]>();      // velocidad, línea, primero, cantidad

    /** Un bloque animado: 4 baldosas propias cuyo dibujo se reemplaza cada "speed" cuadros de video. */
    static final class Anim {
        int speed = 16;
        int[] tile = new int[4];
        ArrayList<byte[]> frames = new ArrayList<byte[]>();   // 128 bytes; no se modifican en el lugar
        Anim copy() {
            Anim a = new Anim();
            a.speed = speed; a.tile = tile.clone(); a.frames.addAll(frames);
            return a;
        }
    }
    byte[] art = new byte[0];
    int[] map = new int[64 * 64];
    final int[] pal = new int[64];             // ARGB; las líneas 0 y 1 son de Sonic y no se usan
    byte[] mask = new byte[64 * 64], height = new byte[64 * 64];
    int startX = 128, startY = 250;
    private final ArrayList<Object[]> undo = new ArrayList<Object[]>();

    static int argb(int v) {
        return 0xFF000000 | ((((v >> 1) & 7) * 255 / 7) << 16) | ((((v >> 5) & 7) * 255 / 7) << 8) | (((v >> 9) & 7) * 255 / 7);
    }

    static int word(byte[] b, int i) { return ((b[i] & 255) << 8) | (b[i + 1] & 255); }

    void setPal(byte[] b) {
        palRaw = Arrays.copyOf(b, 64);
        for (int i = 0; i < 32 && i * 2 + 1 < b.length; i++) pal[32 + i] = argb(word(b, i * 2));
    }

    /** Intercambia dos colores de la línea 2 o 3 (cambia el dibujo y el orden en que rotan). */
    void swapColors(int line, int a, int b) {
        byte[] o = palRaw.clone();
        int x = ((line - 2) * 16 + a) * 2, y = ((line - 2) * 16 + b) * 2;
        o[x] = palRaw[y]; o[x + 1] = palRaw[y + 1];
        o[y] = palRaw[x]; o[y + 1] = palRaw[x + 1];
        setPal(o);
    }

    void setMap(byte[] b) {
        for (int i = 0; i < w * h; i++) map[i] = i * 2 + 1 < b.length ? word(b, i * 2) : 0;
    }

    byte[] mapBytes() {
        byte[] b = new byte[w * h * 2];
        for (int i = 0; i < w * h; i++) { b[i * 2] = (byte) (map[i] >> 8); b[i * 2 + 1] = (byte) map[i]; }
        return b;
    }

    void setStart(byte[] b) { if (b.length >= 4) { startX = word(b, 0); startY = word(b, 2); } }

    byte[] startBytes() { return new byte[] { (byte) (startX >> 8), (byte) startX, (byte) (startY >> 8), (byte) startY }; }

    /** Pone los pies de Sonic en el píxel (x, y) del mapa. */
    void startAtFeet(int x, int y) {
        startX = Math.max(0, Math.min(w * 8 - 1, x));
        startY = Math.max(0, Math.min(h * 8 - 1, y - FEET));
    }

    /** Color 0-15 del píxel (x, y) de una palabra de mapa, ya con los volteos. */
    int pixel(int w, int x, int y) {
        int t = (w & 0x7FF) - TILE_BASE;
        int sx = (w & 0x800) != 0 ? 7 - x : x, at = t * 32 + ((w & 0x1000) != 0 ? 7 - y : y) * 4 + sx / 2;
        if (t < 0 || at >= art.length) return 0;
        int v = art[at] & 255;
        return (sx & 1) == 0 ? v >> 4 : v & 15;
    }

    int color(int line, int index) { return index == 0 ? 0xFF000000 : pal[line * 16 + index]; }

    // ---------------------------------------------------------------- bloques
    private int find(int[] b) {
        for (int i = 0; i < blocks.size(); i++) if (Arrays.equals(blocks.get(i), b)) return i;
        return -1;
    }

    /** Agrega a la lista el bloque si no está; devuelve su posición. */
    int addBlock(int[] b) {
        int i = find(b);
        if (i >= 0) return i;
        blocks.add(b.clone());
        return blocks.size() - 1;
    }

    /** Lista = los guardados en blocks.bin más todos los que usa el mapa. */
    void loadBlocks(byte[] saved) {
        blocks.clear();
        if (saved != null)
            for (int i = 0; i + 7 < saved.length; i += 8)
                addBlock(new int[] { word(saved, i), word(saved, i + 2), word(saved, i + 4), word(saved, i + 6) });
        java.util.HashSet<Long> seen = new java.util.HashSet<Long>();
        for (int y = 0; y < h; y += 2)
            for (int x = 0; x < w; x += 2) {
                int[] b = pick(x, y);
                if (seen.add((long) b[0] << 48 | (long) b[1] << 32 | (long) b[2] << 16 | b[3])) addBlock(b);
            }
    }

    byte[] blockBytes() {
        byte[] o = new byte[blocks.size() * 8];
        for (int i = 0; i < blocks.size(); i++)
            for (int k = 0; k < 4; k++) {
                o[i * 8 + k * 2] = (byte) (blocks.get(i)[k] >> 8);
                o[i * 8 + k * 2 + 1] = (byte) blocks.get(i)[k];
            }
        return o;
    }

    /** 256 píxeles del bloque y la línea de paleta de cada una de sus 4 baldosas. */
    void decode(int[] b, byte[] px, int[] line) {
        for (int k = 0; k < 4; k++) {
            line[k] = (b[k] >> 13) & 3;
            if (line[k] < 2) line[k] = 2;
            for (int y = 0; y < 8; y++)
                for (int x = 0; x < 8; x++) px[(k / 2 * 8 + y) * 16 + k % 2 * 8 + x] = (byte) pixel(b[k], x, y);
        }
    }

    /** Número de baldosa (con bits de volteo) que dibuja t, agregándola al arte si hace falta; -1 si no entra. */
    private int tile(byte[] t) {
        int n = art.length / 32;
        for (int i = 0; i < n; i++)
            for (int flip = 0; flip < 4 && !animated(TILE_BASE + i); flip++) {
                int w = (TILE_BASE + i) | flip << 11;
                boolean same = true;
                for (int p = 0; p < 64 && same; p++) {
                    int v = t[p / 2] & 255;
                    same = pixel(w, p % 8, p / 8) == ((p & 1) == 0 ? v >> 4 : v & 15);
                }
                if (same) return w;
            }
        if (n >= MAX_TILES) return -1;
        art = Arrays.copyOf(art, n * 32 + 32);
        System.arraycopy(t, 0, art, n * 32, 32);
        return TILE_BASE + n;
    }

    /** Convierte píxeles en un bloque (4 palabras). old aporta el bit de prioridad. null si no quedan baldosas. */
    int[] encode(byte[] px, int[] line, int[] old) {
        int[] b = new int[4];
        if (art.length / 32 + 4 > MAX_TILES) compact();   // antes de codificar: renumera baldosas
        byte[] before = art;
        for (int k = 0; k < 4; k++) {
            byte[] t = new byte[32];
            for (int y = 0; y < 8; y++)
                for (int x = 0; x < 8; x++) {
                    int c = px[(k / 2 * 8 + y) * 16 + k % 2 * 8 + x] & 15;
                    t[y * 4 + x / 2] |= (byte) ((x & 1) == 0 ? c << 4 : c);
                }
            int w = tile(t);
            if (w < 0) { art = before; return null; }
            b[k] = (old[k] & 0x8000) | line[k] << 13 | w;
        }
        return b;
    }

    /** Quita las baldosas que ya no usa ni el mapa ni la lista (solo cuando el arte está lleno). */
    void compact() {
        int n = art.length / 32;
        boolean[] used = new boolean[n];
        ArrayList<int[]> all = new ArrayList<int[]>(blocks);
        all.add(map);
        for (int[] a : all) for (int w : a) { int t = (w & 0x7FF) - TILE_BASE; if (t >= 0 && t < n) used[t] = true; }
        for (Anim a : anims) for (int t : a.tile) if (t - TILE_BASE < n) used[t - TILE_BASE] = true;
        int[] to = new int[n];
        int m = 0;
        for (int i = 0; i < n; i++) if (used[i]) to[i] = m++;
        if (m == n) return;
        byte[] o = new byte[m * 32];
        for (int i = 0; i < n; i++) if (used[i]) System.arraycopy(art, i * 32, o, to[i] * 32, 32);
        art = o;
        for (int[] a : all)
            for (int i = 0; i < a.length; i++) {
                int t = (a[i] & 0x7FF) - TILE_BASE;
                if (t >= 0 && t < n) a[i] = (a[i] & ~0x7FF) | (TILE_BASE + to[t]);
            }
        for (Anim a : anims) for (int i = 0; i < 4; i++) a.tile[i] = TILE_BASE + to[a.tile[i] - TILE_BASE];
        undo.clear();                          // las instantáneas usan la numeración vieja
    }

    /** Cambia el bloque número i por b, en la lista y (si se pide) en todo el mapa. */
    void replaceBlock(int i, int[] b, boolean inMap) {
        int[] old = blocks.get(i).clone();
        if (inMap)
            for (int y = 0; y < h; y += 2)
                for (int x = 0; x < w; x += 2) if (is(x, y, old)) stamp(x, y, b);
        blocks.set(i, b.clone());
    }

    // ---------------------------------------------------------------- animaciones
    private boolean animated(int t) {
        for (Anim a : anims) for (int x : a.tile) if (x == t) return true;
        return false;
    }

    Anim animOf(int[] b) {
        for (Anim a : anims) {
            int k = 0;
            while (k < 4 && (b[k] & 0x7FF) == a.tile[k]) k++;
            if (k == 4) return a;
        }
        return null;
    }

    /**
     * Convierte el bloque número i en animado: le da 4 baldosas propias (para no animar otras
     * partes del mapa que compartían dibujo) y cambia el bloque en todo el mapa. null si no entra.
     */
    Anim animate(int i) {
        int[] old = blocks.get(i).clone();
        Anim a = animOf(old);
        if (a != null) return a;
        if (anims.size() >= MAX_ANIMS) return null;
        if (art.length / 32 + 4 > MAX_TILES) compact();
        old = blocks.get(i).clone();                   // compact() pudo renumerar
        int n = art.length / 32;
        if (n + 4 > MAX_TILES) return null;
        byte[] px = new byte[256];
        decode(old, px, new int[4]);
        byte[] frame = tiles(px), grown = Arrays.copyOf(art, n * 32 + 128);
        System.arraycopy(frame, 0, grown, n * 32, 128);
        art = grown;
        a = new Anim();
        a.frames.add(frame);
        int[] b = new int[4];
        for (int k = 0; k < 4; k++) { a.tile[k] = TILE_BASE + n + k; b[k] = (old[k] & 0xE000) | a.tile[k]; }
        replaceBlock(i, b, true);
        anims.add(a);
        return a;
    }

    /** 256 píxeles -> las 4 baldosas seguidas (128 bytes). */
    static byte[] tiles(byte[] px) {
        byte[] t = new byte[128];
        for (int k = 0; k < 4; k++)
            for (int y = 0; y < 8; y++)
                for (int x = 0; x < 8; x++) {
                    int c = px[(k / 2 * 8 + y) * 16 + k % 2 * 8 + x] & 15;
                    t[k * 32 + y * 4 + x / 2] |= (byte) ((x & 1) == 0 ? c << 4 : c);
                }
        return t;
    }

    static byte[] framePixels(byte[] frame) {
        byte[] px = new byte[256];
        for (int k = 0; k < 4; k++)
            for (int y = 0; y < 8; y++)
                for (int x = 0; x < 8; x++) {
                    int v = frame[k * 32 + y * 4 + x / 2] & 255;
                    px[(k / 2 * 8 + y) * 16 + k % 2 * 8 + x] = (byte) ((x & 1) == 0 ? v >> 4 : v & 15);
                }
        return px;
    }

    /** Copia del arte con el cuadro dado puesto en las baldosas de la animación. */
    static byte[] withFrame(byte[] base, Anim a, int f) {
        byte[] o = base.clone();
        for (int k = 0; k < 4; k++) System.arraycopy(a.frames.get(f), k * 32, o, (a.tile[k] - TILE_BASE) * 32, 32);
        return o;
    }

    void setFrame(Anim a, int f, byte[] px) {
        a.frames.set(f, tiles(px));
        if (f == 0) art = withFrame(art, a, 0);
    }

    private static void put(java.io.ByteArrayOutputStream o, int w) { o.write(w >> 8); o.write(w); }

    byte[] animBytes() {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        put(o, anims.size());
        for (Anim a : anims) {
            put(o, a.speed); put(o, a.frames.size());
            for (int t : a.tile) put(o, t);
            for (byte[] f : a.frames) o.write(f, 0, 128);
        }
        return o.toByteArray();
    }

    void loadAnims(byte[] b) {
        anims.clear();
        if (b == null || b.length < 2) return;
        int at = 2;
        for (int n = word(b, 0); n > 0 && at + 12 <= b.length; n--) {
            Anim a = new Anim();
            a.speed = word(b, at);
            int frames = word(b, at + 2);
            boolean ok = true;
            for (int k = 0; k < 4; k++) {
                a.tile[k] = word(b, at + 4 + k * 2);
                ok &= a.tile[k] >= TILE_BASE && (a.tile[k] - TILE_BASE) * 32 + 32 <= art.length;
            }
            at += 12;
            for (int f = 0; f < frames && at + 128 <= b.length; f++, at += 128) a.frames.add(Arrays.copyOfRange(b, at, at + 128));
            if (ok && !a.frames.isEmpty()) anims.add(a);
        }
    }

    byte[] cycleBytes() {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        put(o, cycles.size());
        for (int[] c : cycles) for (int v : c) put(o, v);
        return o.toByteArray();
    }

    void loadCycles(byte[] b) {
        cycles.clear();
        if (b == null || b.length < 2) return;
        for (int i = 0, at = 2; i < word(b, 0) && at + 8 <= b.length; i++, at += 8)
            cycles.add(new int[] { (word(b, at) & ~REVERSE) == 0 ? word(b, at) | 1 : word(b, at), word(b, at + 2), word(b, at + 4), word(b, at + 6) });
    }

    /** Paleta tal como la deja el juego después de t cuadros de video. */
    int[] palAt(long t) {
        int[] o = pal.clone();
        for (int[] c : cycles) {
            int base = c[1] * 16 + c[2], n = c[3];
            if (n < 2 || base < 0 || base + n > 64) continue;
            int step = (int) (t / Math.max(1, c[0] & ~REVERSE) % n);
            if ((c[0] & REVERSE) != 0) step = (n - step) % n;
            int[] from = Arrays.copyOfRange(o, base, base + n);
            for (int k = 0; k < n; k++) o[base + k] = from[(k - step + n) % n];
        }
        return o;
    }

    // ---------------------------------------------------------------- tamaño y archivo del juego
    private static int side(int v) { return Math.max(64, Math.min(MAX_CELLS, v)) & ~1; }

    /** Fija el tamaño antes de cargar los archivos. */
    void setSize(byte[] b) {
        if (b != null && b.length >= 4) { w = side(word(b, 0)); h = side(word(b, 2)); }
        else { w = 64; h = 64; }
        map = new int[w * h];
        mask = new byte[w * h];
        height = new byte[w * h];
    }

    byte[] sizeBytes() { return new byte[] { (byte) (w >> 8), (byte) w, (byte) (h >> 8), (byte) h }; }

    byte[] exitBytes() {
        byte[] o = new byte[EXITS * 2];
        for (int i = 0; i < EXITS; i++) { o[i * 2] = (byte) (exits[i] >> 8); o[i * 2 + 1] = (byte) exits[i]; }
        return o;
    }

    void loadExits(byte[] b) {
        for (int i = 0; i < EXITS; i++) exits[i] = b != null && i * 2 + 1 < b.length ? word(b, i * 2) : 0;
    }

    /** Agranda o recorta conservando la esquina superior izquierda; lo nuevo es pared vacía. */
    boolean resize(int nw, int nh) {
        nw = side(nw); nh = side(nh);
        int[] empty = encode(new byte[256], new int[] { 2, 2, 2, 2 }, new int[4]);
        if (empty == null) return false;
        addBlock(empty);
        int[] m = new int[nw * nh];
        byte[] k = new byte[nw * nh], z = new byte[nw * nh];
        for (int y = 0; y < nh; y++)
            for (int x = 0; x < nw; x++) {
                boolean old = x < w && y < h;
                m[y * nw + x] = old ? map[y * w + x] : empty[(y & 1) * 2 + (x & 1)];
                k[y * nw + x] = old ? mask[y * w + x] : 1;
                z[y * nw + x] = old ? height[y * w + x] : 0;
            }
        w = nw; h = nh; map = m; mask = k; height = z;
        startX = Math.min(startX, w * 8 - 1);
        startY = Math.min(startY, h * 8 - 1);
        return true;
    }

    /** El archivo que lee el juego: cada bloque de 16×16 distinto (dibujo + colisión) una sola vez. */
    byte[] pack() {
        java.util.HashMap<String, Integer> seen = new java.util.HashMap<String, Integer>();
        java.io.ByteArrayOutputStream defs = new java.io.ByteArrayOutputStream(), grid = new java.io.ByteArrayOutputStream();
        char[] key = new char[12];
        for (int y = 0; y < h; y += 2)
            for (int x = 0; x < w; x += 2) {
                for (int q = 0; q < 4; q++) {
                    int at = (y + q / 2) * w + x + q % 2;
                    key[q] = (char) map[at];
                    key[4 + q] = (char) (mask[at] & 255);
                    key[8 + q] = (char) (height[at] & 255);
                }
                String k = new String(key);
                Integer n = seen.get(k);
                if (n == null) {
                    n = seen.size();
                    seen.put(k, n);
                    for (int q = 0; q < 4; q++) put(defs, key[q]);
                    for (int q = 4; q < 12; q++) defs.write(key[q]);
                }
                put(grid, n);
            }
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        put(o, w); put(o, h); put(o, startX); put(o, startY);
        for (int e : exits) put(o, e);
        put(o, seen.size());
        o.write(defs.toByteArray(), 0, defs.size());
        o.write(grid.toByteArray(), 0, grid.size());
        return o.toByteArray();
    }

    /** Cuántas veces está puesto el bloque número i en el mapa. */
    int uses(int i) {
        int n = 0;
        for (int y = 0; y < h; y += 2)
            for (int x = 0; x < w; x += 2) if (is(x, y, blocks.get(i))) n++;
        return n;
    }

    /**
     * Borra el bloque número i de la lista. Donde estaba puesto queda un bloque vacío (se ve el
     * color de fondo). false si no se puede: es el propio vacío en uso, o no entra la baldosa.
     */
    boolean removeBlock(int i) {
        if (uses(i) > 0) {
            int[] empty = encode(new byte[256], new int[] { 2, 2, 2, 2 }, blocks.get(i));
            if (empty == null || Arrays.equals(empty, blocks.get(i))) return false;
            replaceBlock(i, empty, true);          // la posición i pasa a ser el vacío...
            int[] b = blocks.remove(i);            // ...que queda en la lista una sola vez
            addBlock(b);
        } else blocks.remove(i);
        for (int a = anims.size() - 1; a >= 0; a--) {      // animaciones que ya no usa nadie
            Anim an = anims.get(a);
            boolean used = false;
            for (int[] b : blocks) used |= animOf(b) == an;
            if (!used) anims.remove(a);
        }
        return true;
    }

    /** Dibuja la celda (cx, cy) en px, a partir de "at" y con "stride" píxeles por renglón. */
    void drawCell(int[] px, int at, int stride, int cx, int cy) {
        int v = map[cy * w + cx], line = (v >> 13) & 3;
        for (int y = 0; y < 8; y++)
            for (int x = 0; x < 8; x++) px[at + y * stride + x] = color(line, pixel(v, x, y));
    }

    void push() {
        ArrayList<int[]> list = new ArrayList<int[]>();
        for (int[] b : blocks) list.add(b.clone());
        ArrayList<Anim> an = new ArrayList<Anim>();
        for (Anim a : anims) an.add(a.copy());
        ArrayList<int[]> cy = new ArrayList<int[]>();
        for (int[] c : cycles) cy.add(c.clone());
        undo.add(new Object[] { mask.clone(), height.clone(), map.clone(), new int[] { startX, startY, w, h }, art, list, an, cy, exits.clone(), palRaw });   // art no se modifica en el lugar
        if (undo.size() > 20) undo.remove(0);
    }

    boolean undo() {
        if (undo.isEmpty()) return false;
        Object[] u = undo.remove(undo.size() - 1);
        mask = (byte[]) u[0];
        height = (byte[]) u[1];
        map = (int[]) u[2];
        w = ((int[]) u[3])[2];
        h = ((int[]) u[3])[3];
        System.arraycopy((int[]) u[8], 0, exits, 0, EXITS);
        setPal((byte[]) u[9]);
        startX = ((int[]) u[3])[0];
        startY = ((int[]) u[3])[1];
        art = (byte[]) u[4];
        @SuppressWarnings("unchecked") ArrayList<int[]> list = (ArrayList<int[]>) u[5];
        blocks = list;
        @SuppressWarnings("unchecked") ArrayList<Anim> an = (ArrayList<Anim>) u[6];
        anims = an;
        @SuppressWarnings("unchecked") ArrayList<int[]> cy = (ArrayList<int[]>) u[7];
        cycles = cy;
        return true;
    }

    /** Pincel cuadrado de s celdas centrado en (cx, cy). */
    void paint(byte[] layer, int cx, int cy, int s, int value) {
        for (int y = cy - s / 2; y < cy - s / 2 + s; y++)
            for (int x = cx - s / 2; x < cx - s / 2 + s; x++)
                if (x >= 0 && y >= 0 && x < w && y < h) layer[y * w + x] = (byte) value;
    }

    /** Sello: bloque de 16×16 px (2×2 celdas). */
    int[] pick(int cx, int cy) {
        cx &= ~1; cy &= ~1;
        return new int[] { map[cy * w + cx], map[cy * w + cx + 1], map[(cy + 1) * w + cx], map[(cy + 1) * w + cx + 1] };
    }

    private boolean is(int x, int y, int[] b) {
        int a = y * w + x;
        return map[a] == b[0] && map[a + 1] == b[1] && map[a + w] == b[2] && map[a + w + 1] == b[3];
    }

    void stamp(int cx, int cy, int[] b) {
        cx &= ~1; cy &= ~1;
        map[cy * w + cx] = b[0]; map[cy * w + cx + 1] = b[1];
        map[(cy + 1) * w + cx] = b[2]; map[(cy + 1) * w + cx + 1] = b[3];
    }

    /** Promedio 3×3 de las alturas: convierte los escalones en rampas cortas. */
    void smooth() {
        byte[] o = height.clone();
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int s = 0;
                for (int j = -1; j <= 1; j++)
                    for (int i = -1; i <= 1; i++)
                        s += o[Math.max(0, Math.min(h - 1, y + j)) * w + Math.max(0, Math.min(w - 1, x + i))] & 255;
                height[y * w + x] = (byte) ((s + 4) / 9);
            }
    }
}
