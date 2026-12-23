package io.github.ender121.smpsplayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Lee mapeos (_maps) y animaciones (_anim) escritos en ASM, como los del desensamblado de Sonic 1 (macros spritePiece / mappingsTable). */
final class AsmSprites {
    private AsmSprites() {}

    static final int XFLIP = 0x100, YFLIP = 0x200;   // banderas añadidas a los números de cuadro de las animaciones

    /** ¿Parece texto ASM y no un binario? */
    static boolean looksAsm(byte[] f, String name) {
        String n = name == null ? "" : name.toLowerCase();
        if (n.endsWith(".asm") || n.endsWith(".s") || n.endsWith(".txt") || n.endsWith(".inc")) return true;
        int bad = 0, m = Math.min(f.length, 2000);
        for (int i = 0; i < m; i++) { int c = f[i] & 255; if (c < 9 || (c > 13 && c < 32) || c > 126) bad++; }
        return m > 0 && bad * 20 < m;
    }

    // ---------- expresiones ----------
    private static final class Ev {
        final String s; int p; final Map<String, Integer> sym;
        Ev(String s, Map<String, Integer> sym) { this.s = s; this.sym = sym; }
        void ws() { while (p < s.length() && s.charAt(p) <= ' ') p++; }
        long or() { long v = and(); for (;;) { ws(); if (p < s.length() && s.charAt(p) == '|') { p++; v |= and(); } else return v; } }
        long and() { long v = sh(); for (;;) { ws(); if (p < s.length() && s.charAt(p) == '&') { p++; v &= sh(); } else return v; } }
        long sh() {
            long v = add();
            for (;;) {
                ws();
                if (s.startsWith("<<", p)) { p += 2; v <<= add(); } else if (s.startsWith(">>", p)) { p += 2; v >>= add(); } else return v;
            }
        }
        long add() {
            long v = mul();
            for (;;) {
                ws();
                if (p < s.length() && s.charAt(p) == '+') { p++; v += mul(); }
                else if (p < s.length() && s.charAt(p) == '-') { p++; v -= mul(); }
                else return v;
            }
        }
        long mul() {
            long v = un();
            for (;;) {
                ws();
                if (p < s.length() && s.charAt(p) == '*') { p++; v *= un(); }
                else if (p < s.length() && s.charAt(p) == '/') { p++; long d = un(); v = d == 0 ? 0 : v / d; }
                else return v;
            }
        }
        long un() {
            ws();
            if (p >= s.length()) return 0;
            char c = s.charAt(p);
            if (c == '-') { p++; return -un(); }
            if (c == '+') { p++; return un(); }
            if (c == '~') { p++; return ~un(); }
            if (c == '(') { p++; long v = or(); ws(); if (p < s.length() && s.charAt(p) == ')') p++; return v; }
            if (c == '$') { p++; int q = p; while (p < s.length() && Character.digit(s.charAt(p), 16) >= 0) p++; return q == p ? 0 : Long.parseLong(s.substring(q, p), 16); }
            if (c == '%') { p++; int q = p; while (p < s.length() && (s.charAt(p) == '0' || s.charAt(p) == '1')) p++; return q == p ? 0 : Long.parseLong(s.substring(q, p), 2); }
            if (Character.isDigit(c)) { int q = p; while (p < s.length() && Character.isDigit(s.charAt(p))) p++; return Long.parseLong(s.substring(q, p)); }
            if (Character.isLetter(c) || c == '_' || c == '.') {
                int q = p; while (p < s.length() && (Character.isLetterOrDigit(s.charAt(p)) || s.charAt(p) == '_' || s.charAt(p) == '.')) p++;
                Integer v = sym.get(s.substring(q, p));
                return v == null ? 0 : v;
            }
            p++;
            return 0;
        }
    }

    private static long eval(String e, Map<String, Integer> sym) { try { return new Ev(e.trim(), sym).or(); } catch (RuntimeException x) { return 0; } }

    private static Map<String, Integer> baseSyms() {
        Map<String, Integer> m = new HashMap<String, Integer>();
        m.put("afEnd", 0xFF); m.put("afBack", 0xFE); m.put("afChange", 0xFD); m.put("afRoutine", 0xFC); m.put("afReset", 0xFB); m.put("af2ndRoutine", 0xFA);
        m.put("aniXFlip", 0x20); m.put("aniYFlip", 0x40);
        return m;
    }

    // ---------- líneas ----------
    private static final class Ln { String label = ""; String op = ""; String args = ""; }

    private static List<Ln> lines(String text, Map<String, Integer> sym) {
        List<Ln> out = new ArrayList<Ln>();
        for (String raw : text.split("\r?\n|\r")) {
            int sc = raw.indexOf(';'); if (sc >= 0) raw = raw.substring(0, sc);
            if (raw.trim().isEmpty()) continue;
            Ln l = new Ln();
            String r = raw;
            if (!Character.isWhitespace(r.charAt(0))) {
                int e = 0; while (e < r.length() && !Character.isWhitespace(r.charAt(e)) && r.charAt(e) != ':') e++;
                l.label = r.substring(0, e);
                r = r.substring(e); if (r.startsWith(":")) r = r.substring(1);
            }
            r = r.trim();
            int sp = 0; while (sp < r.length() && !Character.isWhitespace(r.charAt(sp))) sp++;
            l.op = r.substring(0, sp); l.args = r.substring(sp).trim();
            String lo = l.op.toLowerCase();
            if (!l.label.isEmpty() && (lo.equals("equ") || lo.equals("=") || lo.equals("set"))) sym.put(l.label, (int) eval(l.args, sym));
            else if (lo.equals("=") || lo.equals("equ")) { /* sin etiqueta */ }
            out.add(l);
        }
        return out;
    }

    private static List<String> split(String a) {
        List<String> r = new ArrayList<String>();
        int d = 0, st = 0;
        for (int i = 0; i < a.length(); i++) {
            char c = a.charAt(i);
            if (c == '(') d++; else if (c == ')') d--;
            else if (c == ',' && d == 0) { r.add(a.substring(st, i).trim()); st = i + 1; }
        }
        if (st < a.length() || !a.isEmpty()) r.add(a.substring(st).trim());
        return r;
    }

    private static boolean isEntryOp(String lo) { return lo.startsWith("mappingstableentry") || lo.equals("sonani") || lo.equals("ptr") || lo.startsWith("mappingsentry"); }

    /** Tabla encontrada: etiqueta y nombres (con ámbito) de cada entrada, y dónde empiezan los cuerpos. */
    private static final class Table { String label; List<String> entries = new ArrayList<String>(); int firstLine; }

    private static String scope(String name, String lastGlobal) { return name.startsWith(".") ? lastGlobal + name : name; }

    private static List<Table> tables(List<Ln> ls) {
        List<Table> ts = new ArrayList<Table>();
        String lastGlobal = "";
        for (int i = 0; i < ls.size(); i++) {
            Ln l = ls.get(i);
            if (!l.label.isEmpty() && !l.label.startsWith(".")) lastGlobal = l.label;
            String lo = l.op.toLowerCase();
            boolean starts = lo.equals("mappingstable");
            if (!starts && lo.equals("dc.w") && !l.label.isEmpty() && l.args.contains("-" + l.label)) starts = true;     // dc.w .a-Map
            boolean sonani = lo.equals("sonani") && ts.isEmpty();
            if (sonani) starts = true;
            if (!starts) continue;
            Table t = new Table(); t.label = sonani ? lastGlobal : l.label; t.firstLine = i;
            int j = i;
            if (lo.equals("mappingstable")) j = i + 1;
            for (; j < ls.size(); j++) {
                Ln e = ls.get(j);
                String eo = e.op.toLowerCase();
                if (j > i && !e.label.isEmpty() && !e.label.startsWith(".") && !isEntryOp(eo) && !(eo.equals("dc.w"))) break;
                if (j > i && !e.label.isEmpty() && e.label.startsWith(".") && !isEntryOp(eo) && !eo.equals("dc.w")) break;
                if (eo.startsWith("mappingstableentry") || eo.equals("ptr") || eo.startsWith("mappingsentry")) t.entries.add(scope(split(e.args).get(0), t.label));
                else if (eo.equals("dc.w")) {
                    String a = split(e.args).get(0); int m = a.lastIndexOf('-');
                    if (m > 0 && a.substring(m + 1).trim().equals(t.label)) t.entries.add(scope(a.substring(0, m).trim(), t.label)); else break;
                } else if (eo.equals("sonani")) t.entries.add(scope(split(e.args).get(0), t.label));
                else if (!eo.isEmpty() && !eo.equals("even") && !eo.equals("endm")) break;
                else if (j > i && eo.isEmpty() && !e.label.isEmpty()) break;
            }
            if (!t.entries.isEmpty()) { ts.add(t); i = j - 1; }
        }
        return ts;
    }

    /** Etiquetas de tablas de mapeos / animaciones del archivo. */
    static List<String> tableNames(String text) {
        List<String> r = new ArrayList<String>();
        for (Table t : tables(lines(text, baseSyms()))) r.add(t.label + " (" + t.entries.size() + ")");
        return r;
    }

    // ---------- mapeos ----------
    static List<List<SpriteMapActivity.Piece>> parseMaps(String text, int tableIdx) {
        Map<String, Integer> sym = baseSyms();
        List<Ln> ls = lines(text, sym);
        List<Table> ts = tables(ls);
        if (ts.isEmpty() || tableIdx >= ts.size()) return null;
        Table t = ts.get(tableIdx);
        Map<String, List<SpriteMapActivity.Piece>> bodies = new HashMap<String, List<SpriteMapActivity.Piece>>();
        String lastGlobal = "", cur = null; List<SpriteMapActivity.Piece> pcs = null; int rawLeft = -1;
        List<Integer> raw = new ArrayList<Integer>();
        for (Ln l : ls) {
            if (!l.label.isEmpty()) {
                String key = scope(l.label, lastGlobal);
                if (!l.label.startsWith(".")) lastGlobal = l.label;
                if (l.label.endsWith("_End") || l.label.endsWith("_end")) { cur = null; }
                else { cur = key; pcs = new ArrayList<SpriteMapActivity.Piece>(); bodies.put(cur, pcs); raw.clear(); rawLeft = -1; }
            }
            String lo = l.op.toLowerCase();
            if (cur == null) continue;
            if (lo.startsWith("spritepiece")) {
                List<String> a = split(l.args);
                if (a.size() < 9) continue;
                SpriteMapActivity.Piece p = new SpriteMapActivity.Piece();
                p.x = (int) eval(a.get(0), sym); p.y = (int) eval(a.get(1), sym);
                p.w = (int) Math.max(1, Math.min(4, eval(a.get(2), sym))); p.h = (int) Math.max(1, Math.min(4, eval(a.get(3), sym)));
                p.tile = (int) eval(a.get(4), sym) & 0x7FF; p.fx = eval(a.get(5), sym) != 0; p.fy = eval(a.get(6), sym) != 0;
                p.pal = (int) eval(a.get(7), sym) & 3; p.pr = eval(a.get(8), sym) != 0;
                pcs.add(p);
            } else if (lo.equals("dc.b") && !l.args.isEmpty()) {          // formato antiguo: cuenta + piezas de 5 bytes
                for (String s : split(l.args)) raw.add((int) eval(s, sym) & 255);
                if (rawLeft < 0 && !raw.isEmpty()) rawLeft = raw.get(0);
                pcs.clear();
                for (int k = 0; k < raw.get(0) && 1 + (k + 1) * 5 <= raw.size(); k++) {
                    int q = 1 + k * 5; SpriteMapActivity.Piece p = new SpriteMapActivity.Piece();
                    p.y = (byte) (int) raw.get(q); int sz = raw.get(q + 1); p.w = ((sz >> 2) & 3) + 1; p.h = (sz & 3) + 1;
                    int tw = (raw.get(q + 2) << 8) | raw.get(q + 3); p.tile = tw & 0x7FF; p.fx = (tw & 0x800) != 0; p.fy = (tw & 0x1000) != 0; p.pal = (tw >> 13) & 3; p.pr = (tw & 0x8000) != 0;
                    p.x = (byte) (int) raw.get(q + 4);
                    pcs.add(p);
                }
            }
        }
        List<List<SpriteMapActivity.Piece>> out = new ArrayList<List<SpriteMapActivity.Piece>>();
        for (String e : t.entries) {
            List<SpriteMapActivity.Piece> b = bodies.get(e);
            out.add(b == null ? new ArrayList<SpriteMapActivity.Piece>() : b);
        }
        return out;
    }

    // ---------- DPLC ----------
    /** Por cuadro: pares {baldosa inicial en el arte, cantidad}. */
    static List<int[][]> parseDplc(String text) {
        Map<String, Integer> sym = baseSyms();
        List<Ln> ls = lines(text, sym);
        List<Table> ts = tables(ls);
        if (ts.isEmpty()) return null;
        Table t = ts.get(0);
        Map<String, List<int[]>> bodies = new HashMap<String, List<int[]>>();
        String lastGlobal = "", cur = null; List<int[]> es = null;
        for (Ln l : ls) {
            if (!l.label.isEmpty()) {
                String key = scope(l.label, lastGlobal);
                if (!l.label.startsWith(".")) lastGlobal = l.label;
                if (l.label.endsWith("_End") || l.label.endsWith("_end")) cur = null;
                else { cur = key; es = new ArrayList<int[]>(); bodies.put(cur, es); }
            }
            if (cur != null && l.op.equalsIgnoreCase("dplcEntry")) {
                List<String> a = split(l.args);
                if (a.size() >= 2) es.add(new int[] {(int) eval(a.get(1), sym) & 0xFFF, (int) Math.max(1, Math.min(16, eval(a.get(0), sym)))});
            }
        }
        List<int[][]> out = new ArrayList<int[][]>();
        for (String e : t.entries) {
            List<int[]> b = bodies.get(e);
            out.add(b == null ? new int[0][] : b.toArray(new int[0][]));
        }
        return out;
    }

    // ---------- animaciones ----------
    /** Cada animación: [velocidad, cuadros…] (con XFLIP/YFLIP en los cuadros que lo piden). */
    static List<int[]> parseAnims(String text) {
        Map<String, Integer> sym = baseSyms();
        List<Ln> ls = lines(text, sym);
        List<Table> ts = tables(ls);
        if (ts.isEmpty()) return null;
        Table t = ts.get(0);
        Map<String, List<Integer>> bodies = new HashMap<String, List<Integer>>();
        String lastGlobal = "", cur = null; boolean done = false;
        List<Integer> vals = null;
        for (Ln l : ls) {
            if (!l.label.isEmpty() && !isEntryOp(l.op.toLowerCase()) && !l.op.equalsIgnoreCase("equ") && !l.op.equals("=")) {
                String key = scope(l.label, lastGlobal);
                if (!l.label.startsWith(".")) lastGlobal = l.label;
                cur = key; vals = new ArrayList<Integer>(); bodies.put(cur, vals); done = false;
            }
            if (cur == null || done) continue;
            String lo = l.op.toLowerCase();
            if (lo.equals("dc.b")) for (String s : split(l.args)) vals.add((int) eval(s, sym) & 255);
        }
        int maxFr = 0;
        for (Map.Entry<String, Integer> e : sym.entrySet()) if (e.getKey().startsWith("fr_") && e.getValue() > maxFr) maxFr = e.getValue();
        boolean wide = maxFr > 0x1F;
        List<int[]> out = new ArrayList<int[]>();
        for (String e : t.entries) {
            List<Integer> v = bodies.get(e);
            if (v == null || v.isEmpty()) { out.add(new int[] {0}); continue; }
            List<Integer> r = new ArrayList<Integer>(); r.add(v.get(0));
            for (int i = 1; i < v.size(); i++) {
                int b = v.get(i);
                if (b >= 0xFA) break;
                int fr = wide ? b & 0x7F : b & 0x1F, fl = 0;
                if (!wide) { if ((b & 0x20) != 0) fl |= XFLIP; if ((b & 0x40) != 0) fl |= YFLIP; }
                r.add(fr | fl);
            }
            int[] a = new int[r.size()]; for (int i = 0; i < a.length; i++) a[i] = r.get(i);
            out.add(a);
        }
        return out;
    }

    // ---------- exportar ----------
    static String buildMapsAsm(List<List<SpriteMapActivity.Piece>> frames, String label) {
        StringBuilder sb = new StringBuilder();
        sb.append("; ---------------------------------------------------------------------------\n; Sprite mappings\n; ---------------------------------------------------------------------------\n");
        sb.append(label).append(":\tmappingsTable\n");
        for (int i = 0; i < frames.size(); i++) sb.append("\tmappingsTableEntry.w\t.frame").append(i).append('\n');
        for (int i = 0; i < frames.size(); i++) {
            sb.append("\n.frame").append(i).append(":\tspriteHeader\n");
            for (SpriteMapActivity.Piece p : frames.get(i))
                sb.append(String.format("\tspritePiece\t%s, %s, %d, %d, %s, %d, %d, %d, %d\n", h(p.x), h(p.y), p.w, p.h, h(p.tile), p.fx ? 1 : 0, p.fy ? 1 : 0, p.pal & 3, p.pr ? 1 : 0));
            sb.append(".frame").append(i).append("_End\n");
        }
        sb.append("\teven\n");
        return sb.toString();
    }

    private static String h(int v) { return v < 0 ? "-$" + Integer.toHexString(-v).toUpperCase() : "$" + Integer.toHexString(v).toUpperCase(); }
}
