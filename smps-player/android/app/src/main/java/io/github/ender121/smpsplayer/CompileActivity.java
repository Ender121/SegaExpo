package io.github.ender121.smpsplayer;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Compila C con SGDK en el teléfono: m68k-elf-gcc (compilado para Android por el CI) + libmd.a de SGDK.
 * Salidas: ROM .bin, o el assembly (.asm en sintaxis AS vía GnuToAs).
 */
public class CompileActivity extends Activity {
    static final int REQ_DIR = 1, REQ_SAVE_BIN = 2, REQ_SAVE_ASM = 3;
    static final String ASSET = "m68k-sgdk.zip";
    static final String FLAGS = "-DSGDK_GCC -m68000 -O2 -fno-builtin -fms-extensions -ffunction-sections -fdata-sections -fomit-frame-pointer -w";

    TextView info, log;
    ScrollView sv;
    File tc;               // carpeta donde se descomprime el toolchain
    byte[] rom;            // última ROM compilada
    String asm = "";       // último assembly (AS)
    boolean busy;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Compilar C (SGDK)");
        tc = new File(getFilesDir(), "tc");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout r1 = new LinearLayout(this), r2 = new LinearLayout(this);
        r1.addView(btn("Ejemplo hola mundo → ROM", new View.OnClickListener() { public void onClick(View v) { start(null, false); } }), new LinearLayout.LayoutParams(0, -2, 1f));
        r1.addView(btn("Carpeta → ROM", new View.OnClickListener() { public void onClick(View v) { pickDir(false); } }), new LinearLayout.LayoutParams(0, -2, 1f));
        r2.addView(btn("Carpeta → ASM (AS)", new View.OnClickListener() { public void onClick(View v) { pickDir(true); } }), new LinearLayout.LayoutParams(0, -2, 1f));
        r2.addView(btn("Guardar ROM", new View.OnClickListener() { public void onClick(View v) { save(REQ_SAVE_BIN, "rom.bin"); } }), new LinearLayout.LayoutParams(0, -2, 1f));
        r2.addView(btn("Guardar .asm", new View.OnClickListener() { public void onClick(View v) { save(REQ_SAVE_ASM, "salida.asm"); } }), new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(r1);
        root.addView(r2);
        info = new TextView(this);
        info.setPadding(16, 8, 16, 8);
        root.addView(info);
        log = new TextView(this);
        log.setTypeface(android.graphics.Typeface.MONOSPACE);
        log.setTextSize(11);
        log.setTextIsSelectable(true);
        log.setPadding(16, 0, 16, 16);
        sv = new ScrollView(this);
        sv.addView(log);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
        boolean has;
        try { has = getAssets().list("").length > 0 && hasAsset(); } catch (Exception e) { has = false; }
        info.setText(has
            ? "Elegí una carpeta con tu proyecto SGDK (archivos .c y .h, p.ej. src/ e inc/) o probá el ejemplo. La primera vez se descomprime el compilador (unos segundos). No se compilan recursos (.res) todavía."
            : "Este APK no trae el compilador (el CI no tenía el toolchain listo cuando se armó). Volvé a compilar el APK cuando el workflow smps-player-toolchain termine.");
    }

    private boolean hasAsset() {
        try { InputStream i = getAssets().open(ASSET); i.close(); return true; } catch (Exception e) { return false; }
    }

    private Button btn(String t, View.OnClickListener l) {
        Button x = new Button(this); x.setText(t); x.setAllCaps(false); x.setOnClickListener(l); return x;
    }

    private void append(final String s) {
        runOnUiThread(new Runnable() { public void run() {
            log.append(s + "\n");
            sv.post(new Runnable() { public void run() { sv.fullScroll(View.FOCUS_DOWN); } });
        } });
    }

    private void setInfo(final String s) { runOnUiThread(new Runnable() { public void run() { info.setText(s); } }); }

    private boolean asmMode;

    private void pickDir(boolean asmOnly) {
        asmMode = asmOnly;
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_DIR);
    }

    private void save(int req, String name) {
        if ((req == REQ_SAVE_BIN && rom == null) || (req == REQ_SAVE_ASM && asm.isEmpty())) {
            Toast.makeText(this, "Todavía no hay nada para guardar", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, name);
        startActivityForResult(i, req);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        if (req == REQ_DIR) { start(u, asmMode); return; }
        try {
            OutputStream os = getContentResolver().openOutputStream(u, "wt");
            os.write(req == REQ_SAVE_BIN ? rom : asm.getBytes("UTF-8"));
            os.close();
            Toast.makeText(this, "Guardado", Toast.LENGTH_SHORT).show();
        } catch (Exception e) { Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
    }

    // ---------------------------------------------------------------- trabajo

    private void start(final Uri tree, final boolean asmOnly) {
        if (busy) return;
        busy = true;
        log.setText("");
        new Thread(new Runnable() { public void run() {
            try {
                install();
                File work = new File(getFilesDir(), "work");
                rmrf(work);
                File proj = new File(work, "proj");
                proj.mkdirs();
                if (tree == null) copyTree(new File(tc, "sgdk/ejemplo-hola/src"), proj);
                else copyFromUri(tree, DocumentsContract.getTreeDocumentId(tree), proj, 0);
                if (asmOnly) toAsm(work, proj); else build(work, proj);
            } catch (Throwable e) {
                append("ERROR: " + e);
                setInfo("Falló: " + e.getMessage());
            } finally { busy = false; }
        } }).start();
    }

    private void install() throws Exception {
        File ok = new File(tc, ".ok");
        if (ok.exists()) return;
        setInfo("Descomprimiendo el compilador…");
        rmrf(tc);
        tc.mkdirs();
        InputStream in = getAssets().open(ASSET);
        ZipInputStream z = new ZipInputStream(new java.io.BufferedInputStream(in, 1 << 16));
        ZipEntry e;
        byte[] buf = new byte[1 << 16];
        int n = 0;
        while ((e = z.getNextEntry()) != null) {
            File f = new File(tc, e.getName());
            if (!f.getCanonicalPath().startsWith(tc.getCanonicalPath())) continue;   // zip slip
            if (e.isDirectory()) { f.mkdirs(); continue; }
            f.getParentFile().mkdirs();
            FileOutputStream o = new FileOutputStream(f);
            int k;
            while ((k = z.read(buf)) > 0) o.write(buf, 0, k);
            o.close();
            String p = e.getName();
            if (p.contains("/bin/") || p.contains("/libexec/")) f.setExecutable(true, false);
            if (++n % 200 == 0) setInfo("Descomprimiendo el compilador… " + n + " archivos");
        }
        z.close();
        new FileOutputStream(ok).close();
        append("Compilador instalado (" + n + " archivos).");
    }

    private File bin(String n) { return new File(tc, "m68k-elf/bin/m68k-elf-" + n); }

    /** Ejecuta un comando, vuelca la salida al log y devuelve el código de salida. */
    private int run(File dir, List<String> cmd) throws Exception {
        append("$ " + cmd.get(0).substring(cmd.get(0).lastIndexOf('/') + 1) + " " + join(cmd.subList(1, cmd.size())));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(dir);
        pb.redirectErrorStream(true);
        pb.environment().put("PATH", new File(tc, "m68k-elf/bin").getAbsolutePath() + ":" + System.getenv("PATH"));
        pb.environment().put("TMPDIR", new File(getFilesDir(), "work").getAbsolutePath());
        Process p = pb.start();
        BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
        String l;
        while ((l = r.readLine()) != null) append(l);
        return p.waitFor();
    }

    private static String join(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) { if (b.length() > 0) b.append(' '); b.append(s.startsWith("/data") ? s.substring(s.lastIndexOf('/') + 1) : s); }
        return b.toString();
    }

    private List<String> gcc(String... a) {
        List<String> c = new ArrayList<String>();
        c.add(bin("gcc").getAbsolutePath());
        c.add("-B" + new File(tc, "m68k-elf/bin").getAbsolutePath() + "/");
        for (String s : a) c.add(s);
        return c;
    }

    private void addFlags(List<String> c, File proj) {
        for (String f : FLAGS.split(" ")) c.add(f);
        c.add("-I" + new File(tc, "sgdk/inc").getAbsolutePath());
        c.add("-I" + proj.getAbsolutePath());
        c.add("-I" + new File(proj, "inc").getAbsolutePath());
        c.add("-I" + new File(proj, "src").getAbsolutePath());
    }

    private void collect(File d, String ext, List<File> out) {
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) { if (f.isDirectory()) collect(f, ext, out); else if (f.getName().toLowerCase().endsWith(ext)) out.add(f); }
    }

    private void build(File work, File proj) throws Exception {
        setInfo("Compilando…");
        File out = new File(work, "out");
        out.mkdirs();
        File sgdk = new File(tc, "sgdk");
        List<File> cs = new ArrayList<File>();
        collect(proj, ".c", cs);
        File header = null;
        List<File> objs = new ArrayList<File>();
        List<File> srcS = new ArrayList<File>();
        collect(proj, ".s", srcS);
        int errors = 0;
        for (File c : cs) {
            if (c.getName().equals("rom_header.c")) { header = c; continue; }
            File o = new File(out, c.getName().replaceAll("\\.c$", "") + "_" + objs.size() + ".o");
            List<String> cmd = gcc();
            addFlags(cmd, proj);
            cmd.add("-c"); cmd.add(c.getAbsolutePath()); cmd.add("-o"); cmd.add(o.getAbsolutePath());
            if (run(work, cmd) != 0) errors++; else objs.add(o);
        }
        for (File s : srcS) {
            File o = new File(out, s.getName().replaceAll("\\.s$", "") + "_s" + objs.size() + ".o");
            List<String> cmd = gcc("-x", "assembler-with-cpp", "-Wa,--register-prefix-optional,--bitwise-or");
            addFlags(cmd, proj);
            cmd.add("-c"); cmd.add(s.getAbsolutePath()); cmd.add("-o"); cmd.add(o.getAbsolutePath());
            if (run(work, cmd) != 0) errors++; else objs.add(o);
        }
        if (errors > 0) { setInfo("Hay " + errors + " archivos con errores (mirá el registro)."); return; }
        if (header == null) header = new File(sgdk, "src/boot/rom_header.c");
        File ho = new File(out, "rom_header.o");
        List<String> cmd = gcc();
        addFlags(cmd, proj);
        cmd.add("-c"); cmd.add(header.getAbsolutePath()); cmd.add("-o"); cmd.add(ho.getAbsolutePath());
        if (run(work, cmd) != 0) { setInfo("Falló rom_header.c"); return; }
        if (run(work, list(bin("objcopy").getAbsolutePath(), "-O", "binary", ho.getAbsolutePath(), new File(out, "rom_header.bin").getAbsolutePath())) != 0) { setInfo("Falló objcopy"); return; }
        copyFile(new File(sgdk, "src/boot/sega.s"), new File(out, "sega.s"));
        File so = new File(out, "sega.o");
        cmd = gcc("-x", "assembler-with-cpp", "-Wa,--register-prefix-optional,--bitwise-or");
        addFlags(cmd, proj);
        cmd.add("-c"); cmd.add(new File(out, "sega.s").getAbsolutePath()); cmd.add("-o"); cmd.add(so.getAbsolutePath());
        if (run(work, cmd) != 0) { setInfo("Falló sega.s"); return; }   // sega.s incluye out/rom_header.bin (relativo a 'work')
        File elf = new File(out, "rom.out");
        cmd = gcc("-m68000", "-n", "-T", new File(sgdk, "md.ld").getAbsolutePath(), "-nostdlib", so.getAbsolutePath());
        for (File o : objs) cmd.add(o.getAbsolutePath());
        cmd.add(new File(sgdk, "lib/libmd.a").getAbsolutePath());
        cmd.add("-lgcc"); cmd.add("-o"); cmd.add(elf.getAbsolutePath()); cmd.add("-Wl,--gc-sections");
        if (run(work, cmd) != 0) { setInfo("Falló el enlazado (mirá el registro)."); return; }
        File bin = new File(out, "rom.bin");
        if (run(work, list(bin("objcopy").getAbsolutePath(), "-O", "binary", elf.getAbsolutePath(), bin.getAbsolutePath())) != 0) { setInfo("Falló objcopy"); return; }
        byte[] d = readAll(bin);
        int codeLen = d.length;
        d = sizebnd(d, 131072);
        append(RomCheck.report(d, codeLen));
        rom = d;
        append("ROM lista: " + d.length + " bytes");
        setInfo("ROM lista (" + (d.length / 1024) + " KB). Tocá \"Guardar ROM\".");
    }

    private void toAsm(File work, File proj) throws Exception {
        setInfo("Generando assembly…");
        File out = new File(work, "out");
        out.mkdirs();
        List<File> cs = new ArrayList<File>();
        collect(proj, ".c", cs);
        StringBuilder all = new StringBuilder();
        int errors = 0;
        for (File c : cs) {
            if (c.getName().equals("rom_header.c")) continue;
            File s = new File(out, c.getName() + ".s");
            List<String> cmd = gcc();
            addFlags(cmd, proj);
            cmd.add("-S"); cmd.add(c.getAbsolutePath()); cmd.add("-o"); cmd.add(s.getAbsolutePath());
            if (run(work, cmd) != 0) { errors++; continue; }
            all.append("; ================ ").append(c.getName()).append(" ================\n");
            all.append(GnuToAs.convert(new String(readAll(s), "ISO-8859-1"))).append('\n');
        }
        asm = all.toString();
        if (errors > 0) setInfo("Hay " + errors + " archivos con errores (mirá el registro).");
        else setInfo("Assembly listo (" + asm.length() / 1024 + " KB). Tocá \"Guardar .asm\".");
        final String shown = asm.length() > 200000 ? asm.substring(0, 200000) + "\n; … recortado en pantalla; Guardar escribe todo" : asm;
        runOnUiThread(new Runnable() { public void run() { log.setText(shown); } });
    }

    /** Equivalente a sizebnd de SGDK: rellena hasta un múltiplo de align y fija el checksum (0x18E). */
    static byte[] sizebnd(byte[] d, int align) {
        int len = d.length;
        int need = len & (align - 1);
        if (need != 0) need = align - need;
        byte[] r = new byte[len + need];
        System.arraycopy(d, 0, r, 0, len);
        r[0x18E] = 0; r[0x18F] = 0;
        int ck = 0;
        for (int i = 0; i + 3 < r.length; i += 4)
            ck ^= ((r[i] & 255) << 24) | ((r[i + 1] & 255) << 16) | ((r[i + 2] & 255) << 8) | (r[i + 3] & 255);
        short s = (short) (ck ^ (ck >> 16));
        r[0x18E] = (byte) ((s >> 8) & 255);
        r[0x18F] = (byte) (s & 255);
        return r;
    }

    private static List<String> list(String... a) { List<String> l = new ArrayList<String>(); for (String s : a) l.add(s); return l; }

    // ---------------------------------------------------------------- archivos

    private static byte[] readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[1 << 16]; int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        in.close();
        return bo.toByteArray();
    }

    private static void copyFile(File a, File b) throws Exception {
        b.getParentFile().mkdirs();
        FileInputStream in = new FileInputStream(a);
        FileOutputStream o = new FileOutputStream(b);
        byte[] buf = new byte[1 << 16]; int n;
        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        in.close(); o.close();
    }

    private static void copyTree(File a, File b) throws Exception {
        File[] fs = a.listFiles();
        if (fs == null) return;
        for (File f : fs) { File t = new File(b, f.getName()); if (f.isDirectory()) copyTree(f, t); else copyFile(f, t); }
    }

    private static void rmrf(File f) {
        File[] fs = f.listFiles();
        if (fs != null) for (File c : fs) rmrf(c);
        f.delete();
    }

    /** Copia .c/.h/.s/.inc del árbol elegido (recursivo, máx. 6 niveles). */
    private void copyFromUri(Uri tree, String docId, File dest, int depth) throws Exception {
        if (depth > 6) return;
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        android.database.Cursor c = getContentResolver().query(kids, new String[] {
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE }, null, null, null);
        List<String[]> items = new ArrayList<String[]>();
        try { while (c != null && c.moveToNext()) items.add(new String[] { c.getString(0), c.getString(1), c.getString(2) }); } finally { if (c != null) c.close(); }
        for (String[] it : items) {
            String name = it[1];
            if (name == null || name.startsWith(".") || name.equals("out")) continue;
            if (DocumentsContract.Document.MIME_TYPE_DIR.equals(it[2])) { copyFromUri(tree, it[0], new File(dest, name), depth + 1); continue; }
            String l = name.toLowerCase();
            if (!(l.endsWith(".c") || l.endsWith(".h") || l.endsWith(".s") || l.endsWith(".inc"))) continue;
            dest.mkdirs();
            InputStream in = getContentResolver().openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, it[0]));
            FileOutputStream o = new FileOutputStream(new File(dest, name));
            byte[] buf = new byte[1 << 16]; int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            in.close(); o.close();
        }
    }
}
