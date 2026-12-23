package io.github.ender121.smpsplayer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Busca dentro de una ROM bloques comprimidos (Nemesis, Kosinski, KosinskiM) para ROMs sin disassembly publicado. */
final class RomScan {
    private RomScan() {}

    static final class Hit {
        int off, fmt, comp, size;
        /** Pista de qué puede ser, según el tamaño descomprimido. */
        String hint() {
            if (fmt == GfxCodec.NEM) return "baldosas (" + size / 32 + ")";
            StringBuilder b = new StringBuilder();
            if (size % 32 == 0) b.append("baldosas ").append(size / 32).append(" · ");
            if (size % 8 == 0 && size <= 0x2000 * 8) b.append("bloques ").append(size / 8).append(" · ");
            if (size % 128 == 0) b.append("chunks 128: ").append(size / 128).append(" · ");
            if (size % 512 == 0) b.append("chunks 256: ").append(size / 512).append(" · ");
            if (b.length() > 3) b.setLength(b.length() - 3);
            return b.toString();
        }
    }

    interface Progress { void update(int percent); boolean cancelled(); }

    static final int F_NEM = 1, F_KOS = 2, F_KOSM = 4;

    /** Escanea desplazamientos pares. min = tamaño mínimo descomprimido (evita ruido). */
    static List<Hit> scan(byte[] rom, int formats, int minSize, Progress pr) {
        List<Hit> hits = new ArrayList<Hit>();
        int n = rom.length;
        byte[] padded = java.util.Arrays.copyOf(rom, n + 8);
        int[] used = new int[1];
        int lastPct = -1;
        for (int off = 0; off + 8 < n; off += 2) {
            if ((off & 0xFFFF) == 0) {
                int pct = (int) ((long) off * 100 / n);
                if (pct != lastPct && pr != null) { pr.update(pct); lastPct = pct; if (pr.cancelled()) break; }
            }
            if ((formats & F_NEM) != 0) {
                int head = ((rom[off] & 255) << 8) | (rom[off + 1] & 255);
                int tiles = head & 0x7FFF;
                if (tiles >= Math.max(1, minSize / 32) && tiles <= 0x800) {
                    Nemesis.Block b = Nemesis.decode(rom, off);
                    if (b != null && b.data.length == tiles * 32 && b.consumed >= 8 && !flat(b.data)) {
                        Hit h = new Hit(); h.off = off; h.fmt = GfxCodec.NEM; h.comp = b.consumed; h.size = b.data.length;
                        hits.add(h);
                    }
                }
            }
            if ((formats & F_KOS) != 0) {
                int sz = Kosinski.probe(padded, off, n, 0x10000, 0x10000, used);
                if (sz >= minSize && used[0] >= 8 && sz <= used[0] * 40) {
                    Hit h = new Hit(); h.off = off; h.fmt = GfxCodec.KOS; h.comp = used[0]; h.size = sz;
                    hits.add(h);
                }
            }
            if ((formats & F_KOSM) != 0 && off + 4 < n) {
                int sz = ((rom[off] & 255) << 8) | (rom[off + 1] & 255);
                int first = Math.min(sz, 0x1000);
                if (sz >= minSize && sz <= 0xFFFF && sz % 2 == 0 && Kosinski.probe(padded, off + 2, n, first, 0x2000, used) == first) {
                    Kosinski.Block b = Kosinski.decodeModuled(rom, off);
                    if (b != null && b.data.length == sz && b.consumed >= 8) {
                        Hit h = new Hit(); h.off = off; h.fmt = GfxCodec.KOSM; h.comp = b.consumed; h.size = sz;
                        hits.add(h);
                    }
                }
            }
        }
        return resolve(hits);
    }

    private static boolean flat(byte[] d) {
        int c = d[0];
        for (byte x : d) if (x != c) return false;
        return true;
    }

    /** Quita solapes: si dos bloques se pisan se queda con el que descomprime más datos. */
    private static List<Hit> resolve(List<Hit> hits) {
        List<Hit> byQuality = new ArrayList<Hit>(hits);
        Collections.sort(byQuality, new Comparator<Hit>() {
            public int compare(Hit a, Hit b) { return b.size != a.size ? b.size - a.size : a.off - b.off; }
        });
        List<Hit> keep = new ArrayList<Hit>();
        java.util.TreeMap<Integer, Hit> map = new java.util.TreeMap<Integer, Hit>();
        for (Hit h : byQuality) {
            java.util.Map.Entry<Integer, Hit> lo = map.floorEntry(h.off);
            java.util.Map.Entry<Integer, Hit> hi = map.ceilingEntry(h.off);
            boolean clash = lo != null && lo.getValue().off + lo.getValue().comp > h.off
                         || hi != null && hi.getKey() < h.off + h.comp;
            if (!clash) { map.put(h.off, h); keep.add(h); }
        }
        Collections.sort(keep, new Comparator<Hit>() { public int compare(Hit a, Hit b) { return a.off - b.off; } });
        return keep;
    }
}
