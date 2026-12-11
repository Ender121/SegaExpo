package io.github.ender121.smpsplayer;

import java.util.ArrayList;
import java.util.List;

/**
 * Busca en una ROM la tabla de paletas de Sonic 1 / 2 (PalPointers): entradas de 8 bytes
 * [puntero largo][destino en la RAM de CRAM $FB00..$FBFE][nº de palabras largas - 1].
 */
final class RomPalettes {
    static final class Pal {
        int index, table, off, dest, colors;   // dest = índice de color (0..63) donde se carga
        int line() { return dest / 16; }
        String text() {
            return String.format("#%d  $%06X → línea %d (color %d), %d colores", index, off, dest / 16, dest, colors);
        }
    }

    private static int u16(byte[] r, int o) { return ((r[o] & 255) << 8) | (r[o + 1] & 255); }
    private static int u32(byte[] r, int o) { return (u16(r, o) << 16) | u16(r, o + 2); }

    private static boolean valid(byte[] r, int o) {
        if (o < 0 || o + 8 > r.length) return false;
        int p = u32(r, o), d = u16(r, o + 4), n = u16(r, o + 6) + 1;
        if (p < 0 || (p & 1) != 0 || p + n * 4 > r.length || p < 0x100) return false;
        if (d < 0xFB00 || d > 0xFBFE || (d & 1) != 0) return false;
        return n >= 1 && n <= 32 && (d - 0xFB00) / 2 + n * 2 <= 64;
    }

    /** Devuelve las paletas de la mayor tabla encontrada (vacío si no hay). */
    static List<Pal> find(byte[] r) {
        List<Pal> best = new ArrayList<Pal>();
        for (int o = 0x100; o + 8 * 6 <= r.length; o += 2) {
            if (!valid(r, o)) continue;
            int n = 0;
            while (valid(r, o + n * 8)) n++;
            if (n >= 6 && n > best.size()) {
                best.clear();
                for (int i = 0; i < n; i++) {
                    int e = o + i * 8;
                    Pal p = new Pal();
                    p.index = i; p.table = e; p.off = u32(r, e); p.dest = (u16(r, e + 4) - 0xFB00) / 2; p.colors = (u16(r, e + 6) + 1) * 2;
                    best.add(p);
                }
            }
            o += (n > 0 ? n * 8 - 2 : 0);
        }
        return best;
    }

    /** Bytes CRAM de la paleta. */
    static byte[] data(byte[] r, Pal p) { return java.util.Arrays.copyOfRange(r, p.off, p.off + p.colors * 2); }
}
