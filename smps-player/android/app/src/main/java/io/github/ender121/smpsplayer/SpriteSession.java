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
            if (cand.isEmpty()) r.notFound++;
            else if (cand.size() > 1) r.ambiguous++;
            else { System.arraycopy(e.getValue(), 0, r.rom, cand.get(0), 32); r.patched++; }
        }
        return r;
    }

    static boolean same(byte[] a, byte[] b) { return Arrays.equals(a, b); }
}
