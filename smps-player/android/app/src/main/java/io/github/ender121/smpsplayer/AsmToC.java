package io.github.ender121.smpsplayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Traductor fiel de assembly 68000 (sintaxis AS, como los disassemblies de Sonic) a C para SGDK.
 * Cada rutina (etiqueta global) pasa a una función C; los registros son variables globales, las etiquetas
 * locales son goto y las condiciones se arman a partir de la última instrucción que tocó los flags.
 * Lo que no sabe traducir queda como comentario "TODO" con la línea original.
 */
final class AsmToC {
    static final class Result {
        String code;
        int ins, ok, todo, flagTodo;
        final Map<String, Integer> unsupported = new TreeMap<String, Integer>();
    }

    // ---------- elementos del fuente ----------
    private static final int LABEL = 0, INS = 1, DATA = 2, DIR = 3, DEF = 4, BLANK = 5;

    private static final class It {
        int k;
        String label, mn = "", sz = "", args = "", comment = "", raw = "";
        List<String> ops = new ArrayList<String>();
    }

    // ---------- operandos ----------
    private static final int DN = 0, AN = 1, IND = 2, POST = 3, PRE = 4, DISP = 5, IDX = 6, ABS = 7, IMM = 8, PCD = 9, PCI = 10, LIST = 11, SPEC = 12;

    private static final class Op {
        int t, reg, idx;
        boolean idxL, idxA;
        String expr = "";
        char absSize;       // 'w', 'l' o 0
    }

    // ---------- estado ----------
    private final List<It> items = new ArrayList<It>();
    private final Set<String> codeLabels = new HashSet<String>(), dataLabels = new HashSet<String>(), jumpTables = new HashSet<String>();
    private final Map<String, String> dataType = new HashMap<String, String>();
    private final Set<String> externals = new HashSet<String>();
    private final Set<String> incData = new HashSet<String>();
    private final Result res = new Result();
    private final StringBuilder out = new StringBuilder();
    private String curGlobal = "_start";
    private String kind = "";      // CMP, ADD, RES, SHIFT, BIT o "" (desconocido)
    private int kindSz = 2;

    static Result convert(String src) {
        AsmToC c = new AsmToC();
        c.parse(src);
        c.classify();
        c.emit();
        c.res.code = c.out.toString();
        return c.res;
    }

    // =====================================================================
    // 1. análisis del texto
    // =====================================================================
    private void parse(String src) {
        String[] lines = src.replace("\r", "").split("\n", -1);
        boolean inMacro = false;
        for (String line : lines) {
            It it = parseLine(line);
            if (inMacro) {
                if (it.mn.equals("endm")) inMacro = false;
                it.k = it.k == BLANK ? BLANK : DIR; it.mn = "//macro"; items.add(it);
                continue;
            }
            if (it.mn.equals("macro")) { inMacro = true; it.k = DIR; it.mn = "//macro"; items.add(it); continue; }
            if (it.label != null && it.k != DEF) {
                It l = new It(); l.k = LABEL; l.label = it.label; l.raw = ""; items.add(l);
                if (it.mn.isEmpty()) { l.comment = it.comment; continue; }
            }
            if (it.k == BLANK && it.mn.isEmpty()) { items.add(it); continue; }
            items.add(it);
        }
    }

    private static It parseLine(String line) {
        It it = new It();
        it.raw = line;
        // comentario
        boolean q = false; char qc = 0; int cut = -1;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (q) { if (ch == qc) q = false; }
            else if (ch == '\'' || ch == '"') { q = true; qc = ch; }
            else if (ch == ';') { cut = i; break; }
        }
        String s = cut >= 0 ? line.substring(0, cut) : line;
        if (cut >= 0) it.comment = line.substring(cut + 1).trim();
        boolean indented = s.length() > 0 && Character.isWhitespace(s.charAt(0));
        s = s.trim();
        if (s.isEmpty()) { it.k = BLANK; return it; }
        int sp = 0;
        while (sp < s.length() && !Character.isWhitespace(s.charAt(sp))) sp++;
        String first = s.substring(0, sp), rest = s.substring(sp).trim();
        if (!indented && first.indexOf(':') > 0 && !first.endsWith(":")) {
            int cpos = first.indexOf(':');
            it.label = first.substring(0, cpos);
            rest = (first.substring(cpos + 1) + " " + rest).trim();
        } else if (!indented) {
            it.label = first.endsWith(":") ? first.substring(0, first.length() - 1) : first;
        } else if (first.endsWith(":") && first.length() > 1) {
            it.label = first.substring(0, first.length() - 1);
        } else { rest = s; }
        if (it.label != null && it.label.equals("=")) { it.label = null; }
        if (rest.isEmpty()) { it.k = BLANK; return it; }
        // "nombre = valor"
        if (rest.startsWith("=") && it.label != null) { it.mn = "="; it.args = rest.substring(1).trim(); it.k = DEF; return it; }
        int sp2 = 0;
        while (sp2 < rest.length() && !Character.isWhitespace(rest.charAt(sp2))) sp2++;
        String mn = rest.substring(0, sp2).toLowerCase(), args = rest.substring(sp2).trim();
        int dot = mn.indexOf('.');
        if (dot > 0) { it.sz = mn.substring(dot + 1); mn = mn.substring(0, dot); }
        it.mn = mn; it.args = args;
        it.ops = splitOps(args);
        if (mn.equals("equ") || mn.equals("set") || mn.equals("=")) it.k = DEF;
        else if (mn.equals("dc") || mn.equals("dcb")) it.k = DATA;
        else if (isInstruction(mn)) it.k = INS;
        else it.k = DIR;
        return it;
    }

    private static List<String> splitOps(String a) {
        List<String> r = new ArrayList<String>();
        int depth = 0; boolean q = false; char qc = 0; int st = 0;
        for (int i = 0; i < a.length(); i++) {
            char ch = a.charAt(i);
            if (q) { if (ch == qc) q = false; continue; }
            if (ch == '\'' || ch == '"') { q = true; qc = ch; }
            else if (ch == '(') depth++;
            else if (ch == ')') depth--;
            else if (ch == ',' && depth == 0) { r.add(a.substring(st, i).trim()); st = i + 1; }
        }
        if (a.trim().length() > 0) r.add(a.substring(st).trim());
        return r;
    }

    private static final Set<String> MNEMS = new HashSet<String>(java.util.Arrays.asList((
        "move movea moveq lea pea clr tst cmp cmpa cmpi cmpm add adda addi addq addx sub suba subi subq subx neg negx not and andi or ori eor eori ext swap exg " +
        "btst bset bclr bchg lsl lsr asl asr rol ror roxl roxr mulu muls divu divs jmp jsr bsr bra rts rte rtr nop movem tas chk trap trapv stop reset link unlk abcd sbcd nbcd " +
        "bhi bls bcc bcs bne beq bvc bvs bpl bmi bge blt bgt ble bhs blo " +
        "dbf dbra dbt dbhi dbls dbcc dbcs dbne dbeq dbvc dbvs dbpl dbmi dbge dblt dbgt dble dbhs dblo " +
        "st sf shi sls scc scs sne seq svc svs spl smi sge slt sgt sle shs slo").split(" ")));

    private static boolean isInstruction(String mn) { return MNEMS.contains(mn); }

    private static boolean isLocal(String l) { return l.startsWith(".") || l.startsWith("@"); }

    // =====================================================================
    // 2. clasificación de etiquetas
    // =====================================================================
    private void classify() {
        String g = "_start";
        for (int i = 0; i < items.size(); i++) {
            It it = items.get(i);
            if (it.k != LABEL) continue;
            if (!isLocal(it.label)) g = it.label;
            int j = i + 1;
            while (j < items.size() && (items.get(j).k == BLANK || items.get(j).k == LABEL || items.get(j).k == DIR && (isPad(items.get(j).mn) || isCond(items.get(j)) || items.get(j).mn.equals("rept")))) j++;
            String name = isLocal(it.label) ? g + "__" + it.label.substring(1) : it.label;
            if (j < items.size() && items.get(j).k == DIR && (items.get(j).mn.equals("include") || items.get(j).mn.equals("incbin") || items.get(j).mn.equals("binclude"))) {
                dataLabels.add(name); dataType.put(name, "u8"); incData.add(name);
            } else if (j < items.size() && items.get(j).k == DATA) {
                dataLabels.add(name);
                dataType.put(name, dataElemAll(j));
                if (isJumpTable(items, j, it.label, g)) jumpTables.add(name);
            } else if (!isLocal(it.label)) codeLabels.add(name);
            else codeLabels.add(name);       // etiqueta local de código
        }
    }

    private static boolean isCond(It d) {
        if (d.k != DIR) return false;
        String m = d.mn;
        return m.equals("if") || m.equals("else") || m.equals("elseif") || m.equals("endif") || m.equals("ifdef") || m.equals("ifndef");
    }

    private static boolean isPad(String mn) { return mn.equals("even") || mn.equals("cnop") || mn.equals("align"); }

    private String dataElemAll(int j) {
        String ty = null;
        for (; j < items.size(); j++) {
            It d = items.get(j);
            if (d.k == BLANK || d.k == DIR && (isPad(d.mn) || isCond(d) || !d.mn.equals("include") && !d.mn.equals("incbin") && !d.mn.equals("binclude") && !d.mn.equals("//macro"))) continue;
            if (d.k != DATA) break;
            String e = dataElem(d);
            if (ty == null) ty = e; else if (!ty.equals(e)) return "u8";
        }
        return ty == null ? "u8" : ty;
    }

    private static String dataElem(It d) {
        if (d.mn.equals("dcb")) return "u8";
        return d.sz.equals("l") ? "u32" : d.sz.equals("w") ? "u16" : "u8";
    }

    private boolean isJumpTable(List<It> its, int j, String label, String g) {
        int n = 0;
        for (; j < its.size(); j++) {
            It d = its.get(j);
            if (d.k == BLANK || d.k == DIR && (isPad(d.mn) || isCond(d))) continue;
            if (d.k != DATA) break;
            if (!d.sz.equals("w") || d.ops.isEmpty()) return false;
            for (String o : d.ops) {
                int m = o.lastIndexOf('-');
                if (m <= 0) return false;
                String tbl = o.substring(m + 1).trim();
                if (!tbl.equals(label) && !(isLocal(label) && tbl.equals(label))) return false;
                n++;
            }
        }
        return n > 0;
    }

    // =====================================================================
    // 3. expresiones
    // =====================================================================
    private String mangle(String id) { return isLocal(id) ? curGlobal + "__" + id.substring(1) : id; }

    private boolean isLabel(String id) { String m = mangle(id); return codeLabels.contains(m) || dataLabels.contains(m); }

    /** Convierte una expresión de AS a C; las etiquetas pasan a ADDR(nombre). */
    private String cexpr(String e) {
        StringBuilder b = new StringBuilder();
        int i = 0, n = e.length();
        char prev = ' ';
        while (i < n) {
            char c = e.charAt(i);
            if (c == '$' && i + 1 < n && isHex(e.charAt(i + 1))) {
                int j = i + 1; while (j < n && isHex(e.charAt(j))) j++;
                b.append("0x").append(e, i + 1, j); i = j; prev = '0'; continue;
            }
            if (c == '%' && i + 1 < n && (e.charAt(i + 1) == '0' || e.charAt(i + 1) == '1') && "(+-*/&|^~<>= ,".indexOf(prev) >= 0) {
                int j = i + 1; while (j < n && (e.charAt(j) == '0' || e.charAt(j) == '1')) j++;
                b.append(Integer.parseInt(e.substring(i + 1, j), 2)); i = j; prev = '0'; continue;
            }
            if (Character.isDigit(c)) {
                int j = i; while (j < n && (Character.isLetterOrDigit(e.charAt(j)))) j++;
                String tok = e.substring(i, j);
                if (tok.matches("0[0-9]+")) tok = tok.replaceFirst("^0+(?=.)", "");
                b.append(tok); i = j; prev = '0'; continue;
            }
            if (c == '\'' || c == '"') {
                int j = e.indexOf(c, i + 1); if (j < 0) j = n - 1;
                b.append('\'').append(e, i + 1, j).append('\''); i = j + 1; prev = '0'; continue;
            }
            if (Character.isLetter(c) || c == '_' || c == '.' || c == '@') {
                int j = i + 1; while (j < n && (Character.isLetterOrDigit(e.charAt(j)) || e.charAt(j) == '_' || e.charAt(j) == '.' && j + 1 < n && Character.isLetter(e.charAt(j + 1)))) j++;
                String id = e.substring(i, j);
                if (id.indexOf('.') > 0) id = id.replace('.', '_');
                if (isLabel(id)) { String m = mangle(id); noteRef(m); b.append("ADDR(").append(m).append(')'); }
                else b.append(mangle(id));
                i = j; prev = 'a'; continue;
            }
            if (c == '=' && (i + 1 >= n || e.charAt(i + 1) != '=') && (i == 0 || "<>!=".indexOf(e.charAt(i - 1)) < 0)) { b.append("=="); i++; prev = '='; continue; }
            if (c == '<' && i + 1 < n && e.charAt(i + 1) == '>') { b.append("!="); i += 2; prev = '='; continue; }
            b.append(c); prev = c; i++;
        }
        return b.toString();
    }

    private static boolean isHex(char c) { return Character.digit(c, 16) >= 0; }

    private void noteRef(String name) {
        if (!codeLabels.contains(name) && !dataLabels.contains(name)) externals.add(name);
    }

    /** ¿La expresión es solo un nombre (etiqueta o constante)? */
    private static boolean isSimpleId(String e) { return e.matches("[A-Za-z_.@][A-Za-z0-9_.@]*"); }

    // =====================================================================
    // 4. operandos
    // =====================================================================
    private static int regNum(String s) {
        s = s.toLowerCase();
        if (s.equals("sp")) return 15;
        if (s.length() == 2 && (s.charAt(0) == 'd' || s.charAt(0) == 'a') && s.charAt(1) >= '0' && s.charAt(1) <= '7')
            return (s.charAt(0) == 'a' ? 8 : 0) + (s.charAt(1) - '0');
        return -1;
    }

    private static String rname(int r) { return (r < 8 ? "d" : "a") + (r & 7); }

    private Op parseOp(String t) {
        t = t.trim();
        Op o = new Op();
        String l = t.toLowerCase();
        if (t.startsWith("#")) { o.t = IMM; o.expr = t.substring(1).trim(); return o; }
        int r = regNum(l);
        if (r >= 0) { o.t = r < 8 ? DN : AN; o.reg = r; return o; }
        if (l.equals("sr") || l.equals("ccr") || l.equals("usp")) { o.t = SPEC; o.expr = l; return o; }
        if (l.matches("(d[0-7]|a[0-7]|sp)([-/](d[0-7]|a[0-7]|sp))+")) { o.t = LIST; o.expr = l; return o; }
        if (l.matches("\\((a[0-7]|sp)\\)\\+")) { o.t = POST; o.reg = regNum(l.substring(1, l.indexOf(')'))); return o; }
        if (l.matches("-\\((a[0-7]|sp)\\)")) { o.t = PRE; o.reg = regNum(l.substring(2, l.length() - 1)); return o; }
        if (l.matches("\\((a[0-7]|sp)\\)")) { o.t = IND; o.reg = regNum(l.substring(1, l.length() - 1)); return o; }
        String body = t;
        if (body.toLowerCase().endsWith(").w")) { o.absSize = 'w'; body = body.substring(0, body.length() - 2); }
        else if (body.toLowerCase().endsWith(").l")) { o.absSize = 'l'; body = body.substring(0, body.length() - 2); }
        if (body.endsWith(")")) {
            int depth = 0, open = -1;
            for (int i = body.length() - 1; i >= 0; i--) {
                char ch = body.charAt(i);
                if (ch == ')') depth++;
                else if (ch == '(') { depth--; if (depth == 0) { open = i; break; } }
            }
            if (open >= 0) {
                String prefix = body.substring(0, open).trim(), inner = body.substring(open + 1, body.length() - 1);
                List<String> parts = splitOps(inner);
                if (prefix.isEmpty()) {
                    if (parts.size() >= 2 && (regNum(parts.get(1)) >= 8 || parts.get(1).equalsIgnoreCase("pc"))) { prefix = parts.get(0); parts = parts.subList(1, parts.size()); }
                    else if (parts.size() >= 2 && (regNum(parts.get(0)) >= 8 || parts.get(0).equalsIgnoreCase("pc"))) { prefix = "0"; }
                    else { o.t = ABS; o.expr = inner; if (o.absSize == 0) o.absSize = 'l'; return o; }
                }
                String base = parts.get(0).toLowerCase();
                boolean pc = base.equals("pc");
                int br = regNum(base);
                if (pc || br >= 8) {
                    o.expr = prefix.isEmpty() ? "0" : prefix;
                    if (parts.size() == 1) { o.t = pc ? PCD : DISP; o.reg = pc ? 0 : br; return o; }
                    String ix = parts.get(1).toLowerCase();
                    o.idxL = ix.endsWith(".l");
                    String nm = ix.indexOf('.') > 0 ? ix.substring(0, ix.indexOf('.')) : ix;
                    int xr = regNum(nm);
                    if (xr >= 0) { o.t = pc ? PCI : IDX; o.reg = pc ? 0 : br; o.idx = xr; return o; }
                }
            }
        }
        o.t = ABS; o.expr = body; return o;
    }

    private static final class Fx { List<String> st; Fx(List<String> s) { st = s; } }

    private static String U(int sz, String x) { return sz == 1 ? "(u8)(" + x + ")" : sz == 2 ? "(u16)(" + x + ")" : "(u32)(" + x + ")"; }
    private static String S(int sz, String x) { return sz == 1 ? "(s8)(" + x + ")" : sz == 2 ? "(s16)(" + x + ")" : "(s32)(" + x + ")"; }
    private static String rd(int sz, String addr) { return "RD" + (sz == 1 ? "8" : sz == 2 ? "16" : "32") + "(" + addr + ")"; }
    private static String wrs(int sz, String addr, String v) { return "WR" + (sz == 1 ? "8" : sz == 2 ? "16" : "32") + "(" + addr + ", " + v + ");"; }
    private static int szOf(String sz, int def) { return sz.equals("b") ? 1 : sz.equals("w") ? 2 : sz.equals("l") ? 4 : def; }
    private static int inc(int sz, int reg) { return sz == 1 && reg == 15 ? 2 : sz; }

    private String idxExpr(Op o) {
        String r = rname(o.idx);
        return o.idxL ? r : "(u32)(s16)" + r;
    }

    /** Dirección efectiva en C; los efectos secundarios (pre-decremento) se añaden a st. */
    private String ea(Op o, int sz, List<String> st, List<String> post) {
        String an = rname(o.reg);
        switch (o.t) {
            case IND: return an;
            case POST: post.add(an + " += " + inc(sz, o.reg) + ";"); return an;
            case PRE: st.add(an + " -= " + inc(sz, o.reg) + ";"); return an;
            case DISP: return "(" + an + " + (" + cexpr(o.expr) + "))";
            case IDX: return "(" + an + " + (" + cexpr(o.expr) + ") + " + idxExpr(o) + ")";
            case PCD: return "(" + cexpr(o.expr) + ")";
            case PCI: return "((" + cexpr(o.expr) + ") + " + idxExpr(o) + ")";
            case ABS: {
                String e = cexpr(o.expr);
                if (isSimpleId(o.expr) && isLabel(o.expr)) return e;
                return o.absSize == 'w' ? "(u32)(s16)(" + e + ")" : "(u32)(" + e + ")";
            }
        }
        return null;
    }

    private boolean isMem(Op o) { return o.t >= IND && o.t <= ABS || o.t == PCD || o.t == PCI; }

    /** Evalúa un operando fuente; devuelve una expresión C (usa tmp si es memoria). */
    private String load(Op o, int sz, List<String> st, String tmp) {
        switch (o.t) {
            case DN: return sz == 4 ? rname(o.reg) : U(sz, rname(o.reg));
            case AN: return sz == 4 ? rname(o.reg) : U(sz, rname(o.reg));
            case IMM: {
                String e = cexpr(o.expr);
                if (isSimpleId(o.expr) && isLabel(o.expr)) return e;
                return sz == 4 ? "(u32)(" + e + ")" : U(sz, e);
            }
        }
        List<String> post = new ArrayList<String>();
        String a = ea(o, sz, st, post);
        st.add(tmp + " = " + rd(sz, a) + ";");
        st.addAll(post);
        return tmp;
    }

    /** Escribe val (ya del tamaño correcto) en el operando; para memoria addr es la dirección ya calculada. */
    private void store(Op o, int sz, String val, String addr, List<String> st) {
        switch (o.t) {
            case DN: {
                String r = rname(o.reg);
                if (sz == 4) st.add(r + " = " + val + ";");
                else if (sz == 2) st.add(r + " = (" + r + " & 0xFFFF0000u) | ((" + val + ") & 0xFFFFu);");
                else st.add(r + " = (" + r + " & 0xFFFFFF00u) | ((" + val + ") & 0xFFu);");
                return;
            }
            case AN: {
                String r = rname(o.reg);
                st.add(r + " = " + (sz == 2 ? "(u32)(s16)(" + val + ")" : val) + ";");
                return;
            }
        }
        st.add(wrs(sz, addr, val));
    }

    /** Para memoria calcula la dirección efectiva en t (con efectos); para registros devuelve null. */
    private String dstAddr(Op o, int sz, List<String> st) {
        if (!isMem(o)) return null;
        List<String> post = new ArrayList<String>();
        String a = ea(o, sz, st, post);
        if (post.isEmpty()) return a;
        st.add("t = " + a + ";");
        st.addAll(post);
        return "t";
    }

    private String dstRead(Op o, int sz, String addr) {
        if (o.t == DN || o.t == AN) return sz == 4 ? rname(o.reg) : U(sz, rname(o.reg));
        return rd(sz, addr);
    }

    // =====================================================================
    // 5. generación
    // =====================================================================
    private void emit() {
        out.append("// Generado por Ender Drive Tool Hack (convertidor ASM -> C).\n");
        out.append("// Traducción fiel: los registros del 68000 son variables globales y cada rutina es una función.\n");
        out.append("// Las líneas marcadas TODO no se pudieron traducir y quedan como comentario.\n\n");
        out.append("#include <genesis.h>\n\n");
        out.append("static u32 d0, d1, d2, d3, d4, d5, d6, d7, a0, a1, a2, a3, a4, a5, a6, a7;\n");
        out.append("static u32 s, t, r, fd, fs, fr;\n");
        out.append("#define RD8(a)  (*(volatile u8  *)(u32)(a))\n#define RD16(a) (*(volatile u16 *)(u32)(a))\n#define RD32(a) (*(volatile u32 *)(u32)(a))\n");
        out.append("#define WR8(a, v)  (*(volatile u8  *)(u32)(a) = (u8)(v))\n#define WR16(a, v) (*(volatile u16 *)(u32)(a) = (u16)(v))\n#define WR32(a, v) (*(volatile u32 *)(u32)(a) = (u32)(v))\n");
        out.append("#define ADDR(x) ((u32)(x))\n");
        out.append("static u32 asm_lsl(u32 v, u32 c, int bits) { c &= 63; if (c >= (u32)bits) return 0; return v << c; }\n");
        out.append("static u32 asm_lsr(u32 v, u32 c, int bits) { c &= 63; if (c >= (u32)bits) return 0; return v >> c; }\n");
        out.append("static u32 asm_asr(u32 v, u32 c, int bits) { c &= 63; s32 x = bits == 8 ? (s8)v : bits == 16 ? (s16)v : (s32)v; if (c >= (u32)bits) c = bits - 1; return (u32)(x >> c); }\n");
        out.append("static u32 asm_rol(u32 v, u32 c, int bits) { c %= bits; if (!c) return v; u32 m = bits == 32 ? 0xFFFFFFFFu : (1u << bits) - 1; v &= m; return ((v << c) | (v >> (bits - c))) & m; }\n");
        out.append("static u32 asm_ror(u32 v, u32 c, int bits) { c %= bits; if (!c) return v; u32 m = bits == 32 ? 0xFFFFFFFFu : (1u << bits) - 1; v &= m; return ((v >> c) | (v << (bits - c))) & m; }\n\n");

        // prototipos y datos
        StringBuilder proto = new StringBuilder();
        List<String> names = new ArrayList<String>(codeLabels);
        java.util.Collections.sort(names);
        for (String n : names) if (!n.contains("__")) proto.append("void ").append(n).append("(void);\n");
        List<String> dn = new ArrayList<String>(dataLabels);
        java.util.Collections.sort(dn);
        for (String n : dn)
            if (jumpTables.contains(n)) proto.append("extern void (* const ").append(n).append("_fn[])(void);\n");
            else proto.append("extern const ").append(dataType.get(n)).append(' ').append(n).append("[];\n");
        protoMark = out.length();
        out.append("/*PROTOS*/\n");

        // cuerpo
        pending = new StringBuilder();
        int i = 0;
        boolean inFunc = false;
        String funcName = null;
        boolean terminated = true;
        int lastCode = -1;
        while (i < items.size()) {
            It it = items.get(i);
            switch (it.k) {
                case BLANK:
                    if (!it.comment.isEmpty()) out.append(inFunc ? "\t" : "").append("// ").append(it.comment).append('\n');
                    else if (!inFunc) out.append('\n');
                    i++; break;
                case LABEL: {
                    String lab = it.label;
                    if (!isLocal(lab)) curGlobal = lab;
                    String name = isLocal(lab) ? curGlobal + "__" + lab.substring(1) : lab;
                    if (incData.contains(name)) { out.append("// ").append(lab).append(": datos binarios incluidos desde otro archivo\n"); i++; break; }
                    if (dataLabels.contains(name)) {
                        i = emitData(i, name, inFunc);
                        if (!inFunc) {}
                        break;
                    }
                    if (isLocal(lab)) {
                        if (!inFunc) { funcName = curGlobal; out.append("void ").append(funcName).append("(void)\n{\n"); inFunc = true; terminated = false; }
                        out.append("L_").append(lab.substring(1)).append(":;\n");
                        kind = "";
                    } else {
                        if (inFunc) { closeFunc(terminated, name); inFunc = false; }
                        funcName = lab;
                        out.append("\nvoid ").append(lab).append("(void)\n{\n");
                        inFunc = true; terminated = false; kind = "";
                    }
                    i++; break;
                }
                case DEF: emitDef(it); i++; break;
                case DIR: emitDir(it, inFunc); i++; break;
                case DATA:
                    out.append("\t// TODO datos dentro de código: ").append(it.raw.trim()).append('\n'); res.todo++;
                    i++; break;
                case INS: {
                    if (!inFunc) { funcName = "_code" + (lastCode--) * -1; curGlobal = funcName; out.append("\nvoid ").append(funcName).append("(void)\n{\n"); inFunc = true; terminated = false; kind = ""; }
                    terminated = emitIns(i, it);
                    i++; break;
                }
                default: i++;
            }
            // vaciar datos locales pendientes cuando se cierra la función
        }
        if (inFunc) closeFunc(terminated, null);
        out.append(pending);
        out.insert(protoMark + "/*PROTOS*/\n".length(), "");
        int p = out.indexOf("/*PROTOS*/\n");
        StringBuilder ex = new StringBuilder();
        List<String> en = new ArrayList<String>(externals);
        java.util.Collections.sort(en);
        for (String n : en) if (!n.contains("(") && n.matches("[A-Za-z_][A-Za-z0-9_]*")) ex.append("void ").append(n).append("(void);   // definida fuera de este archivo\n");
        out.replace(p, p + "/*PROTOS*/\n".length(), proto.toString() + "\n" + ex.toString());
    }

    private int protoMark;
    private StringBuilder pending;

    private void closeFunc(boolean terminated, String next) {
        if (!terminated && next != null) out.append("\t").append(next).append("();\n\treturn;\n");
        else if (!terminated) out.append("\t// (continúa sin terminar el archivo)\n");
        out.append("}\n");
        if (pending.length() > 0) { out.append(pending); pending.setLength(0); }
    }

    private void emitDef(It it) {
        String name = it.label;
        if (name == null || isLocal(name)) return;
        String e = it.args;
        if (it.mn.equals("=") || it.mn.equals("equ") || it.mn.equals("set")) e = it.args;
        if (it.mn.equals("set")) out.append("#undef ").append(name).append('\n');
        out.append("#define ").append(name).append(" (").append(cexpr(e)).append(")\n");
    }

    private void emitDir(It it, boolean inFunc) {
        String mn = it.mn, a = it.args;
        String pre = inFunc ? "" : "";
        if (mn.equals("if") && (a.contains("MOMPASS") || a.contains("*-") || a.startsWith("*"))) out.append("#if 0\t// comprobación solo del ensamblador\n");
        else if (mn.equals("if")) out.append("#if ").append(cexpr(a)).append('\n');
        else if (mn.equals("ifdef")) out.append("#ifdef ").append(a).append('\n');
        else if (mn.equals("ifndef")) out.append("#ifndef ").append(a).append('\n');
        else if (mn.equals("elseif")) out.append("#elif ").append(cexpr(a)).append('\n');
        else if (mn.equals("else")) out.append("#else\n");
        else if (mn.equals("endif")) out.append("#endif\n");
        else if (mn.equals("//macro")) { /* cuerpo de macro: se omite */ }
        else if (isPad(mn)) { /* relleno */ }
        else out.append(pre).append("// ").append(it.raw.trim()).append('\n');
    }

    // ---------- datos ----------
    private int emitData(int i, String name, boolean inFunc) {
        int j = i + 1;
        List<It> ds = new ArrayList<It>();
        int condDepth = 0;
        while (j < items.size()) {
            It d = items.get(j);
            if (d.k == BLANK || d.k == DIR && isPad(d.mn)) { j++; continue; }
            if (d.k == DATA) { ds.add(d); j++; continue; }
            if (d.k == DIR && isCond(d)) {
                // las condicionales solo pertenecen a los datos si siguen más datos dentro o después
                int k = j + 1;
                while (k < items.size() && (items.get(k).k == BLANK || items.get(k).k == DIR && (isPad(items.get(k).mn) || isCond(items.get(k)) || items.get(k).mn.equals("rept")))) k++;
                boolean more = k < items.size() && items.get(k).k == DATA;
                if (!more && condDepth == 0 && !d.mn.equals("endif")) break;
                if (!more && condDepth == 0) break;
                if (d.mn.equals("if") || d.mn.equals("ifdef") || d.mn.equals("ifndef")) condDepth++;
                else if (d.mn.equals("endif")) condDepth--;
                ds.add(d); j++; continue;
            }
            if (d.k == DIR && !d.mn.equals("include") && !d.mn.equals("incbin") && !d.mn.equals("binclude") && condDepth > 0) { j++; continue; }
            if (d.k == LABEL && ds.isEmpty()) { j++; continue; }
            break;
        }
        StringBuilder b = new StringBuilder();
        if (jumpTables.contains(name)) {
            b.append("void (* const ").append(name).append("_fn[])(void) = {\n");
            for (It d : ds) { if (d.k == DIR) { emitDirInto(b, d); continue; } for (String o : d.ops) {
                String tgt = o.substring(0, o.lastIndexOf('-')).trim();
                b.append("\t").append(mangle(tgt)).append(",\n");
                if (isLocal(tgt)) b.append("\t// TODO: destino local, mover a función global\n");
            } }
            b.append("};\n");
        } else {
            String ty = dataType.get(name);
            boolean same = true;
            b.append("const ").append(ty).append(' ').append(name).append("[] = {\n");
            for (It d : ds) {
                if (d.k == DIR) { emitDirInto(b, d); continue; }
                if (d.mn.equals("dcb")) {
                    Long cnt = d.ops.size() == 2 ? literal(d.ops.get(0)) : null;
                    if (cnt == null || cnt > 4096) { b.append("\t// TODO dcb ").append(d.args).append('\n'); res.todo++; continue; }
                    b.append('\t');
                    String v = cexpr(d.ops.get(1));
                    for (int q = 0; q < cnt; q++) b.append(q > 0 ? ", " : "").append(v);
                    b.append(",\n");
                    continue;
                }
                b.append('\t');
                String sep = "";
                for (String o : d.ops) {
                    for (String v : dataValues(o, ty, dataElem(d))) { b.append(sep).append(v); sep = ", "; }
                }
                b.append(",\n");
            }
            b.append("};\n");
        }
        if (inFunc) pending.append(b); else out.append('\n').append(b);
        return j;
    }

    private void emitDirInto(StringBuilder b, It d) {
        StringBuilder save = new StringBuilder(out);
        int mark = out.length();
        emitDir(d, false);
        b.append(out, mark, out.length());
        out.setLength(mark);
    }

    private List<String> dataValues(String o, String targetTy, String srcTy) {
        List<String> r = new ArrayList<String>();
        if (o.startsWith("\"") && o.endsWith("\"") && o.length() >= 2) {
            for (char c : o.substring(1, o.length() - 1).toCharArray()) r.add(String.valueOf((int) c));
            return r;
        }
        String e = cexpr(o);
        if (targetTy.equals(srcTy)) { r.add(e); return r; }
        if (e.contains("ADDR(")) { r.add("0 /* TODO: dirección de " + o + " (tamaños mezclados) */"); res.todo++; return r; }
        // tamaños mezclados: partir en bytes
        int bytes = srcTy.equals("u32") ? 4 : srcTy.equals("u16") ? 2 : 1;
        for (int k = bytes - 1; k >= 0; k--) r.add("(u8)(((" + e + ") >> " + (k * 8) + ") & 0xFF)");
        return r;
    }

    // =====================================================================
    // 6. instrucciones
    // =====================================================================
    private static final Set<String> SETTERS = new HashSet<String>(java.util.Arrays.asList((
        "move moveq clr tst cmp cmpa cmpi cmpm add addi addq addx sub subi subq subx neg negx not and andi or ori eor eori ext swap btst bset bclr bchg " +
        "lsl lsr asl asr rol ror roxl roxr mulu muls divu divs tas").split(" ")));
    private static final Set<String> CONSUMERS = new HashSet<String>(java.util.Arrays.asList((
        "bhi bls bcc bcs bne beq bvc bvs bpl bmi bge blt bgt ble bhs blo st sf shi sls scc scs sne seq svc svs spl smi sge slt sgt sle shs slo").split(" ")));

    private boolean flagsNeeded(int idx) {
        for (int j = idx + 1; j < items.size(); j++) {
            It it = items.get(j);
            if (it.k == INS) {
                if (CONSUMERS.contains(it.mn)) return true;
                if (SETTERS.contains(it.mn)) return false;
                if (it.mn.equals("bra") || it.mn.equals("jmp") || it.mn.equals("rts") || it.mn.equals("rte") || it.mn.equals("bsr") || it.mn.equals("jsr")) return false;
            } else if (it.k == LABEL && !isLocal(it.label)) return false;
        }
        return false;
    }

    private void line(List<String> st, It it) {
        res.ins++;
        if (st.size() == 1) out.append("\t").append(st.get(0)).append("\t// ").append(oneLine(it)).append('\n');
        else {
            out.append("\t// ").append(oneLine(it)).append('\n');
            for (String s : st) out.append("\t").append(s).append('\n');
        }
    }

    private static String oneLine(It it) {
        String m = it.mn + (it.sz.isEmpty() ? "" : "." + it.sz);
        return m + (it.args.isEmpty() ? "" : " " + it.args);
    }

    private void todo(It it, String why) {
        res.ins++; res.todo++;
        String m = it.mn + (it.sz.isEmpty() ? "" : "." + it.sz);
        Integer c = res.unsupported.get(it.mn);
        res.unsupported.put(it.mn, c == null ? 1 : c + 1);
        out.append("\t// TODO ").append(why).append(": ").append(oneLine(it)).append('\n');
        kind = "";
    }

    /** Traduce una instrucción; devuelve true si el flujo termina aquí (no sigue a la siguiente). */
    private boolean emitIns(int idx, It it) {
        String mn = it.mn;
        List<String> st = new ArrayList<String>();
        int sz = szOf(it.sz, 2);
        boolean needFl = flagsNeeded(idx);
        List<Op> ops = new ArrayList<Op>();
        for (String o : it.ops) ops.add(parseOp(o));
        try {
            // ---- saltos y llamadas ----
            if (mn.equals("rts") || mn.equals("rte") || mn.equals("rtr")) {
                out.append("\treturn;\t// ").append(mn).append('\n'); res.ins++; res.ok++; return true;
            }
            if (mn.equals("nop")) { out.append("\t;\t// nop\n"); res.ins++; res.ok++; return false; }
            if (mn.equals("bra") || mn.equals("bsr") || mn.equals("jmp") || mn.equals("jsr")) {
                boolean call = mn.equals("bsr") || mn.equals("jsr");
                String code = jumpCode(ops.get(0), call, it);
                if (code == null) { todo(it, "destino no soportado"); return mn.equals("bra") || mn.equals("jmp"); }
                line(java.util.Arrays.asList(code.split("\n")), it);
                res.ok++;
                if (call) { kind = ""; return false; }
                return !code.startsWith("goto") && true || true;
            }
            if (CONSUMERS.contains(mn) && mn.startsWith("b")) {
                String cc = mn.substring(1);
                String cond = cond(cc, it);
                Op t = ops.get(0);
                String jc = jumpCode(t, false, it);
                if (jc == null) { todo(it, "destino no soportado"); return false; }
                res.ins++; res.ok++;
                out.append("\tif (").append(cond).append(") ").append(jc.startsWith("goto") ? jc : "{ " + jc.replace("\n", " ") + " }").append("\t// ").append(oneLine(it)).append('\n');
                return false;
            }
            if (mn.startsWith("db")) {
                String cc = mn.substring(2);
                if (!(cc.equals("f") || cc.equals("ra"))) { todo(it, "dbcc no soportado"); return false; }
                Op dn = ops.get(0);
                String r = rname(dn.reg);
                String tgt = ops.get(1).expr.isEmpty() ? it.ops.get(1) : ops.get(1).expr;
                if (tgt.indexOf('.') > 0) { todo(it, "dbf a etiqueta local de otra rutina"); return false; }
                st.add(r + " = (" + r + " & 0xFFFF0000u) | ((" + r + " - 1) & 0xFFFFu);");
                if (isLocal(tgt)) st.add("if ((u16)" + r + " != 0xFFFF) goto L_" + tgt.substring(1) + ";");
                else { if (!codeLabels.contains(tgt)) externals.add(tgt); st.add("if ((u16)" + r + " != 0xFFFF) { " + tgt + "(); return; }"); }
                line(st, it); res.ok++; return false;
            }
            if (mn.length() >= 2 && (mn.charAt(0) == 's') && CONSUMERS.contains(mn)) {
                String cc = mn.substring(1);
                String c = cond(cc, it);
                String addr = dstAddr(ops.get(0), 1, st);
                store(ops.get(0), 1, "(" + c + ") ? 0xFF : 0", addr, st);
                line(st, it); res.ok++; return false;
            }
        } catch (RuntimeException ex) {
            todo(it, "error: " + ex.getMessage());
            return false;
        }

        boolean done = false;
        try { done = translateData(idx, it, ops, sz, needFl, st); }
        catch (RuntimeException ex) { st.clear(); done = false; }
        if (!done) { todo(it, "instrucción no soportada"); return false; }
        line(st, it);
        res.ok++;
        return false;
    }

    private String jumpCode(Op o, boolean call, It it) {
        String tail = call ? "" : "\nreturn;";
        if (o.t == ABS && isSimpleId(o.expr)) {
            String id = o.expr;
            if (id.indexOf('.') > 0) return null;
            if (isLocal(id)) {
                if (call) return null;
                return "goto L_" + id.substring(1) + ";";
            }
            if (!codeLabels.contains(id)) externals.add(id);
            return id + "();" + tail;
        }
        if (o.t == PCD && isSimpleId(o.expr) && !isLocal(o.expr)) { if (!codeLabels.contains(o.expr)) externals.add(o.expr); return o.expr + "();" + tail; }
        if (o.t == IND) return "((void (*)(void))" + rname(o.reg) + ")();" + tail;
        if (o.t == PCI && jumpTables.contains(mangle(o.expr))) {
            return mangle(o.expr) + "_fn[(u16)" + rname(o.idx) + " / 2]();" + tail;
        }
        return null;
    }

    // ---------- condiciones ----------
    private String cond(String cc, It it) {
        String sw = kind;
        int sz = kindSz;
        if (cc.equals("hs")) cc = "cc";
        if (cc.equals("lo")) cc = "cs";
        String c = null;
        if (sw.equals("CMP")) {
            String d = "fd", s2 = "fs";
            String diff = S(sz, "fd - fs");
            if (cc.equals("eq")) c = "fd == fs"; else if (cc.equals("ne")) c = "fd != fs";
            else if (cc.equals("hi")) c = "fd > fs"; else if (cc.equals("ls")) c = "fd <= fs";
            else if (cc.equals("cc")) c = "fd >= fs"; else if (cc.equals("cs")) c = "fd < fs";
            else if (cc.equals("lt")) c = S(sz, "fd") + " < " + S(sz, "fs"); else if (cc.equals("ge")) c = S(sz, "fd") + " >= " + S(sz, "fs");
            else if (cc.equals("gt")) c = S(sz, "fd") + " > " + S(sz, "fs"); else if (cc.equals("le")) c = S(sz, "fd") + " <= " + S(sz, "fs");
            else if (cc.equals("mi")) c = diff + " < 0"; else if (cc.equals("pl")) c = diff + " >= 0";
        } else if (sw.equals("RES") || sw.equals("ADD") || sw.equals("SHIFT")) {
            String fr = U(sz, "fr");
            if (cc.equals("eq")) c = fr + " == 0"; else if (cc.equals("ne")) c = fr + " != 0";
            else if (cc.equals("mi")) c = S(sz, "fr") + " < 0"; else if (cc.equals("pl")) c = S(sz, "fr") + " >= 0";
            else if (sw.equals("RES")) {
                if (cc.equals("lt")) c = S(sz, "fr") + " < 0"; else if (cc.equals("ge")) c = S(sz, "fr") + " >= 0";
                else if (cc.equals("gt")) c = S(sz, "fr") + " > 0"; else if (cc.equals("le")) c = S(sz, "fr") + " <= 0";
                else if (cc.equals("hi")) c = fr + " != 0"; else if (cc.equals("ls")) c = fr + " == 0";
                else if (cc.equals("cs") || cc.equals("vs")) c = "0"; else if (cc.equals("cc") || cc.equals("vc")) c = "1";
            } else if (sw.equals("ADD")) {
                String a = U(sz, "fr"), b = U(sz, "fs");
                if (cc.equals("cs")) c = a + " < " + b; else if (cc.equals("cc")) c = a + " >= " + b;
                else if (cc.equals("hi")) c = a + " >= " + b + " && " + a + " != 0"; else if (cc.equals("ls")) c = a + " < " + b + " || " + a + " == 0";
            }
        } else if (sw.equals("BIT")) {
            if (cc.equals("eq")) c = "fr == 0"; else if (cc.equals("ne")) c = "fr != 0";
        }
        if (cc.equals("t")) c = "1"; if (cc.equals("f")) c = "0";
        if (c == null) { res.flagTodo++; return "0 /* TODO: flags no determinados para " + cc + " */"; }
        return c;
    }

    // ---------- instrucciones con datos ----------
    private boolean translateData(int idx, It it, List<Op> ops, int sz, boolean needFl, List<String> st) {
        String mn = it.mn;
        int n = ops.size();
        if (mn.equals("move") || mn.equals("movea")) {
            if (n != 2) return false;
            Op s = ops.get(0), d = ops.get(1);
            if (s.t == SPEC || d.t == SPEC) return false;
            // idioma de tabla de saltos: move.w T(pc,dN.w),dM
            if (s.t == PCI && jumpTables.contains(mangle(s.expr)) && d.t == DN) {
                String dm = rname(d.reg);
                st.add(dm + " = (" + dm + " & 0xFFFF0000u) | (u16)" + rname(s.idx) + ";  /* índice de la tabla de saltos " + mangle(s.expr) + " */");
                kind = ""; return true;
            }
            if (d.t == AN) sz = Math.max(2, sz == 1 ? 2 : sz);
            String v = load(s, sz, st, "s");
            if (d.t == AN) { String dv = sz == 2 ? "(u32)(s16)(" + v + ")" : v; st.add(rname(d.reg) + " = " + dv + ";"); kind = ""; return true; }
            String a = dstAddr(d, sz, st);
            if (needFl && !mn.equals("movea")) st.add("fr = " + v + ";");
            store(d, sz, v, a, st);
            if (needFl) { kind = "RES"; kindSz = sz; } else kind = "";
            return true;
        }
        if (mn.equals("moveq")) {
            Op d = ops.get(1);
            String v = "(u32)(s32)(s8)(" + cexpr(ops.get(0).expr) + ")";
            Long lit = literal(ops.get(0).expr);
            if (lit != null) v = String.format("0x%08Xu", (long) (byte) (long) lit & 0xFFFFFFFFL);
            st.add(rname(d.reg) + " = " + v + ";");
            if (needFl) { st.add("fr = " + rname(d.reg) + ";"); kind = "RES"; kindSz = 4; } else kind = "";
            return true;
        }
        if (mn.equals("lea")) {
            Op s = ops.get(0), d = ops.get(1);
            List<String> post = new ArrayList<String>();
            String a = ea(s, 4, st, post);
            if (s.t == IMM || a == null) return false;
            st.add(rname(d.reg) + " = " + a + ";");
            return true;
        }
        if (mn.equals("pea")) {
            List<String> post = new ArrayList<String>();
            String a = ea(ops.get(0), 4, st, post);
            if (a == null) return false;
            st.add("a7 -= 4;"); st.add("WR32(a7, " + a + ");");
            return true;
        }
        if (mn.equals("clr")) {
            Op d = ops.get(0);
            String a = dstAddr(d, sz, st);
            store(d, sz, "0", a, st);
            if (needFl) { st.add("fr = 0;"); kind = "RES"; kindSz = sz; } else kind = "";
            return true;
        }
        if (mn.equals("tst")) {
            Op s = ops.get(0);
            String v = load(s, sz, st, "s");
            if (needFl) { st.add("fr = " + v + ";"); kind = "RES"; kindSz = sz; } else kind = "";
            if (st.isEmpty()) st.add(";");
            return true;
        }
        if (mn.equals("cmp") || mn.equals("cmpi") || mn.equals("cmpa")) {
            Op s = ops.get(0), d = ops.get(1);
            if (mn.equals("cmpa")) sz = sz == 2 ? 2 : 4;
            String v = load(s, sz, st, "s");
            if (mn.equals("cmpa") && sz == 2) v = "(u32)(s16)(" + v + ")";
            List<String> post = new ArrayList<String>();
            String dv;
            if (isMem(d)) { String a = ea(d, sz, st, post); st.add("t = " + rd(sz, a) + ";"); st.addAll(post); dv = "t"; }
            else dv = mn.equals("cmpa") ? rname(d.reg) : load(d, sz, st, "t");
            int ksz = mn.equals("cmpa") ? 4 : sz;
            st.add("fs = " + v + ";"); st.add("fd = " + dv + ";");
            kind = "CMP"; kindSz = ksz;
            return true;
        }
        if (mn.equals("cmpm")) return false;
        if (mn.equals("add") || mn.equals("addi") || mn.equals("addq") || mn.equals("sub") || mn.equals("subi") || mn.equals("subq")
            || mn.equals("adda") || mn.equals("suba")) return alu(it, ops, sz, needFl, st);
        if (mn.equals("and") || mn.equals("andi") || mn.equals("or") || mn.equals("ori") || mn.equals("eor") || mn.equals("eori")) {
            Op s = ops.get(0), d = ops.get(1);
            if (s.t == SPEC || d.t == SPEC) return false;
            String op = mn.startsWith("and") ? "&" : mn.startsWith("or") ? "|" : "^";
            String v = load(s, sz, st, "s");
            String a = dstAddr(d, sz, st);
            String dv = dstRead(d, sz, a);
            st.add("r = " + U(sz, dv + " " + op + " " + v) + ";");
            store(d, sz, "r", a, st);
            if (needFl) { st.add("fr = r;"); kind = "RES"; kindSz = sz; } else kind = "";
            return true;
        }
        if (mn.equals("neg") || mn.equals("not")) {
            Op d = ops.get(0);
            String a = dstAddr(d, sz, st);
            String dv = dstRead(d, sz, a);
            if (mn.equals("neg")) {
                st.add("fs = " + dv + ";"); st.add("fd = 0;"); st.add("r = " + U(sz, "fd - fs") + ";");
                store(d, sz, "r", a, st); kind = "CMP"; kindSz = sz;
            } else {
                st.add("r = " + U(sz, "~" + dv) + ";");
                store(d, sz, "r", a, st);
                if (needFl) { st.add("fr = r;"); kind = "RES"; kindSz = sz; } else kind = "";
            }
            return true;
        }
        if (mn.equals("ext")) {
            String r = rname(ops.get(0).reg);
            if (sz == 4) st.add(r + " = (u32)(s32)(s16)" + r + ";");
            else st.add(r + " = (" + r + " & 0xFFFF0000u) | (u16)(s16)(s8)" + r + ";");
            if (needFl) { st.add("fr = " + r + ";"); kind = "RES"; kindSz = sz == 4 ? 4 : 2; } else kind = "";
            return true;
        }
        if (mn.equals("swap")) {
            String r = rname(ops.get(0).reg);
            st.add(r + " = (" + r + " << 16) | (" + r + " >> 16);");
            if (needFl) { st.add("fr = " + r + ";"); kind = "RES"; kindSz = 4; } else kind = "";
            return true;
        }
        if (mn.equals("exg")) {
            String a = rname(ops.get(0).reg), b = rname(ops.get(1).reg);
            st.add("t = " + a + "; " + a + " = " + b + "; " + b + " = t;");
            return true;
        }
        if (mn.equals("btst") || mn.equals("bset") || mn.equals("bclr") || mn.equals("bchg")) {
            Op b = ops.get(0), d = ops.get(1);
            boolean reg = d.t == DN;
            int dsz = reg ? 4 : 1;
            String mask = reg ? "31" : "7";
            String bit = b.t == IMM ? "(" + cexpr(b.expr) + ")" : rname(b.reg);
            String a = reg ? null : dstAddr(d, 1, st);
            String dv = reg ? rname(d.reg) : rd(1, a);
            st.add("s = (" + bit + ") & " + mask + ";");
            st.add("fr = (" + dv + " >> s) & 1;");
            if (!mn.equals("btst")) {
                String nv = mn.equals("bset") ? dv + " | (1u << s)" : mn.equals("bclr") ? dv + " & ~(1u << s)" : dv + " ^ (1u << s)";
                store(d, dsz, "(" + nv + ")", a, st);
            }
            kind = "BIT"; kindSz = 4;
            return true;
        }
        if (mn.equals("lsl") || mn.equals("lsr") || mn.equals("asl") || mn.equals("asr") || mn.equals("rol") || mn.equals("ror")) {
            String fn = mn.equals("lsl") || mn.equals("asl") ? "asm_lsl" : mn.equals("lsr") ? "asm_lsr" : mn.equals("asr") ? "asm_asr" : mn.equals("rol") ? "asm_rol" : "asm_ror";
            Op d, c;
            if (n == 1) { d = ops.get(0); c = null; } else { c = ops.get(0); d = ops.get(1); }
            String cnt = c == null ? "1" : c.t == IMM ? "(" + cexpr(c.expr) + ")" : rname(c.reg);
            String a = dstAddr(d, sz, st);
            String dv = dstRead(d, sz, a);
            st.add("r = " + U(sz, fn + "(" + dv + ", " + cnt + ", " + sz * 8 + ")") + ";");
            store(d, sz, "r", a, st);
            if (needFl) { st.add("fr = r;"); kind = "SHIFT"; kindSz = sz; } else kind = "";
            return true;
        }
        if (mn.equals("mulu") || mn.equals("muls")) {
            Op s = ops.get(0), d = ops.get(1);
            String v = load(s, 2, st, "s");
            String r = rname(d.reg);
            if (mn.equals("mulu")) st.add(r + " = (u32)(u16)(" + v + ") * (u32)(u16)" + r + ";");
            else st.add(r + " = (u32)((s32)(s16)(" + v + ") * (s32)(s16)" + r + ");");
            if (needFl) { st.add("fr = " + r + ";"); kind = "RES"; kindSz = 4; } else kind = "";
            return true;
        }
        if (mn.equals("divu") || mn.equals("divs")) {
            Op s = ops.get(0), d = ops.get(1);
            String v = load(s, 2, st, "s");
            String r = rname(d.reg);
            st.add("s = " + v + ";");
            if (mn.equals("divu")) st.add("if ((u16)s) { t = " + r + " / (u16)s; " + r + " = ((" + r + " % (u16)s) << 16) | (t & 0xFFFF); }");
            else st.add("if ((s16)s) { t = (u32)((s32)" + r + " / (s16)s); " + r + " = (((u32)((s32)" + r + " % (s16)s)) << 16) | (t & 0xFFFF); }");
            if (needFl) { st.add("fr = " + r + ";"); kind = "RES"; kindSz = 2; } else kind = "";
            return true;
        }
        if (mn.equals("movem")) return movem(it, ops, sz, st);
        return false;
    }

    /** Valor si la expresión es un número literal (decimal o $hex, con signo). */
    private static Long literal(String e) {
        e = e.trim();
        boolean neg = e.startsWith("-");
        if (neg) e = e.substring(1).trim();
        try {
            long v;
            if (e.startsWith("$")) v = Long.parseLong(e.substring(1), 16);
            else if (e.matches("[0-9]+")) v = Long.parseLong(e);
            else return null;
            return neg ? -v : v;
        } catch (NumberFormatException x) { return null; }
    }

    private boolean alu(It it, List<Op> ops, int sz, boolean needFl, List<String> st) {
        String mn = it.mn;
        Op s = ops.get(0), d = ops.get(1);
        boolean sub = mn.startsWith("sub");
        boolean toA = mn.equals("adda") || mn.equals("suba") || d.t == AN;
        if (s.t == SPEC || d.t == SPEC) return false;
        if (toA) {
            String v = load(s, sz == 4 ? 4 : 2, st, "s");
            String sv = sz == 2 || mn.equals("adda") && sz != 4 ? "(u32)(s16)(" + v + ")" : v;
            if (mn.equals("addq") || mn.equals("subq")) sv = v;
            if (mn.equals("adda") || mn.equals("suba")) { if (sz == 4) sv = v; else sv = "(u32)(s16)(" + v + ")"; }
            else if (sz == 2 && !mn.endsWith("q")) sv = "(u32)(s16)(" + v + ")";
            st.add(rname(d.reg) + (sub ? " -= " : " += ") + sv + ";");
            kind = "";
            return true;
        }
        String v = load(s, sz, st, "s");
        String a = dstAddr(d, sz, st);
        String dv = dstRead(d, sz, a);
        if (!needFl) {
            store(d, sz, U(sz, dv + (sub ? " - " : " + ") + v), a, st);
            kind = "";
            return true;
        }
        if (sub) {
            st.add("fs = " + v + ";"); st.add("fd = " + dv + ";"); st.add("r = " + U(sz, "fd - fs") + ";");
            store(d, sz, "r", a, st); kind = "CMP"; kindSz = sz;
        } else {
            st.add("fs = " + v + ";"); st.add("r = " + U(sz, dv + " + fs") + ";");
            store(d, sz, "r", a, st); st.add("fr = r;"); kind = "ADD"; kindSz = sz;
        }
        return true;
    }

    private boolean movem(It it, List<Op> ops, int sz, List<String> st) {
        if (sz != 2 && sz != 4) return false;
        Op a = ops.get(0), b = ops.get(1);
        boolean toMem = a.t == LIST || a.t == DN || a.t == AN;
        Op list = toMem ? a : b, mem = toMem ? b : a;
        List<Integer> regs = new ArrayList<Integer>();
        if (list.t == LIST) {
            for (String part : list.expr.split("/")) {
                if (part.contains("-")) {
                    String[] p = part.split("-");
                    int x = regNum(p[0]), y = regNum(p[1]);
                    for (int k = x; k <= y; k++) regs.add(k);
                } else regs.add(regNum(part));
            }
        } else regs.add(list.reg);
        java.util.Collections.sort(regs);
        int cnt = regs.size();
        String m = rname(mem.reg);
        String base;
        List<String> post = new ArrayList<String>();
        if (toMem && mem.t == PRE) { st.add(m + " -= " + cnt * sz + ";"); base = m; }
        else if (!toMem && mem.t == POST) { st.add("t = " + m + ";"); base = "t"; st.add(m + " += " + cnt * sz + ";"); }
        else { String e = ea(mem, sz, st, post); if (e == null) return false; st.add("t = " + e + ";"); base = "t"; }
        for (int k = 0; k < cnt; k++) {
            String r = rname(regs.get(k)), addr = base + " + " + (k * sz);
            if (toMem) st.add(wrs(sz, addr, sz == 2 ? "(u16)" + r : r));
            else st.add(r + " = " + (sz == 2 ? "(u32)(s16)" + rd(2, addr) : rd(4, addr)) + ";");
        }
        st.addAll(post);
        return true;
    }
}
