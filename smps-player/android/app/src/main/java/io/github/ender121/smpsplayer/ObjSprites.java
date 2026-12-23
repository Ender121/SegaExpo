package io.github.ender121.smpsplayer;

import android.graphics.Bitmap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Gráficos de objetos: por cada ID se define arte (en la ROM) + mapeo (en la ROM) y se dibuja el cuadro en el mapa. */
final class ObjSprites {
    static final String[] MAPFMT = {"Sonic 1 (piezas de 5 bytes)", "Sonic 2 (piezas de 8 bytes)", "Sonic 3&K / CD (piezas de 6 bytes)"};

    static final class Def {
        int id, artOff, artFmt, firstTile, mapOff, frame, mapFmt, pal = -1;
        byte[] art;     // arte ya descomprimido (4bpp)
        Bitmap bmp; int ox, oy;
        String key() { return String.format("%X|%X|%d|%X|%X|%d|%d|%d", id, artOff, artFmt, firstTile, mapOff, frame, mapFmt, pal); }
    }

    final Map<Integer, Def> defs = new HashMap<Integer, Def>();
    /** Imágenes ya hechas (importadas de SonED2): se usan si el objeto no tiene gráfico definido desde la ROM. */
    final Map<Integer, Def> imgs = new HashMap<Integer, Def>();
    private int palSig = 0;

    static Def parse(String s) {
        try {
            String[] p = s.split("\\|");
            Def d = new Def();
            d.id = Integer.parseInt(p[0], 16); d.artOff = Integer.parseInt(p[1], 16); d.artFmt = Integer.parseInt(p[2]);
            d.firstTile = Integer.parseInt(p[3], 16); d.mapOff = Integer.parseInt(p[4], 16); d.frame = Integer.parseInt(p[5]);
            d.mapFmt = Integer.parseInt(p[6]); d.pal = Integer.parseInt(p[7]);
            return d;
        } catch (RuntimeException e) { return null; }
    }

    String serialize() {
        StringBuilder sb = new StringBuilder();
        List<Integer> ids = new ArrayList<Integer>(defs.keySet());
        java.util.Collections.sort(ids);
        for (int i : ids) sb.append(defs.get(i).key()).append('\n');
        return sb.toString();
    }

    void load(String text) {
        defs.clear();
        if (text == null) return;
        for (String l : text.split("\n")) { Def d = l.isEmpty() ? null : parse(l); if (d != null) defs.put(d.id, d); }
    }

    /** Decodifica el arte en la ROM; false si no se pudo. */
    static boolean prepare(Def d, byte[] rom) {
        if (d.artOff < 0 || d.artOff >= rom.length) return false;
        byte[] part = Arrays.copyOfRange(rom, d.artOff, Math.min(rom.length, d.artOff + 0x20000));
        GfxCodec.R r = GfxCodec.open(part, null, d.artFmt);
        if (r.fmt != d.artFmt && d.artFmt != GfxCodec.RAW) return false;
        d.art = d.artFmt == GfxCodec.RAW ? Arrays.copyOf(part, Math.min(part.length, 0x8000)) : r.data;
        d.bmp = null;
        return true;
    }

    private static int s8(byte b) { return b; }
    private static int u16(byte[] r, int o) { return o + 1 < r.length && o >= 0 ? ((r[o] & 255) << 8) | (r[o + 1] & 255) : 0; }
    private static int s16(byte[] r, int o) { return (short) u16(r, o); }

    /** Dibuja el cuadro con la paleta del editor (líneas 0-3). */
    static boolean render(Def d, byte[] rom, int[][] pal) {
        if (d.art == null) return false;
        int tbl = d.mapOff;
        if (tbl < 0 || tbl + 2 * (d.frame + 1) > rom.length) return false;
        int fo = tbl + (u16(rom, tbl + d.frame * 2));
        int n, sz, pos;
        if (d.mapFmt == 0) { n = fo < rom.length ? rom[fo] & 255 : 0; pos = fo + 1; sz = 5; }
        else { n = u16(rom, fo); pos = fo + 2; sz = d.mapFmt == 1 ? 8 : 6; }
        if (n <= 0 || n > 64 || pos + n * sz > rom.length) return false;
        int minX = 1 << 20, minY = 1 << 20, maxX = -(1 << 20), maxY = -(1 << 20);
        int[][] pc = new int[n][];
        for (int i = 0; i < n; i++) {
            int o = pos + i * sz;
            int y = s8(rom[o]), size = rom[o + 1] & 255, tw = u16(rom, o + 2);
            int x = d.mapFmt == 0 ? s8(rom[o + 4]) : s16(rom, d.mapFmt == 1 ? o + 6 : o + 4);
            int w = ((size >> 2) & 3) + 1, h = (size & 3) + 1;
            pc[i] = new int[] {x, y, w, h, tw};
            minX = Math.min(minX, x); minY = Math.min(minY, y); maxX = Math.max(maxX, x + w * 8); maxY = Math.max(maxY, y + h * 8);
        }
        int W = maxX - minX, H = maxY - minY;
        if (W <= 0 || H <= 0 || W > 256 || H > 256) return false;
        int[] px = new int[W * H];
        for (int i = n - 1; i >= 0; i--) {         // la primera pieza queda por encima
            int[] p = pc[i];
            int tw = p[4], fx = tw & 0x800, fy = tw & 0x1000;
            int line = d.pal >= 0 ? d.pal & 3 : (tw >> 13) & 3;
            int base = (tw & 0x7FF) - d.firstTile;
            for (int cx = 0; cx < p[2]; cx++) for (int cy = 0; cy < p[3]; cy++) {
                int t = base + cx * p[3] + cy;
                int dx = p[0] - minX + (fx != 0 ? p[2] - 1 - cx : cx) * 8, dy = p[1] - minY + (fy != 0 ? p[3] - 1 - cy : cy) * 8;
                if (t < 0 || (t + 1) * 32 > d.art.length) continue;
                for (int yy = 0; yy < 8; yy++) for (int xx = 0; xx < 8; xx++) {
                    int sx = fx != 0 ? 7 - xx : xx, sy = fy != 0 ? 7 - yy : yy;
                    int b = d.art[t * 32 + sy * 4 + sx / 2] & 255, c = (sx & 1) == 0 ? b >> 4 : b & 15;
                    if (c != 0) px[(dy + yy) * W + dx + xx] = pal[line][c] | 0xFF000000;
                }
            }
        }
        d.bmp = Bitmap.createBitmap(px, W, H, Bitmap.Config.ARGB_8888);
        d.ox = minX; d.oy = minY;
        return true;
    }

    /** Devuelve el gráfico ya dibujado del objeto (o null si no tiene definición / falla). */
    Def get(int id, byte[] rom, int[][] pal) {
        Def d = defs.get(id);
        if (d == null || rom == null) return imgs.get(id);
        int sig = 0;
        for (int[] l : pal) for (int c : l) sig = sig * 31 + c;
        if (sig != palSig) { palSig = sig; for (Def e : defs.values()) e.bmp = null; }
        if (d.bmp == null) {
            if (d.art == null && !prepare(d, rom)) return imgs.get(id);
            if (!render(d, rom, pal)) return imgs.get(id);
        }
        return d;
    }

    /** Sustituye las imágenes importadas (null o vacío = quitarlas). */
    void setImages(Map<Integer, SonEd.Img> m) {
        imgs.clear();
        if (m == null) return;
        for (SonEd.Img i : m.values()) {
            Def d = new Def(); d.id = i.id; d.ox = i.ox; d.oy = i.oy;
            d.bmp = Bitmap.createBitmap(i.px, i.w, i.h, Bitmap.Config.ARGB_8888);
            imgs.put(i.id, d);
        }
    }
}
