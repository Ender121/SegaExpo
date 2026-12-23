package io.github.ender121.smpsplayer;

/** Dibuja baldosas, bloques de 16×16 y chunks de un nivel en píxeles ARGB. Sin dependencias de Android. */
final class LevelRenderer {
    final LevelData lv;
    byte[] tiles = new byte[0];                       // VRAM: baldosas de 32 bytes, 4 bits por píxel
    final int[][] pal = new int[4][16];               // 4 líneas de paleta, 0xRRGGBB

    LevelRenderer(LevelData lv) {
        this.lv = lv;
        for (int l = 0; l < 4; l++)
            for (int i = 0; i < 16; i++) { int g = i * 17; pal[l][i] = (g << 16) | (g << 8) | g; }
    }

    static int cram(int w) {
        int r = ((w >> 1) & 7) * 255 / 7, g = ((w >> 5) & 7) * 255 / 7, b = ((w >> 9) & 7) * 255 / 7;
        return (r << 16) | (g << 8) | b;
    }

    /** Carga líneas de paleta de un archivo CRAM (32 bytes por línea) a partir de la línea 'first'. */
    void loadPalette(byte[] f, int first) {
        for (int k = 0; k < f.length / 32 && first + k < 4; k++)
            for (int i = 0; i < 16; i++) pal[first + k][i] = cram(((f[k * 32 + i * 2] & 255) << 8) | (f[k * 32 + i * 2 + 1] & 255));
    }

    int numTiles() { return tiles.length / 32; }

    /** Baldosa de 8×8 con la palabra de nombre (flips, paleta, índice) en out[oy*stride+ox]. */
    void drawTile(int word, int[] out, int stride, int ox, int oy, boolean flipX, boolean flipY) {
        int t = word & 0x7FF;
        boolean fx = ((word & 0x800) != 0) ^ flipX, fy = ((word & 0x1000) != 0) ^ flipY;
        int[] pl = pal[(word >> 13) & 3];
        boolean have = t < numTiles();
        for (int y = 0; y < 8; y++)
            for (int x = 0; x < 8; x++) {
                int sx = fx ? 7 - x : x, sy = fy ? 7 - y : y;
                int c;
                if (!have) c = ((x ^ y) & 1) == 0 ? 0xFFFF00FF : 0xFF400040;
                else {
                    int b = tiles[t * 32 + sy * 4 + sx / 2] & 255;
                    int i = (sx & 1) == 0 ? b >> 4 : b & 15;
                    c = i == 0 ? 0 : pl[i] | 0xFF000000;      // índice 0 = transparente
                }
                out[(oy + y) * stride + ox + x] = c;
            }
    }

    /** Bloque de 16×16 (2×2 baldosas) con flips propios (los del chunk). */
    void drawBlock(int block, int[] out, int stride, int ox, int oy, boolean flipX, boolean flipY) {
        if (block < 0 || block >= lv.numBlocks()) {
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) out[(oy + y) * stride + ox + x] = ((x ^ y) & 4) == 0 ? 0xFF300000 : 0xFF600000;
            return;
        }
        for (int q = 0; q < 4; q++) {
            int qx = q & 1, qy = q >> 1;
            int dx = flipX ? 1 - qx : qx, dy = flipY ? 1 - qy : qy;
            drawTile(lv.blocks[block * 4 + q], out, stride, ox + dx * 8, oy + dy * 8, flipX, flipY);
        }
    }

    /** Chunk completo; devuelve chunkPx()² píxeles ARGB. */
    int[] drawChunk(int chunk) {
        int side = lv.chunkSide(), px = side * 16;
        int[] out = new int[px * px];
        if (chunk < 0 || chunk >= lv.numChunks()) {
            for (int i = 0; i < out.length; i++) out[i] = 0xFF202020;
            return out;
        }
        for (int by = 0; by < side; by++)
            for (int bx = 0; bx < side; bx++) {
                int w = lv.chunks[chunk * side * side + by * side + bx];
                drawBlock(w & lv.blockMask(), out, px, bx * 16, by * 16, (w & lv.chunkFlipXMask()) != 0, (w & lv.chunkFlipYMask()) != 0);
            }
        return out;
    }
}
