package io.github.ender121.smpsplayer;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Convierte el assembly 68000 que genera m68k-elf-gcc (sintaxis GNU as) a la sintaxis de AS (Macroassembler AS,
 * la que usan los disasm de Sonic): registros sin %, saltos jXX -> bXX, directivas .word/.long -> dc.w/dc.l, etc.
 */
final class GnuToAs {
    private GnuToAs() {}

    private static final Pattern REG = Pattern.compile("%?\\b(?:(fp)|(sp))\\b");
    private static final Pattern PFX = Pattern.compile("%(?=[a-zA-Z])");
    private static final Pattern DISP = Pattern.compile("\\((-?[0-9A-Za-z_.$+\\-]+),([^()]*)\\)");   // (N,a0) / (N,a0,d0.l)
    private static final Pattern ABSNUM = Pattern.compile("^-?[0-9]{5,}$");

    static String convert(String src) {
        StringBuilder out = new StringBuilder();
        Set<String> defined = new LinkedHashSet<String>();
        Set<String> refs = new LinkedHashSet<String>();
        java.util.Map<String, List<String>> secs = new java.util.LinkedHashMap<String, List<String>>();
        secs.put(".text", new ArrayList<String>());
        List<String> lines = secs.get(".text");
        String section = ".text";
        for (String raw : src.split("\r?\n")) {
            String ln = raw;
            int c = ln.indexOf('|');
            if (c >= 0 && ln.indexOf('"') < 0) ln = ln.substring(0, c);
            String t = ln.trim();
            if (t.isEmpty() || t.startsWith("#")) continue;
            // etiqueta
            while (true) {
                Matcher m = Pattern.compile("^([A-Za-z_.$][A-Za-z0-9_.$]*):\\s*(.*)$").matcher(t);
                if (!m.matches()) break;
                String lab = m.group(1).replaceAll("^\\.L", "_L").replaceAll("([A-Za-z_][A-Za-z0-9_]*)\\.(\\d+)", "$1_$2");
                defined.add(lab);
                lines.add(lab + ":");
                t = m.group(2).trim();
            }
            if (t.isEmpty()) continue;
            if (t.startsWith(".")) {
                String d = directive(t);
                if (d != null) {
                    if (d.startsWith("\u0001")) { section = d.substring(1); if (section.startsWith(".rodata")) section = ".rodata"; if (!secs.containsKey(section)) secs.put(section, new ArrayList<String>()); lines = secs.get(section); }
                    else if (d.length() > 0) lines.add("\t" + d);
                }
                continue;
            }
            lines.add("\t" + instr(t, refs));
        }
        out.append("; Generado por Ender Drive Tool Hack (C -> AS) a partir de assembly de m68k-elf-gcc\n");
        refs.removeAll(defined);
        if (!refs.isEmpty()) {
            out.append("; Símbolos externos que debe aportar tu proyecto / SGDK / libgcc:\n");
            for (String r : refs) if (!r.startsWith("_L")) out.append(";   ").append(r).append('\n');
        }
        out.append('\n');
        String[] order = {".text", ".rodata", ".data", ".bss"};
        List<String> done = new ArrayList<String>();
        for (String k : order) if (secs.containsKey(k)) { emit(out, k, secs.get(k)); done.add(k); }
        for (String k : secs.keySet()) if (!done.contains(k)) emit(out, k, secs.get(k));
        return out.toString();
    }

    private static void emit(StringBuilder out, String k, List<String> l) {
        if (l.isEmpty()) return;
        if (k.equals(".bss")) out.append("\n; --- variables sin inicializar (.bss): mueve este bloque a la RAM ($FF0000+) ---\n");
        else if (k.equals(".data")) out.append("\n; --- datos inicializados (.data): si cambian en ejecución, cópialos a RAM al inicio ---\n");
        else if (k.equals(".rodata")) out.append("\n; --- datos de solo lectura ---\n");
        for (String x : l) out.append(x).append('\n');
    }

    private static String directive(String t) {
        String d, a;
        int sp = indexOfWs(t);
        if (sp < 0) { d = t; a = ""; } else { d = t.substring(0, sp); a = t.substring(sp).trim(); }
        switch (d) {
            case ".file": case ".type": case ".size": case ".ident": case ".globl": case ".global": case ".weak":
            case ".local": case ".cfi_startproc": case ".cfi_endproc": case ".arch": case ".cpu":
                return d.startsWith(".glob") ? "; global " + a : "";
            case ".text": return "\u0001.text";
            case ".data": return "\u0001.data";
            case ".bss": return "\u0001.bss";
            case ".section": {
                String n = a.split("[,\\s]")[0];
                if (n.startsWith(".note")) return "";
                return "\u0001" + n;
            }
            case ".align": case ".balign": case ".p2align": case ".balignw": case ".balignl": {
                int n; try { n = Integer.parseInt(a.split(",")[0].trim()); } catch (Exception e) { return "align 2"; }
                if (d.startsWith(".balign") && !d.equals(".balign")) return "align " + Math.max(n, 2);
                int by = d.equals(".balign") ? n : (1 << n);
                return "align " + Math.max(by, 2);
            }
            case ".byte": return "dc.b " + conv(a);
            case ".short": case ".word": case ".value": return "dc.w " + conv(a);
            case ".long": case ".int": return "dc.l " + conv(a);
            case ".zero": case ".space": case ".skip": return "ds.b " + a.split(",")[0].trim();
            case ".comm": case ".lcomm": {
                String[] p = a.split(",");
                return "; TODO variable en RAM: " + p[0].trim() + " (" + (p.length > 1 ? p[1].trim() : "?") + " bytes)";
            }
            case ".string": case ".asciz": return str(a, true);
            case ".ascii": return str(a, false);
            case ".set": case ".equ": { String[] p = a.split(",", 2); return p.length == 2 ? p[0].trim() + " = " + conv(p[1]) : ""; }
            default: return "; TODO directiva: " + t;
        }
    }

    private static int indexOfWs(String s) { for (int i = 0; i < s.length(); i++) if (Character.isWhitespace(s.charAt(i))) return i; return -1; }

    /** Cadena de gas (con \n, \0oo, \") -> dc.b "texto",10,... */
    private static String str(String a, boolean zero) {
        StringBuilder b = new StringBuilder("dc.b ");
        StringBuilder cur = new StringBuilder();
        boolean first = true;
        List<String> items = new ArrayList<String>();
        for (int i = 0; i < a.length(); i++) {
            char c = a.charAt(i);
            if (c == '"') continue;
            int v = -1;
            if (c == '\\' && i + 1 < a.length()) {
                char e = a.charAt(++i);
                if (e == 'n') v = 10; else if (e == 't') v = 9; else if (e == 'r') v = 13; else if (e == '\\') v = '\\'; else if (e == '"') v = '"';
                else if (e >= '0' && e <= '7') { int k = e - '0', n = 1; while (n < 3 && i + 1 < a.length() && a.charAt(i + 1) >= '0' && a.charAt(i + 1) <= '7') { k = k * 8 + (a.charAt(++i) - '0'); n++; } v = k; }
                else v = e;
            } else if (c < 32 || c > 126) v = c;
            if (v >= 0 && (v < 32 || v > 126 || v == '"')) {
                if (cur.length() > 0) { items.add("\"" + cur + "\""); cur.setLength(0); }
                items.add(String.valueOf(v));
            } else cur.append(v >= 0 ? (char) v : c);
        }
        if (cur.length() > 0) items.add("\"" + cur + "\"");
        if (zero) items.add("0");
        for (String s : items) { if (!first) b.append(','); b.append(s); first = false; }
        return b.toString();
    }

    private static String conv(String ops) { return ops.replaceAll("\\.L([A-Za-z0-9_]+)", "_L$1").replaceAll("([A-Za-z_][A-Za-z0-9_]*)\\.(\\d+)", "$1_$2"); }

    private static String bcc(String m) {
        String s = m.toLowerCase();
        if (s.equals("jra") || s.equals("jbra")) return "bra";
        if (s.equals("jbsr")) return "bsr";
        if (s.startsWith("jb") && s.length() >= 4) return "b" + s.substring(2);
        if (s.length() >= 3 && s.charAt(0) == 'j' && !s.equals("jsr") && !s.equals("jmp")) return "b" + s.substring(1);
        return null;
    }

    private static String instr(String t, Set<String> refs) {
        String m, ops;
        int sp = indexOfWs(t);
        if (sp < 0) { m = t; ops = ""; } else { m = t.substring(0, sp); ops = t.substring(sp).trim(); }
        String b = bcc(m);
        if (b != null) m = b;
        // sufijos sin punto (movel, addw...) -> con punto
        m = dotted(m);
        ops = operands(ops);
        for (String o : splitOps(ops)) {
            String s = o.trim();
            if (s.isEmpty() || s.startsWith("#") && !s.startsWith("#.") && !Character.isLetter(s.length() > 1 ? s.charAt(1) : '0')) continue;
            if (s.startsWith("#")) s = s.substring(1);
            Matcher mm = Pattern.compile("^\\(?([A-Za-z_.][A-Za-z0-9_.]*)").matcher(s);
            if (mm.find()) {
                String id = mm.group(1);
                if (!id.matches("(?i)[ad][0-7]|sp|pc|ccr|sr|usp|[a-z]*\\.[lwb]")) refs.add(id);
            }
        }
        return ops.isEmpty() ? m : m + "\t" + ops;
    }

    private static String dotted(String m) {
        if (m.indexOf('.') >= 0) return m;
        String[] base = {"move", "movea", "moveq", "add", "adda", "addq", "addi", "sub", "suba", "subq", "subi", "cmp", "cmpa", "cmpi", "and", "andi", "or", "ori", "eor", "eori", "clr", "neg", "not", "tst", "ext", "lsl", "lsr", "asl", "asr", "rol", "ror", "movem", "lea", "pea"};
        for (String bs : base) {
            if (m.length() == bs.length() + 1 && m.startsWith(bs)) {
                char c = m.charAt(bs.length());
                if (c == 'b' || c == 'w' || c == 'l') return bs + "." + c;
            }
        }
        return m;
    }

    private static List<String> splitOps(String s) {
        List<String> r = new ArrayList<String>();
        int dep = 0, st = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') dep++; else if (c == ')') dep--;
            else if (c == ',' && dep == 0) { r.add(s.substring(st, i)); st = i + 1; }
        }
        r.add(s.substring(st));
        return r;
    }

    private static String operands(String ops) {
        if (ops.isEmpty()) return ops;
        ops = ops.replaceAll("\\.L([A-Za-z0-9_]+)", "_L$1");
        ops = ops.replaceAll("([A-Za-z_][A-Za-z0-9_]*)\\.(\\d+)", "$1_$2");
        Matcher rm = REG.matcher(ops);
        StringBuffer rb = new StringBuffer();
        while (rm.find()) rm.appendReplacement(rb, rm.group(1) != null ? "a6" : "a7");
        rm.appendTail(rb);
        String s = rb.toString();
        s = PFX.matcher(s).replaceAll("");
        // MIT: a0@+ a0@- a0@ a0@(8) a0@(8,d0:l)
        s = s.replaceAll("\\b([ad][0-7]|sp|pc)@\\+", "($1)+").replaceAll("\\b([ad][0-7]|sp)@-", "-($1)");
        {
            Matcher mm = Pattern.compile("\\b([ad][0-7]|sp|pc)@\\(([^)]*)\\)").matcher(s);
            StringBuffer bb = new StringBuffer();
            while (mm.find()) {
                String inner = mm.group(2).replaceAll(":([wl])(:\\d)?", ".$1");
                int k = inner.indexOf(',');
                String rep = k < 0 ? inner + "(" + mm.group(1) + ")" : inner.substring(0, k) + "(" + mm.group(1) + "," + inner.substring(k + 1) + ")";
                mm.appendReplacement(bb, Matcher.quoteReplacement(rep));
            }
            mm.appendTail(bb);
            s = bb.toString();
        }
        s = s.replaceAll("\\b([ad][0-7]|sp|pc)@(?![\\w(])", "($1)");
        // (N,a0) -> N(a0)
        for (int i = 0; i < 3; i++) {
            Matcher m = DISP.matcher(s);
            StringBuffer b = new StringBuffer();
            boolean any = false;
            while (m.find()) {
                String n = m.group(1);
                if (n.matches("(?i)[ad][0-7]|sp|pc")) { m.appendReplacement(b, Matcher.quoteReplacement(m.group())); continue; }
                m.appendReplacement(b, Matcher.quoteReplacement(n + "(" + m.group(2) + ")"));
                any = true;
            }
            m.appendTail(b);
            s = b.toString();
            if (!any) break;
        }
        {
            Matcher pm = Pattern.compile("(?<![\\w$.])(-?\\d+)\\(pc").matcher(s);
            StringBuffer pb = new StringBuffer();
            while (pm.find()) pm.appendReplacement(pb, Matcher.quoteReplacement("*+" + (Integer.parseInt(pm.group(1)) + 2) + "(pc"));
            pm.appendTail(pb);
            s = pb.toString();
        }
        // direcciones absolutas decimales grandes -> hex
        List<String> parts = splitOps(s);
        StringBuilder r = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            String p = parts.get(i).trim();
            if (ABSNUM.matcher(p).matches()) {
                long v = Long.parseLong(p);
                p = (v < 0 ? "-$" : "$") + Long.toHexString(Math.abs(v)).toUpperCase();
            }
            if (p.startsWith("#") && ABSNUM.matcher(p.substring(1)).matches()) {
                long v = Long.parseLong(p.substring(1));
                p = "#" + (v < 0 ? "-$" : "$") + Long.toHexString(Math.abs(v)).toUpperCase();
            }
            if (i > 0) r.append(',');
            r.append(p);
        }
        return r.toString();
    }
}
