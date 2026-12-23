package io.github.ender121.smpsplayer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/** Ediciones de baldosas de la sesión (sobreviven mientras se use la misma ROM) y su traslado a la ROM. */
final class SpriteSession {
    static byte[] rom;                       // ROM cargada (original)
    static long crc;
    static final Map<Integer, byte[]> orig = new LinkedHashMap<Integer, byte[]>();
    static final Map<Integer, byte[]> cur = new LinkedHashMap<Integer, byte[]>();

    private SpriteSession() {}

    /** Registra la ROM cargada; si es otra distinta se descartan las ediciones. */
    static void setRom(byte[] data) {
        CRC32 c = new CRC32();
        c.update(data, 0, data.length);
        if (c.getValue() != crc || rom == null || rom.length != data.length) { orig.clear(); cur.clear(); }
        crc = c.getValue();
        rom = data;
    }

    /** Vuelve a aplicar las ediciones al núcleo (tras abrir la misma ROM otra vez). */
    static void reapply() {
        for (Map.Entry<Integer, byte[]> e : cur.entrySet()) Native.picoTilePatch(e.getKey(), e.getValue());
    }

    static void edit(int tile, byte[] now, byte[] newData) {
        if (!orig.containsKey(tile)) orig.put(tile, now.clone());
        cur.put(tile, newData.clone());
        Native.picoTilePatch(tile, newData);
    }

    static void revert(int tile) {
        Native.picoTileUnpatch(tile);
        byte[] o = orig.remove(tile);
        cur.remove(tile);
        if (o != null) Native.picoTilePatch(tile, o);   // devuelve el dibujo original (el juego lo reescribirá si quiere)
        Native.picoTileUnpatch(tile);
    }

    private static boolean at(byte[] r, int off, byte[] t) {
        if (off < 0 || off + 32 > r.length) return false;
        for (int i = 0; i < 32; i++) if (r[off + i] != t[i]) return false;
        return true;
    }

    private static boolean zero(byte[] t) {
        for (byte b : t) if (b != 0) return false;
        return true;
    }

    /** Resultado de guardar: ROM parcheada y recuento. */
    static final class Result {
        byte[] rom; int patched, notFound, ambiguous;
        int nemTiles, nemBlocks, moved, noFit;   // arte comprimido: baldosas, bloques recomprimidos, reubicados al final, sin sitio/sin referencias
    }

    /**
     * Busca en la ROM el dibujo original de cada baldosa editada (arte sin comprimir, alineado a 2 bytes) y lo sustituye.
     * Si hay varias coincidencias se usan las baldosas vecinas de la VRAM para decidir; si sigue habiendo dudas, se omite.
     * El arte comprimido (Nemesis, Kosinski…) no se puede parchear así.
     */
    static Result patchRom() {
        Result r = new Result();
        r.rom = rom.clone();
        byte[] n = new byte[32];
        List<Integer> unresolved = new ArrayList<Integer>();
        for (Map.Entry<Integer, byte[]> e : cur.entrySet()) {
            int t = e.getKey();
            byte[] o = orig.get(t);
            if (o == null) continue;
            List<Integer> cand = new ArrayList<Integer>();
            for (int off = 0; off + 32 <= rom.length; off += 2) if (rom[off] == o[0] && at(rom, off, o)) cand.add(off);
            if (cand.size() > 1) {
                List<Integer> f = new ArrayList<Integer>();
                for (int off : cand) {
                    boolean ok = true;
                    for (int d = -1; d <= 1 && ok; d += 2) {
                        int nt = t + d;
                        if (nt < 0 || nt > 2047) continue;
                        byte[] nb = orig.get(nt);
                        if (nb == null) { Native.picoTileGet(nt, n); nb = n.clone(); }
                        if (!zero(nb) && !at(rom, off + 32 * d, nb)) ok = false;
                    }
                    if (ok) f.add(off);
                }
                if (!f.isEmpty()) cand = f;
            }
            if (cand.isEmpty()) unresolved.add(t);
            else if (cand.size() > 1) r.ambiguous++;
            else { System.arraycopy(e.getValue(), 0, r.rom, cand.get(0), 32); r.patched++; }
        }
        if (!unresolved.isEmpty()) patchNemesis(r, unresolved);
        return r;
    }

    /** Busca bloques Nemesis de la ROM que contengan las baldosas sin coincidencia directa y los recomprime con los cambios. */
    private static void patchNemesis(Result r, List<Integer> tiles) {
        final class Hit { int off; Nemesis.Block b; List<int[]> at = new ArrayList<int[]>(); }   // at = {tile, posición en bytes}
        List<Hit> hits = new ArrayList<Hit>();
        Map<Integer, Integer> count = new LinkedHashMap<Integer, Integer>();
        for (int t : tiles) count.put(t, 0);
        for (int off = 0x200; off + 4 <= rom.length; off += 2) {
            Nemesis.Block b = Nemesis.decode(rom, off);
            if (b == null) continue;
            Hit h = null;
            for (int t : tiles) {
                byte[] o = orig.get(t);
                if (zero(o)) continue;
                for (int p = 0; p + 32 <= b.data.length; p += 32) {
                    boolean eq = true;
                    for (int i = 0; i < 32 && eq; i++) if (b.data[p + i] != o[i]) eq = false;
                    if (!eq) continue;
                    if (h == null) { h = new Hit(); h.off = off; h.b = b; hits.add(h); }
                    h.at.add(new int[] {t, p});
                    count.put(t, count.get(t) + 1);
                }
            }
        }
        byte[] out = r.rom;
        List<byte[]> extra = new ArrayList<byte[]>();
        int end = out.length;
        for (Hit h : hits) {
            byte[] d = h.b.data.clone();
            int applied = 0;
            for (int[] a : h.at) {
                if (count.get(a[0]) != 1) continue;                   // la baldosa aparece más de una vez: ambigua
                System.arraycopy(cur.get(a[0]), 0, d, a[1], 32);
                applied++;
            }
            if (applied == 0) continue;
            byte[] best = Nemesis.reencode(rom, h.off, d), alt = Nemesis.encode(d);
            if (alt != null && (best == null || alt.length < best.length)) best = alt;
            if (best == null) { r.noFit += applied; continue; }
            if (best.length <= h.b.consumed) {                         // cabe en su sitio
                System.arraycopy(best, 0, out, h.off, best.length);
                for (int i = best.length; i < h.b.consumed; i++) out[h.off + i] = 0;
            } else {                                                  // se añade al final de la ROM y se redirigen los punteros
                int newOff = (end + 1) & ~1;
                if (newOff + best.length > 0x400000) { r.noFit += applied; continue; }
                int refs = 0;
                byte[] chk = out;
                for (int i = 0; i + 4 <= rom.length; i += 2) {
                    int v = ((chk[i] & 255) << 24) | ((chk[i + 1] & 255) << 16) | ((chk[i + 2] & 255) << 8) | (chk[i + 3] & 255);
                    if (v == h.off && !(i >= h.off && i < h.off + h.b.consumed)) refs++;
                }
                if (refs == 0) { r.noFit += applied; continue; }
                byte[] grown = java.util.Arrays.copyOf(out, newOff + best.length);
                System.arraycopy(best, 0, grown, newOff, best.length);
                for (int i = 0; i + 4 <= rom.length; i += 2) {
                    int v = ((grown[i] & 255) << 24) | ((grown[i + 1] & 255) << 16) | ((grown[i + 2] & 255) << 8) | (grown[i + 3] & 255);
                    if (v == h.off && !(i >= h.off && i < h.off + h.b.consumed)) {
                        grown[i] = (byte) (newOff >> 24); grown[i + 1] = (byte) (newOff >> 16); grown[i + 2] = (byte) (newOff >> 8); grown[i + 3] = (byte) newOff;
                    }
                }
                out = grown;
                end = out.length;
                r.moved++;
            }
            r.nemBlocks++;
            r.nemTiles += applied;
        }
        for (int t : tiles) {
            if (count.get(t) == 0) r.notFound++;
            else if (count.get(t) > 1) r.ambiguous++;
        }
        if (out.length > rom.length) {                                  // actualizar la cabecera (fin de ROM) y el checksum
            int last = out.length - 1;
            out[0x1A4] = (byte) (last >> 24); out[0x1A5] = (byte) (last >> 16); out[0x1A6] = (byte) (last >> 8); out[0x1A7] = (byte) last;
        }
        int sum = 0;
        for (int i = 0x200; i + 1 < out.length; i += 2) sum += ((out[i] & 255) << 8) | (out[i + 1] & 255);
        out[0x18E] = (byte) (sum >> 8); out[0x18F] = (byte) sum;
        r.rom = out;
    }

    static boolean same(byte[] a, byte[] b) { return Arrays.equals(a, b); }
}
