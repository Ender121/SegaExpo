package io.github.ender121.smpsplayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Detecta niveles en ROMs sin disassembly: busca tablas de punteros (longs de 32 bits, con la parte alta libre como en
 * LevelHeaders de S1) que apunten a datos comprimidos válidos (baldosas, bloques, chunks) y los agrupa por nivel.
 */
final class RomLevels {
    private RomLevels() {}

    static final class Ref { int off, fmt, size, comp; }

    static final class Level {
        int table;                       // dirección del primer puntero
        List<Ref> refs = new ArrayList<Ref>();
        Ref tiles, blocks, chunks;
        String text() {
            StringBuilder b = new StringBuilder(String.format("$%06X  ", table));
            b.append(part("baldosas", tiles)).append(" · ").append(part("bloques", blocks)).append(" · ").append(part("chunks", chunks));
            return b.toString();
        }
        private static String part(String n, Ref r) { return r == null ? n + " ?" : String.format("%s $%06X (%s)", n, r.off, GfxCodec.NAMES[r.fmt]); }
    }

    private static final Ref NONE = new Ref();

    /** Formato y tamaño de lo que hay en off, o null si no es un bloque comprimido válido. */
    static Ref classify(byte[] rom, byte[] padded, int off, Map<Integer, Ref> cache) {
        Ref c = cache.get(off);
        if (c != null) return c == NONE ? null : c;
        Ref r = null;
        int n = rom.length;
        int[] used = new int[1];
        Nemesis.Block nb = Nemesis.decode(rom, off);
        if (nb != null && nb.data.length >= 128 && !flat(nb.data)) { r = ref(off, GfxCodec.NEM, nb.data.length, nb.consumed); }
        if (r == null) {
            int sz = ((rom[off] & 255) << 8) | (rom[off + 1] & 255);
            int first = Math.min(sz, 0x1000);
            if (sz >= 128 && sz <= 0xFFFF && sz % 2 == 0 && Kosinski.probe(padded, off + 2, n, first, 0x2000, used) == first) {
                Kosinski.Block kb = Kosinski.decodeModuled(rom, off);
                if (kb != null && kb.data.length == sz) r = ref(off, GfxCodec.KOSM, sz, kb.consumed);
            }
        }
        if (r == null) {
            int sz = Kosinski.probe(padded, off, n, 0x10000, 0x10000, used);
            if (sz >= 128 && used[0] >= 8 && sz <= used[0] * 40) r = ref(off, GfxCodec.KOS, sz, used[0]);
        }
        if (r == null) {
            Enigma.Map m = null;
            try { m = Enigma.decode(rom, off, 0); } catch (RuntimeException e) { m = null; }
            if (m != null && m.words.length >= 16 && m.words.length <= 0x10000 && m.consumed >= 8) {
                boolean ok = true;
                for (int w : m.words) if ((w & 0x7FF) > 0x7FF) { ok = false; break; }
                if (ok) r = ref(off, GfxCodec.ENI, m.words.length * 2, m.consumed);
            }
        }
        cache.put(off, r == null ? NONE : r);
        return r;
    }

    private static Ref ref(int off, int fmt, int size, int comp) {
        Ref r = new Ref(); r.off = off; r.fmt = fmt; r.size = size; r.comp = comp; return r;
    }

    private static boolean flat(byte[] d) { int c = d[0]; for (byte x : d) if (x != c) return false; return true; }

    static List<Level> find(byte[] rom, RomScan.Progress pr) {
        int n = rom.length;
        byte[] padded = java.util.Arrays.copyOf(rom, n + 8);
        Map<Integer, Ref> cache = new HashMap<Integer, Ref>();
        List<Level> out = new ArrayList<Level>();
        int lastPct = -1;
        for (int a = 0; a + 12 <= n; ) {
            if ((a & 0xFFFF) < 2 && pr != null) { int pct = (int) ((long) a * 100 / n); if (pct != lastPct) { lastPct = pct; pr.update(pct); if (pr.cancelled()) break; } }
            List<Ref> run = new ArrayList<Ref>();
            int p = a;
            while (p + 4 <= n && run.size() < 8) {
                int t = (((rom[p] & 255) << 24) | ((rom[p + 1] & 255) << 16) | ((rom[p + 2] & 255) << 8) | (rom[p + 3] & 255)) & 0xFFFFFF;
                if (t < 0x200 || (t & 1) != 0 || t + 8 >= n) break;
                Ref r = classify(rom, padded, t, cache);
                if (r == null) break;
                boolean dup = false;
                for (Ref q : run) if (q.off == r.off) dup = true;
                if (dup) break;
                run.add(r);
                p += 4;
            }
            // Variante de Sonic 1 con chunks SIN comprimir (cabecera de 16 bytes: baldosas, bloques, chunks, 0, paleta…)
            if (run.size() == 2 && p + 8 <= n && (rom[p + 4] & 255) == 0 && (rom[p] & 255) == 0 && (rom[p + 5] & 255) != 0) {
                int t = (((rom[p + 1] & 255) << 16) | ((rom[p + 2] & 255) << 8) | (rom[p + 3] & 255));
                Ref bl = run.get(1);
                int nb = bl.size / 8;
                if (bl.fmt == GfxCodec.ENI && nb > 0 && t >= 0x200 && (t & 1) == 0 && t + 512 < n && classify(rom, padded, t, cache) == null) {
                    int cnt = 0;
                    while (cnt < 256 && t + (cnt + 1) * 512 <= n) {
                        boolean ok = true;
                        for (int w = 0; w < 256 && ok; w++) {
                            int v = ((rom[t + cnt * 512 + w * 2] & 255) << 8) | (rom[t + cnt * 512 + w * 2 + 1] & 255);
                            if ((v & 0x3FF) >= nb) ok = false;
                        }
                        if (!ok) break;
                        cnt++;
                    }
                    if (cnt >= 2) { Ref c = ref(t, GfxCodec.RAW, cnt * 512, cnt * 512); run.add(c); p += 4; }
                }
            }
            if (run.size() >= 3) {
                Level l = new Level(); l.table = a; l.refs = run;
                assign(l);
                if ((l.tiles != null ? 1 : 0) + (l.blocks != null ? 1 : 0) + (l.chunks != null ? 1 : 0) >= 2) out.add(l);
                a = p;
            } else a += 2;
        }
        return out;
    }

    /** Asigna roles por orden y tamaño: baldosas (múltiplo de 32), bloques (múltiplo de 8), chunks (múltiplo de 128). */
    private static void assign(Level l) {
        for (Ref r : l.refs) {
            if (l.tiles == null && r.size % 32 == 0 && r.fmt != GfxCodec.ENI) l.tiles = r;
            else if (l.blocks == null && r.size % 8 == 0 && l.tiles != null) l.blocks = r;
            else if (l.chunks == null && r.size % 128 == 0 && l.blocks != null) l.chunks = r;
        }
    }

    // ---------- layouts ----------
    static final class LayoutHit { int off, w, h; String kind; boolean compressed; int fmt, comp; }

    /** Busca layouts sin comprimir de S1 (anchura-1, altura-1 y filas) y de S3K (cabecera con punteros $8088…), y los de S2 (Kosinski de $1000 bytes). */
    static List<LayoutHit> findLayouts(byte[] rom, List<RomScan.Hit> hits) {
        List<LayoutHit> out = new ArrayList<LayoutHit>();
        int n = rom.length;
        for (int o = 0; o + 0x90 < n; o += 2) {
            // S3K: cabecera de 4 palabras y primer puntero 0x8088
            if ((rom[o + 8] & 255) == 0x80 && (rom[o + 9] & 255) == 0x88) {
                int fgW = ((rom[o] & 255) << 8) | (rom[o + 1] & 255), bgW = ((rom[o + 2] & 255) << 8) | (rom[o + 3] & 255);
                int fgH = ((rom[o + 4] & 255) << 8) | (rom[o + 5] & 255), bgH = ((rom[o + 6] & 255) << 8) | (rom[o + 7] & 255);
                if (fgW >= 8 && fgW <= 0x100 && fgH >= 2 && fgH <= 32 && bgW >= 1 && bgW <= 0x100 && bgH >= 1 && bgH <= 32) {
                    LayoutHit h = new LayoutHit(); h.off = o; h.w = fgW; h.h = fgH; h.kind = "S3K"; out.add(h); continue;
                }
            }
            // S1: [w-1][h-1] + w*h bytes; los índices de chunk son pequeños (bit 7 = loop)
            int w = (rom[o] & 255) + 1, hh = (rom[o + 1] & 255) + 1;
            if (w >= 16 && hh >= 2 && hh <= 32 && o + 2 + w * hh <= n) {
                int nz = 0; boolean ok = true; int[] seen = new int[128]; int distinct = 0;
                for (int i = 0; i < w * hh && ok; i++) {
                    int v = rom[o + 2 + i] & 0x7F;
                    if (v > 0x50) ok = false;
                    if (v != 0) nz++;
                    if (seen[v]++ == 0) distinct++;
                }
                if (ok && nz * 3 >= w * hh && distinct >= 4) {
                    LayoutHit h = new LayoutHit(); h.off = o; h.w = w; h.h = hh; h.kind = "S1"; out.add(h); o += (w * hh) & ~1;
                }
            }
        }
        for (RomScan.Hit k : hits) if (k.fmt == GfxCodec.KOS && k.size == 0x1000) {
            LayoutHit h = new LayoutHit(); h.off = k.off; h.w = 128; h.h = 16; h.kind = "S2"; h.compressed = true; h.fmt = k.fmt; h.comp = k.comp; out.add(h);
        }
        return out;
    }
}
