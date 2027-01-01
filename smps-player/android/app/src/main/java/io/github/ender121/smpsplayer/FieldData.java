package io.github.ender121.smpsplayer;

import java.util.ArrayList;
import java.util.Arrays;

/**
 * Un "field" (mundo visto desde arriba) de 64×64 celdas de 8 px. Sin clases de Android.
 * Archivos: "NOMBRE art.unc", "NOMBRE map.bin", "NOMBRE pal.bin" (líneas 2 y 3),
 * "NOMBRE mask.bin" (0 piso, 1 pared, 2 agua, 3 salida), "NOMBRE height.bin" (píxeles que sube),
 * "NOMBRE start.bin" (x, y en palabras: centro de Sonic).
 */
final class FieldData {
    static final int N = 64, SIZE = N * 8, FEET = 19, TILE_BASE = 0x100;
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

    /** Dibuja la celda (cx, cy) en px (SIZE × SIZE). */
    void drawCell(int[] px, int cx, int cy) {
        int w = map[cy * N + cx], t = (w & 0x7FF) - TILE_BASE, line = (w >> 13) & 3;
        for (int y = 0; y < 8; y++)
            for (int x = 0; x < 8; x++) {
                int c = 0;
                int at = t * 32 + ((w & 0x1000) != 0 ? 7 - y : y) * 4, sx = (w & 0x800) != 0 ? 7 - x : x;
                if (t >= 0 && at + 3 < art.length) { int v = art[at + sx / 2] & 255; c = (sx & 1) == 0 ? v >> 4 : v & 15; }
                px[(cy * 8 + y) * SIZE + cx * 8 + x] = c == 0 ? 0xFF000000 : pal[line * 16 + c];
            }
    }

    void push() {
        undo.add(new Object[] { mask.clone(), height.clone(), map.clone(), new int[] { startX, startY } });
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
