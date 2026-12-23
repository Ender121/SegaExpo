package io.github.ender121.smpsplayer;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/** Compresión Nemesis (la de los gráficos de Sonic 1/2/3&K): descompresor y compresor. */
final class Nemesis {
    private Nemesis() {}

    static final class Block {
        byte[] data;      // gráficos descomprimidos (baldosas de 32 bytes)
        int consumed;     // bytes que ocupa el bloque comprimido
        boolean xor;
    }

    /** Descomprime el bloque que empieza en off; null si no es un bloque Nemesis válido. */
    static Block decode(byte[] rom, int off) {
        int n = rom.length;
        if (off < 0 || off + 4 > n) return null;
        int head = ((rom[off] & 255) << 8) | (rom[off + 1] & 255);
        boolean xor = (head & 0x8000) != 0;
        int tiles = head & 0x7FFF;
        if (tiles == 0 || tiles > 0x800) return null;
        int pos = off + 2;
        // tabla: tab[len][code] = (pal << 4 | run) + 1 (0 = vacío)
        int[][] tab = new int[9][256];
        int pal = 0, entries = 0;
        while (true) {
            if (pos >= n) return null;
            int b = rom[pos++] & 255;
            if (b == 0xFF) break;
            if ((b & 0x80) != 0) { pal = b & 15; if (pos >= n) return null; b = rom[pos++] & 255; if (b == 0xFF) return null; }
            int run = ((b >> 4) & 7) + 1, len = b & 15;
            if (len < 1 || len > 8 || pos >= n) return null;
            int code = rom[pos++] & 255;
            if (code >= (1 << len) || tab[len][code] != 0) return null;
            tab[len][code] = (pal << 4 | (run - 1)) + 1;
            if (++entries > 300) return null;
        }
        byte[] out = new byte[tiles * 32];
        int rows = tiles * 8, row = 0, nib = 0, prev = 0, cur = 0;
        long bitPos = (long) pos * 8, limit = (long) n * 8;
        while (row < rows) {
            int code = 0, len = 0, p = -1, run = 0;
            while (true) {
                if (bitPos >= limit) return null;
                int bit = (rom[(int) (bitPos >> 3)] >> (7 - (bitPos & 7))) & 1;
                bitPos++;
                code = (code << 1) | bit;
                len++;
                if (len == 6 && code == 0x3F) {
                    if (bitPos + 7 > limit) return null;
                    int v = 0;
                    for (int i = 0; i < 7; i++) { v = (v << 1) | ((rom[(int) (bitPos >> 3)] >> (7 - (bitPos & 7))) & 1); bitPos++; }
                    run = (v >> 4) + 1; p = v & 15;
                    break;
                }
                if (len <= 8 && tab[len][code] != 0) { int t = tab[len][code] - 1; p = t >> 4; run = (t & 7) + 1; break; }
                if (len >= 8) return null;
            }
            for (int i = 0; i < run && row < rows; i++) {
                cur = (cur << 4) | p;
                if (++nib == 8) {
                    int val = xor ? cur ^ prev : cur;
                    prev = val;
                    int o = row * 4;
                    out[o] = (byte) (val >> 24); out[o + 1] = (byte) (val >> 16); out[o + 2] = (byte) (val >> 8); out[o + 3] = (byte) val;
                    row++; nib = 0; cur = 0;
                }
            }
        }
        Block b = new Block();
        b.data = out;
        b.xor = xor;
        b.consumed = (int) ((bitPos + 7) / 8) - off;
        return b;
    }


    /** Recomprime con la tabla de códigos del bloque original (mismo modo): el tamaño casi no cambia si se editan pocos píxeles. */
    static byte[] reencode(byte[] rom, int off, byte[] data) {
        int head = ((rom[off] & 255) << 8) | (rom[off + 1] & 255);
        boolean xor = (head & 0x8000) != 0;
        int pos = off + 2, pal = 0;
        int[][] lenOf = new int[16][9], codeOf = new int[16][9];      // [pal][run]
        while (true) {
            int b = rom[pos++] & 255;
            if (b == 0xFF) break;
            if ((b & 0x80) != 0) { pal = b & 15; b = rom[pos++] & 255; }
            int run = ((b >> 4) & 7) + 1, len = b & 15;
            lenOf[pal][run] = len;
            codeOf[pal][run] = rom[pos++] & 255;
        }
        int rows = data.length / 4;
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        int nh = (head & 0x8000) | (data.length / 32);
        bo.write(nh >> 8); bo.write(nh & 255);
        for (int i = 2 + off; i < pos; i++) bo.write(rom[i]);              // la misma tabla
        int[] nibs = new int[rows * 8];
        int prev = 0;
        for (int r = 0; r < rows; r++) {
            int v = ((data[r * 4] & 255) << 24) | ((data[r * 4 + 1] & 255) << 16) | ((data[r * 4 + 2] & 255) << 8) | (data[r * 4 + 3] & 255);
            int val = xor ? v ^ prev : v;
            prev = v;
            for (int i = 0; i < 8; i++) nibs[r * 8 + i] = (val >>> (28 - 4 * i)) & 15;
        }
        int acc = 0, nb = 0, i = 0;
        while (i < nibs.length) {
            int p = nibs[i], j = i + 1;
            while (j < nibs.length && j - i < 8 && nibs[j] == p) j++;
            int run = j - i;
            // si la tabla no tiene esa longitud, se parte en tiradas que sí tenga (o en línea)
            while (run > 0) {
                int use = run;
                while (use > 0 && lenOf[p][use] == 0) use--;
                long bits; int len;
                if (use > 0 && (lenOf[p][use] * (run / use + 1) < 13)) { bits = codeOf[p][use]; len = lenOf[p][use]; }
                else { use = run; bits = (0x3FL << 7) | ((run - 1) << 4) | p; len = 13; }
                for (int k = len - 1; k >= 0; k--) {
                    acc = (acc << 1) | (int) ((bits >> k) & 1);
                    if (++nb == 8) { bo.write(acc); acc = 0; nb = 0; }
                }
                run -= use;
            }
            i = j;
        }
        if (nb > 0) bo.write(acc << (8 - nb));
        return bo.toByteArray();
    }

    /* ---------- compresor ---------- */

    private static final class Sym { int pal, run, count, len, code; }

    private static final class Node {
        long w; Node a, b; Sym s; int order;
    }

    /** Longitudes de código por Huffman con tope: todas ≤ 6 (así el prefijo 111111 queda libre para los datos «en línea»). */
    private static boolean lengths(List<Sym> syms, long rest) {
        long floor = 1, dummy = Math.max(rest, 1);
        for (int tries = 0; tries < 64; tries++) {
            PriorityQueue<Node> q = new PriorityQueue<Node>(16, new Comparator<Node>() {
                public int compare(Node x, Node y) { return x.w != y.w ? (x.w < y.w ? -1 : 1) : x.order - y.order; }
            });
            int ord = 0;
            for (Sym s : syms) { Node nd = new Node(); nd.w = Math.max(s.count, floor); nd.s = s; nd.order = ord++; q.add(nd); }
            Node dn = new Node(); dn.w = dummy; dn.order = ord++; q.add(dn);
            while (q.size() > 1) {
                Node a = q.poll(), b = q.poll();
                Node m = new Node(); m.w = a.w + b.w; m.a = a; m.b = b; m.order = ord++;
                q.add(m);
            }
            int[] max = {0, 0};
            depth(q.peek(), 0, max, dn);
            if (max[0] <= 8 && max[1] <= 6) return true;
            floor *= 2;
            dummy = Math.max(dummy * 2, floor);
        }
        return false;
    }

    private static void depth(Node n, int d, int[] max, Node dummy) {
        if (n.a == null) {
            if (n == dummy) max[1] = d; else { n.s.len = d; if (d > max[0]) max[0] = d; }
            return;
        }
        depth(n.a, d + 1, max, dummy);
        depth(n.b, d + 1, max, dummy);
    }

    /** Intenta una tabla con los K símbolos más frecuentes; devuelve el bloque, o null si no se puede. */
    private static byte[] tryEncode(int head, int[][] runs, List<Sym> all, int k) {
        List<Sym> sel = new ArrayList<Sym>(all.subList(0, k));
        long rest = 0;
        for (int i = k; i < all.size(); i++) rest += all.get(i).count;
        for (Sym s : all) { s.len = 0; s.code = 0; }
        if (k > 0) {
            if (!lengths(sel, rest)) return null;
            // códigos canónicos: de menor a mayor longitud, sin huecos, así 111111… queda libre
            List<Sym> ord = new ArrayList<Sym>(sel);
            Collections.sort(ord, new Comparator<Sym>() {
                public int compare(Sym a, Sym b) { return a.len != b.len ? a.len - b.len : (a.pal != b.pal ? a.pal - b.pal : a.run - b.run); }
            });
            int code = 0, pl = ord.get(0).len;
            for (int i = 0; i < ord.size(); i++) {
                Sym s = ord.get(i);
                if (i > 0) code = (code + 1) << (s.len - pl);
                pl = s.len;
                s.code = code;
                if (code >= (1 << s.len)) return null;
            }
            Sym last = ord.get(ord.size() - 1);
            if (((long) (last.code + 1) << 6) > (63L << last.len)) return null;   // el prefijo 111111 debe quedar libre
        }
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        bo.write(head >> 8); bo.write(head & 255);
        List<Sym> byPal = new ArrayList<Sym>(sel);
        Collections.sort(byPal, new Comparator<Sym>() {
            public int compare(Sym a, Sym b) { return a.pal != b.pal ? a.pal - b.pal : a.run - b.run; }
        });
        int cp = -1;
        for (Sym s : byPal) {
            if (s.pal != cp) { bo.write(0x80 | s.pal); cp = s.pal; }
            bo.write(((s.run - 1) << 4) | s.len);
            bo.write(s.code);
        }
        bo.write(0xFF);
        int acc = 0, nb = 0;
        for (int[] r : runs) {
            Sym hit = null;
            for (int i = 0; i < k && hit == null; i++) if (sel.get(i).pal == r[0] && sel.get(i).run == r[1]) hit = sel.get(i);
            long bits; int len;
            if (hit != null) { bits = hit.code; len = hit.len; }
            else { bits = (0x3FL << 7) | ((r[1] - 1) << 4) | r[0]; len = 13; }
            for (int i = len - 1; i >= 0; i--) {
                acc = (acc << 1) | (int) ((bits >> i) & 1);
                if (++nb == 8) { bo.write(acc); acc = 0; nb = 0; }
            }
        }
        if (nb > 0) bo.write(acc << (8 - nb));
        return bo.toByteArray();
    }

    /** Comprime baldosas (múltiplo de 32 bytes). Prueba el modo normal y el XOR y distintos tamaños de tabla; devuelve el menor. */
    static byte[] encode(byte[] data) {
        byte[] best = null;
        for (int mode = 0; mode < 2; mode++) {
            boolean xor = mode == 1;
            int rows = data.length / 4;
            List<int[]> runs = new ArrayList<int[]>();
            int prev = 0;
            int[] nibs = new int[rows * 8];
            for (int r = 0; r < rows; r++) {
                int v = ((data[r * 4] & 255) << 24) | ((data[r * 4 + 1] & 255) << 16) | ((data[r * 4 + 2] & 255) << 8) | (data[r * 4 + 3] & 255);
                int val = xor ? v ^ prev : v;
                prev = v;
                for (int i = 0; i < 8; i++) nibs[r * 8 + i] = (val >>> (28 - 4 * i)) & 15;
            }
            int i = 0;
            while (i < nibs.length) {                     // las tiradas pueden cruzar de una fila a la siguiente
                int p = nibs[i], j = i + 1;
                while (j < nibs.length && j - i < 8 && nibs[j] == p) j++;
                runs.add(new int[] {p, j - i});
                i = j;
            }
            int[][] ra = runs.toArray(new int[0][]);
            java.util.Map<Integer, Sym> map = new java.util.HashMap<Integer, Sym>();
            for (int[] r : ra) {
                int key = r[0] * 16 + r[1];
                Sym s = map.get(key);
                if (s == null) { s = new Sym(); s.pal = r[0]; s.run = r[1]; map.put(key, s); }
                s.count++;
            }
            List<Sym> all = new ArrayList<Sym>(map.values());
            Collections.sort(all, new Comparator<Sym>() {
                public int compare(Sym a, Sym b) { return b.count != a.count ? b.count - a.count : (a.pal != b.pal ? a.pal - b.pal : a.run - b.run); }
            });
            int head = (xor ? 0x8000 : 0) | (data.length / 32);
            int maxK = Math.min(all.size(), 62);
            for (int k = 0; k <= maxK; k = k < 8 ? k + 1 : k + 2) {
                byte[] b = tryEncode(head, ra, all, k);
                if (b != null && (best == null || b.length < best.length)) best = b;
            }
        }
        return best;
    }
}
