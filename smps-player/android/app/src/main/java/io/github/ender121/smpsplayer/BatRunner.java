package io.github.ender121.smpsplayer;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Intérprete mínimo de archivos .bat para compilar disassemblies sin Windows.
 * Entiende lo habitual de los build.bat: ECHO, REM, SET, CD, IF EXIST/ERRORLEVEL/==, GOTO, CALL,
 * &&, ||, &, redirecciones, DEL/COPY/MOVE/MKDIR, PAUSE (ignorado). Los programas .exe se
 * traducen con {@link Tools} (lua.exe, asw.exe, p2bin.exe...) a ejecutables nativos del teléfono.
 */
public class BatRunner {
    public interface Tools {
        /** Ruta nativa para un programa de PC (nombre sin ruta ni .exe, en minúsculas) o null. */
        String resolve(String name);
    }
    public interface Log { void line(String s); }

    /** Ejecuta un .py con el Python de la APK y devuelve su código de salida. */
    public interface Script { int run(File script, List<String> args, File cwd); }
    private Script python;
    public void setPython(Script s) { python = s; }

    private final Tools tools;
    private final Log log;
    private final Map<String, String> env = new HashMap<String, String>();
    private final Map<String, String> procEnv;
    private File cwd;
    private volatile boolean cancel;
    private volatile Process current;
    private boolean echo = true;
    private int errorlevel;
    private boolean exited;
    private final List<File> dirStack = new ArrayList<File>();

    public BatRunner(Tools tools, Map<String, String> procEnv, Log log) {
        this.tools = tools; this.procEnv = procEnv; this.log = log;
    }

    public void cancel() { cancel = true; Process p = current; if (p != null) p.destroy(); }
    public int errorLevel() { return errorlevel; }

    /** Ejecuta el .bat con su carpeta como directorio actual. Devuelve el ERRORLEVEL final. */
    public int run(File bat, String... args) throws IOException {
        cwd = bat.getAbsoluteFile().getParentFile();
        runFile(bat, args, 0);
        return errorlevel;
    }

    private void runFile(File bat, String[] args, int depth) throws IOException {
        if (depth > 8) { log.line("CALL demasiado anidado"); errorlevel = 1; return; }
        List<String> lines = readLines(bat);
        Map<String, Integer> labels = new HashMap<String, Integer>();
        for (int i = 0; i < lines.size(); i++) {
            String t = lines.get(i).trim();
            if (t.startsWith(":") && !t.startsWith("::") && t.length() > 1) {
                String n = t.substring(1).trim().split("\\s+")[0].toLowerCase(Locale.ROOT);
                if (!labels.containsKey(n)) labels.put(n, i);
            }
        }
        int steps = 0;
        for (int i = 0; i < lines.size() && !cancel && !exited; i++) {
            if (++steps > 200000) { log.line("Demasiadas instrucciones (¿bucle infinito?)"); errorlevel = 1; return; }
            String line = lines.get(i).trim();
            if (line.isEmpty() || line.startsWith(":")) continue;
            String go = execLine(line, bat, args, depth);
            if (go != null) {
                if (go.equals(":eof")) return;
                Integer to = labels.get(go);
                if (to == null) { log.line("No existe la etiqueta :" + go); errorlevel = 1; return; }
                i = to;
            }
        }
    }

    private static List<String> readLines(File f) throws IOException {
        List<String> r = new ArrayList<String>();
        BufferedReader br = new BufferedReader(new InputStreamReader(new java.io.FileInputStream(f), Charset.forName("ISO-8859-1")));
        try { String s; while ((s = br.readLine()) != null) r.add(s); } finally { br.close(); }
        return r;
    }

    /** Ejecuta una línea (con operadores). Devuelve etiqueta de GOTO o null. */
    private String execLine(String line, File bat, String[] args, int depth) throws IOException {
        while (line.startsWith("@")) line = line.substring(1).trim();
        if (line.isEmpty()) return null;
        // IF/FOR consumen el resto de la línea ellos mismos; REM descarta todo.
        List<String> parts = new ArrayList<String>();
        List<String> ops = new ArrayList<String>();
        splitOps(line, parts, ops);
        String goTo = null;
        for (int k = 0; k < parts.size(); k++) {
            if (k > 0) {
                String op = ops.get(k - 1);
                if (op.equals("&&") && errorlevel != 0) continue;
                if (op.equals("||") && errorlevel == 0) continue;
            }
            String r = execCmd(parts.get(k).trim(), bat, args, depth);
            if (r != null) { goTo = r; break; }
            if (cancel || exited) break;
        }
        return goTo;
    }

    private static void splitOps(String s, List<String> parts, List<String> ops) {
        boolean q = false; int start = 0;
        String low = s.toLowerCase(Locale.ROOT).trim();
        if (low.startsWith("rem ") || low.equals("rem") || low.startsWith("::")) { parts.add(s); return; }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') q = !q;
            if (q) continue;
            if (c == '&' && i + 1 < s.length() && s.charAt(i + 1) == '&') {
                parts.add(s.substring(start, i)); ops.add("&&"); i++; start = i + 1;
            } else if (c == '|' && i + 1 < s.length() && s.charAt(i + 1) == '|') {
                parts.add(s.substring(start, i)); ops.add("||"); i++; start = i + 1;
            } else if (c == '&') {
                parts.add(s.substring(start, i)); ops.add("&"); start = i + 1;
            }
            // Un IF ya trae su propio comando: no cortamos más allá de los operadores normales.
        }
        parts.add(s.substring(start));
    }

    private String expand(String s, File bat, String[] args) {
        StringBuilder o = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '%') { o.append(c); continue; }
            if (i + 1 < s.length() && s.charAt(i + 1) == '%') { o.append('%'); i++; continue; }
            if (i + 1 < s.length()) {
                char n = s.charAt(i + 1);
                if (n >= '0' && n <= '9') {
                    int idx = n - '0';
                    o.append(idx == 0 ? bat.getPath() : (idx - 1 < args.length ? args[idx - 1] : ""));
                    i++; continue;
                }
                if (n == '~') {
                    int j = i + 2;
                    while (j < s.length() && Character.isLetter(s.charAt(j))) j++;
                    if (j < s.length() && Character.isDigit(s.charAt(j))) {
                        String mod = s.substring(i + 2, j);
                        int idx = s.charAt(j) - '0';
                        String v = idx == 0 ? bat.getAbsolutePath() : (idx - 1 < args.length ? args[idx - 1] : "");
                        File f = new File(v);
                        if (mod.contains("n")) v = f.getName().replaceFirst("\\.[^.]*$", "");
                        else if (mod.contains("d") || mod.contains("p")) v = f.getAbsoluteFile().getParent() + "/";
                        o.append(v); i = j; continue;
                    }
                }
            }
            int e = s.indexOf('%', i + 1);
            if (e < 0) { o.append(c); continue; }
            String name = s.substring(i + 1, e);
            if (name.equalsIgnoreCase("errorlevel")) o.append(errorlevel);
            else if (name.equalsIgnoreCase("cd")) o.append(cwd.getPath());
            else {
                String v = lookup(name);
                if (v != null) o.append(v);
            }
            i = e;
        }
        return o.toString();
    }

    private String lookup(String name) {
        String v = env.get(name.toUpperCase(Locale.ROOT));
        if (v == null && procEnv != null) v = procEnv.get(name);
        return v;
    }

    private static String stripQuotes(String s) {
        s = s.trim();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length() - 1);
        return s;
    }

    private static List<String> tokens(String s) {
        List<String> r = new ArrayList<String>();
        StringBuilder b = new StringBuilder(); boolean q = false, has = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') { q = !q; b.append(c); has = true; }
            else if ((c == ' ' || c == '\t') && !q) { if (has) { r.add(b.toString()); b.setLength(0); has = false; } }
            else { b.append(c); has = true; }
        }
        if (has) r.add(b.toString());
        return r;
    }

    private File file(String p) {
        p = stripQuotes(p).replace('\\', '/');
        if (p.length() > 2 && p.charAt(1) == ':') p = p.substring(2);   // C:\x -> /x (sin sentido en Android)
        File f = new File(p);
        return f.isAbsolute() ? f : new File(cwd, p);
    }

    private String execCmd(String cmd, File bat, String[] args, int depth) throws IOException {
        cmd = cmd.trim();
        while (cmd.startsWith("@")) cmd = cmd.substring(1).trim();
        if (cmd.isEmpty()) return null;
        String low = cmd.toLowerCase(Locale.ROOT);
        if (low.equals("rem") || low.startsWith("rem ") || low.startsWith("rem\t") || low.startsWith("::")) return null;
        if (low.startsWith("if ")) return execIf(cmd, bat, args, depth);

        cmd = expand(cmd, bat, args);
        // Redirecciones simples
        File redir = null; boolean append = false; boolean toNull = false;
        {
            boolean q = false; int cut = -1;
            for (int i = 0; i < cmd.length(); i++) {
                char c = cmd.charAt(i);
                if (c == '"') q = !q;
                if (!q && c == '>') { cut = i; break; }
            }
            if (cut >= 0) {
                int s = cut;
                if (s > 0 && Character.isDigit(cmd.charAt(s - 1)) && (s < 2 || cmd.charAt(s - 2) == ' ')) s--;
                String rest = cmd.substring(cut + 1);
                if (rest.startsWith(">")) { append = true; rest = rest.substring(1); }
                rest = rest.trim();
                if (rest.startsWith("&")) { toNull = false; rest = ""; }      // 2>&1: se mezcla siempre
                else {
                    String t = tokens(rest).isEmpty() ? "" : tokens(rest).get(0);
                    if (stripQuotes(t).equalsIgnoreCase("nul")) toNull = true;
                    else if (!t.isEmpty()) redir = file(t);
                    rest = rest.substring(Math.min(rest.length(), t.length())).trim();
                    if (rest.startsWith("2>&1")) rest = "";
                }
                cmd = cmd.substring(0, s).trim();
            }
        }
        List<String> tk = tokens(cmd);
        if (tk.isEmpty()) return null;
        String name = tk.get(0);
        String lname = stripQuotes(name).toLowerCase(Locale.ROOT);
        List<String> rest = tk.subList(1, tk.size());

        if (lname.equals("echo") || lname.startsWith("echo.") || lname.startsWith("echo:")) {
            String txt = cmd.length() > 4 ? cmd.substring(4) : "";
            if (txt.startsWith(".") || txt.startsWith(":") || txt.startsWith("(")) txt = txt.substring(1);
            else txt = txt.trim();
            String t = txt.trim().toLowerCase(Locale.ROOT);
            if (t.equals("off")) { echo = false; return null; }
            if (t.equals("on")) { echo = true; return null; }
            emit(txt, redir, append, toNull);
            return null;
        }
        if (lname.equals("set")) {
            String a = cmd.substring(3).trim();
            if (a.toLowerCase(Locale.ROOT).startsWith("/p") || a.toLowerCase(Locale.ROOT).startsWith("/a")) return null;
            a = stripQuotes(a);
            int eq = a.indexOf('=');
            if (eq > 0) {
                String k = a.substring(0, eq).trim().toUpperCase(Locale.ROOT);
                String v = a.substring(eq + 1);
                if (v.isEmpty()) env.remove(k); else env.put(k, v);
            }
            return null;
        }
        if (lname.equals("setlocal") || lname.equals("endlocal") || lname.equals("pause") || lname.equals("cls")
                || lname.equals("title") || lname.equals("color") || lname.equals("timeout") || lname.equals("chcp")
                || lname.equals("mode") || lname.equals("start")) return null;
        if (lname.equals("exit")) {
            for (String r : rest) if (!r.equalsIgnoreCase("/b")) { try { errorlevel = Integer.parseInt(r); } catch (Exception e) { } }
            exited = true; return ":eof";
        }
        if (lname.equals("goto")) {
            String l = rest.isEmpty() ? "" : stripQuotes(rest.get(0)).toLowerCase(Locale.ROOT);
            if (l.startsWith(":")) l = l.substring(1);
            return l.isEmpty() ? null : l;
        }
        if (lname.equals("cd") || lname.equals("chdir") || lname.equals("pushd")) {
            List<String> r = new ArrayList<String>(rest);
            if (!r.isEmpty() && r.get(0).equalsIgnoreCase("/d")) r.remove(0);
            if (r.isEmpty()) { log.line(cwd.getPath()); return null; }
            File d = file(join(r));
            if (!d.isDirectory()) { log.line("No se encuentra la ruta: " + d); errorlevel = 1; return null; }
            if (lname.equals("pushd")) dirStack.add(cwd);
            cwd = d.getCanonicalFile(); errorlevel = 0; return null;
        }
        if (lname.equals("popd")) { if (!dirStack.isEmpty()) cwd = dirStack.remove(dirStack.size() - 1); return null; }
        if (lname.equals("call")) {
            if (rest.isEmpty()) return null;
            String t = stripQuotes(rest.get(0));
            String[] a = rest.subList(1, rest.size()).toArray(new String[0]);
            if (t.startsWith(":")) { log.line("CALL a etiqueta no soportado: " + t); errorlevel = 1; return null; }
            File f = file(t);
            if (!f.isFile() && new File(f.getPath() + ".bat").isFile()) f = new File(f.getPath() + ".bat");
            if (f.isFile() && (f.getName().toLowerCase(Locale.ROOT).endsWith(".bat") || f.getName().toLowerCase(Locale.ROOT).endsWith(".cmd"))) {
                boolean ex = exited; exited = false;
                runFile(f, expandAll(a, bat, args), depth + 1);
                exited = ex; return null;
            }
            return execCmd(join(rest), bat, args, depth);
        }
        if (lname.equals("del") || lname.equals("erase")) {
            for (String r : rest) { if (r.startsWith("/")) continue; File f = file(r); if (f.isFile()) f.delete(); }
            errorlevel = 0; return null;
        }
        if (lname.equals("md") || lname.equals("mkdir")) {
            for (String r : rest) file(r).mkdirs(); errorlevel = 0; return null;
        }
        if (lname.equals("rd") || lname.equals("rmdir")) {
            for (String r : rest) if (!r.startsWith("/")) deleteTree(file(r)); errorlevel = 0; return null;
        }
        if (lname.equals("copy") || lname.equals("move") || lname.equals("xcopy") || lname.equals("ren") || lname.equals("rename")) {
            List<String> r = new ArrayList<String>();
            for (String x : rest) if (!x.startsWith("/")) r.add(x);
            if (r.size() < 2) { errorlevel = 1; return null; }
            File from = file(r.get(0)), to = file(r.get(1));
            if (to.isDirectory()) to = new File(to, from.getName());
            try {
                if (lname.equals("copy") || lname.equals("xcopy")) Files.copy(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
                else Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
                errorlevel = 0;
            } catch (IOException e) { log.line("Error: " + e.getMessage()); errorlevel = 1; }
            return null;
        }
        if (lname.equals("type")) {
            for (String r : rest) { File f = file(r); if (f.isFile()) for (String s : readLines(f)) emit(s, redir, append, toNull); }
            errorlevel = 0; return null;
        }
        return runExternal(name, rest, redir, append, toNull);
    }

    private String[] expandAll(String[] a, File bat, String[] args) {
        String[] r = new String[a.length];
        for (int i = 0; i < a.length; i++) r[i] = stripQuotes(a[i]);
        return r;
    }

    private static String join(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) { if (b.length() > 0) b.append(' '); b.append(s); }
        return b.toString();
    }

    private static void deleteTree(File f) {
        File[] k = f.listFiles();
        if (k != null) for (File c : k) deleteTree(c);
        f.delete();
    }

    private void emit(String s, File redir, boolean append, boolean toNull) throws IOException {
        if (toNull) return;
        if (redir != null) {
            FileOutputStream o = new FileOutputStream(redir, append);
            try { o.write((s + "\r\n").getBytes("ISO-8859-1")); } finally { o.close(); }
        } else log.line(s);
    }

    private String execIf(String cmd, File bat, String[] args, int depth) throws IOException {
        String rest = cmd.substring(2).trim();
        boolean not = false;
        if (rest.toLowerCase(Locale.ROOT).startsWith("not ")) { not = true; rest = rest.substring(4).trim(); }
        boolean cond; String tail;
        String rl = rest.toLowerCase(Locale.ROOT);
        if (rl.startsWith("/i ")) { rest = rest.substring(3).trim(); rl = rest.toLowerCase(Locale.ROOT); }
        if (rl.startsWith("exist ")) {
            rest = rest.substring(6).trim();
            String path = firstToken(rest);
            tail = rest.substring(path.length()).trim();
            cond = file(expand(path, bat, args)).exists();
        } else if (rl.startsWith("errorlevel ")) {
            rest = rest.substring(11).trim();
            String n = firstToken(rest);
            tail = rest.substring(n.length()).trim();
            int v = 0; try { v = Integer.parseInt(n); } catch (Exception e) { }
            cond = errorlevel >= v;
        } else if (rl.startsWith("defined ")) {
            rest = rest.substring(8).trim();
            String n = firstToken(rest);
            tail = rest.substring(n.length()).trim();
            cond = lookup(n) != null && !lookup(n).isEmpty();
        } else {
            int eq = rest.indexOf("==");
            if (eq < 0) { log.line("IF no soportado: " + cmd); errorlevel = 1; return null; }
            String left = stripQuotes(expand(rest.substring(0, eq), bat, args));
            String r2 = rest.substring(eq + 2).trim();
            String right = firstToken(r2);
            tail = r2.substring(right.length()).trim();
            cond = left.equals(stripQuotes(expand(right, bat, args)));
        }
        if (cond == not) return null;
        if (tail.startsWith("(")) {   // bloques ( ... ) en una sola línea
            tail = tail.substring(1);
            int e = tail.lastIndexOf(')');
            if (e >= 0) tail = tail.substring(0, e);
        }
        return execLine(tail.trim(), bat, args, depth);
    }

    private static String firstToken(String s) {
        List<String> t = tokens(s);
        return t.isEmpty() ? "" : t.get(0);
    }

    private String runExternal(String prog, List<String> args, File redir, boolean append, boolean toNull) throws IOException {
        String p = stripQuotes(prog).replace('\\', '/');
        String base = p.substring(p.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        if (base.endsWith(".exe") || base.endsWith(".com")) base = base.substring(0, base.length() - 4);
        // "python x.py ...", "py x.py" o el .py solo: Python dentro de la app.
        boolean isPy = base.equals("python") || base.equals("python3") || base.equals("py");
        if (python != null && (isPy || base.endsWith(".py"))) {
            List<String> a = new ArrayList<String>();
            for (String x : args) a.add(stripQuotes(x).replace('\\', '/'));
            while (isPy && !a.isEmpty() && a.get(0).startsWith("-") && !a.get(0).equals("-m")) a.remove(0);
            if (isPy && (a.isEmpty() || a.get(0).equals("-m"))) {
                log.line("En el teléfono solo se ejecutan scripts .py (sin -m ni modo interactivo).");
                errorlevel = 9009; return null;
            }
            File script = file(isPy ? a.remove(0) : p);
            if (echo) log.line("> python " + script.getName() + " " + join(a));
            errorlevel = python.run(script, a, cwd);
            return null;
        }
        String exe = tools.resolve(base);
        List<String> cmd = new ArrayList<String>();
        if (exe == null) {
            File f = file(p);
            if (f.isFile() && f.canExecute()) exe = f.getPath();
            else if (f.isFile() && (base.endsWith(".bat") || base.endsWith(".cmd"))) {
                runFile(f, args.toArray(new String[0]), 1); return null;
            } else if (new File(f.getPath() + ".bat").isFile()) {
                runFile(new File(f.getPath() + ".bat"), args.toArray(new String[0]), 1); return null;
            } else {
                log.line("'" + prog + "' no está disponible en Android (herramienta de PC sin versión para el teléfono).");
                errorlevel = 9009; return null;
            }
        }
        cmd.add(exe);
        for (String a : args) cmd.add(stripQuotes(a).replace('\\', '/'));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(cwd);
        pb.redirectErrorStream(true);
        Map<String, String> e = pb.environment();
        if (procEnv != null) e.putAll(procEnv);
        for (Map.Entry<String, String> kv : env.entrySet()) e.put(kv.getKey(), kv.getValue());
        if (echo) log.line("> " + base + " " + join(args));
        Process pr = pb.start();
        current = pr;
        pr.getOutputStream().close();
        InputStream in = pr.getInputStream();
        BufferedReader br = new BufferedReader(new InputStreamReader(in, Charset.forName("ISO-8859-1")));
        FileOutputStream ro = redir != null ? new FileOutputStream(redir, append) : null;
        try {
            String s;
            while ((s = br.readLine()) != null) {
                if (ro != null) ro.write((s + "\r\n").getBytes("ISO-8859-1"));
                else if (!toNull) log.line(s);
            }
        } finally { if (ro != null) ro.close(); }
        try { errorlevel = pr.waitFor(); } catch (InterruptedException ie) { pr.destroy(); errorlevel = 1; }
        current = null;
        if (cancel) errorlevel = 1;
        return null;
    }
}
