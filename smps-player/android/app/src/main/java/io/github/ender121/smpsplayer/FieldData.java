package io.github.ender121.smpsplayer;

import java.util.ArrayList;
import java.util.Arrays;

/**
 * Un "field" (mundo visto desde arriba) de 64×64 celdas de 8 px. Sin clases de Android.
 * Archivos: "NOMBRE art.unc", "NOMBRE map.bin", "NOMBRE pal.bin" (líneas 2 y 3),
 * "NOMBRE mask.bin" (0 piso, 1 pared, 2 agua, 3 salida), "NOMBRE height.bin" (píxeles que sube),
 * "NOMBRE start.bin" (x, y en palabras: centro de Sonic),
 * "NOMBRE blocks.bin" (bloques de 16×16 de la lista: 4 palabras cada uno).
 */
final class FieldData {
    static final int N = 64, SIZE = N * 8, FEET = 19, TILE_BASE = 0x100;
    static final int MAX_TILES = 0x400;        // de VRAM $100 al plano B en $A000
    ArrayList<int[]> blocks = new ArrayList<int[]>();
    byte[] art = new byte[0];
    final int[] map = new int[N * N];
    final int[] pal = new int[64];             // ARGB; las líneas 0 y 1 son de Sonic y no se usan
    byte[] mask = new byte[N * N], height = new byte[N * N];
    int startX = 128, startY = 250;
    private final ArrayList<Object[]> undo = new ArrayList<Object[]>();

    static int argb(int v) {
        return 0xFF000000 | ((((v >> 1) & 7) * 255 / 7) << 16) | ((((v >> 5) & 7) * 255 / 7) << 8) | (((v >> 9) & 7) * 255 / 7);
    }

    static int word(byte[] b, int i) { return ((b[i] & 255) << 8) | (b[i + 1] & 255); }

    void setPal(byte[] b) {
        for (int i = 0; i < 32 && i * 2 + 1 < b.length; i++) pal[32 + i] = argb(word(b, i * 2));
    }

    void setMap(byte[] b) {
        for (int i = 0; i < N * N; i++) map[i] = i * 2 + 1 < b.length ? word(b, i * 2) : 0;
    }

    byte[] mapBytes() {
        byte[] b = new byte[N * N * 2];
        for (int i = 0; i < N * N; i++) { b[i * 2] = (byte) (map[i] >> 8); b[i * 2 + 1] = (byte) map[i]; }
        return b;
    }

    void setStart(byte[] b) { if (b.length >= 4) { startX = word(b, 0); startY = word(b, 2); } }

    byte[] startBytes() { return new byte[] { (byte) (startX >> 8), (byte) startX, (byte) (startY >> 8), (byte) startY }; }

    /** Pone los pies de Sonic en el píxel (x, y) del mapa. */
    void startAtFeet(int x, int y) {
        startX = Math.max(0, Math.min(SIZE - 1, x));
        startY = Math.max(0, Math.min(SIZE - 1, y - FEET));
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
        for (int y = 0; y < N; y += 2)
            for (int x = 0; x < N; x += 2) addBlock(pick(x, y));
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
            for (int flip = 0; flip < 4; flip++) {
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
        undo.clear();                          // las instantáneas usan la numeración vieja
    }

    /** Cambia el bloque número i por b, en la lista y (si se pide) en todo el mapa. */
    void replaceBlock(int i, int[] b, boolean inMap) {
        int[] old = blocks.get(i).clone();
        if (inMap)
            for (int y = 0; y < N; y += 2)
                for (int x = 0; x < N; x += 2) if (Arrays.equals(pick(x, y), old)) stamp(x, y, b);
        blocks.set(i, b.clone());
    }

    /** Dibuja la celda (cx, cy) en px (SIZE × SIZE). */
    void drawCell(int[] px, int cx, int cy) {
        int w = map[cy * N + cx], line = (w >> 13) & 3;
        for (int y = 0; y < 8; y++)
            for (int x = 0; x < 8; x++) px[(cy * 8 + y) * SIZE + cx * 8 + x] = color(line, pixel(w, x, y));
    }

    void push() {
        ArrayList<int[]> list = new ArrayList<int[]>();
        for (int[] b : blocks) list.add(b.clone());
        undo.add(new Object[] { mask.clone(), height.clone(), map.clone(), new int[] { startX, startY }, art, list });   // art no se modifica en el lugar
        if (undo.size() > 40) undo.remove(0);
    }

    boolean undo() {
        if (undo.isEmpty()) return false;
        Object[] u = undo.remove(undo.size() - 1);
        mask = (byte[]) u[0];
        height = (byte[]) u[1];
        System.arraycopy((int[]) u[2], 0, map, 0, N * N);
        startX = ((int[]) u[3])[0];
        startY = ((int[]) u[3])[1];
        art = (byte[]) u[4];
        @SuppressWarnings("unchecked") ArrayList<int[]> list = (ArrayList<int[]>) u[5];
        blocks = list;
        return true;
    }

    /** Pincel cuadrado de s celdas centrado en (cx, cy). */
    void paint(byte[] layer, int cx, int cy, int s, int value) {
        for (int y = cy - s / 2; y < cy - s / 2 + s; y++)
            for (int x = cx - s / 2; x < cx - s / 2 + s; x++)
                if (x >= 0 && y >= 0 && x < N && y < N) layer[y * N + x] = (byte) value;
    }

    /** Sello: bloque de 16×16 px (2×2 celdas). */
    int[] pick(int cx, int cy) {
        cx &= ~1; cy &= ~1;
        return new int[] { map[cy * N + cx], map[cy * N + cx + 1], map[(cy + 1) * N + cx], map[(cy + 1) * N + cx + 1] };
    }

    void stamp(int cx, int cy, int[] b) {
        cx &= ~1; cy &= ~1;
        map[cy * N + cx] = b[0]; map[cy * N + cx + 1] = b[1];
        map[(cy + 1) * N + cx] = b[2]; map[(cy + 1) * N + cx + 1] = b[3];
    }

    /** Promedio 3×3 de las alturas: convierte los escalones en rampas cortas. */
    void smooth() {
        byte[] o = Arrays.copyOf(height, N * N);
        for (int y = 0; y < N; y++)
            for (int x = 0; x < N; x++) {
                int s = 0;
                for (int j = -1; j <= 1; j++)
                    for (int i = -1; i <= 1; i++)
                        s += o[Math.max(0, Math.min(N - 1, y + j)) * N + Math.max(0, Math.min(N - 1, x + i))] & 255;
                height[y * N + x] = (byte) ((s + 4) / 9);
            }
    }
}
