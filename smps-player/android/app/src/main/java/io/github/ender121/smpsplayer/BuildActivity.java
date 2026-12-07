package io.github.ender121.smpsplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.system.Os;
import android.text.method.ScrollingMovementMethod;
import android.view.View;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Compilar disassembly: se elige la carpeta del disassembly (p. ej. skdisasm), un .bat de compilación
 * (buildSK.bat, build.bat...) y se ejecuta en el teléfono con Lua + AS + p2bin empaquetados en la APK.
 */
public class BuildActivity extends Activity {
    private static final int REQ_TREE = 21;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView status, logView;
    private ScrollView scroll;
    private Spinner batSpin;
    private Button pickBtn, buildBtn, openBtn;
    private Uri tree;
    private File work;
    private volatile BatRunner runner;
    private volatile boolean busy;
    private File romOut;
    private final StringBuilder logBuf = new StringBuilder();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (12 * d);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Compilar disassembly");
        title.setTextSize(20);
        root.addView(title);

        pickBtn = new Button(this);
        pickBtn.setText("Elegir carpeta del disassembly");
        pickBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { pickTree(); } });
        root.addView(pickBtn);

        batSpin = new Spinner(this);
        root.addView(batSpin);

        buildBtn = new Button(this);
        buildBtn.setText("Compilar");
        buildBtn.setEnabled(false);
        buildBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { toggleBuild(); } });
        root.addView(buildBtn);

        openBtn = new Button(this);
        openBtn.setText("Abrir ROM en el emulador");
        openBtn.setEnabled(false);
        openBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { openRom(); } });
        root.addView(openBtn);

        status = new TextView(this);
        status.setText("Elige la carpeta del disassembly (por ejemplo skdisasm) y luego el .bat de compilación.");
        root.addView(status);

        logView = new TextView(this);
        logView.setTypeface(android.graphics.Typeface.MONOSPACE);
        logView.setTextSize(11);
        scroll = new ScrollView(this);
        scroll.addView(logView);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);

        SharedPreferences sp = getSharedPreferences("build", MODE_PRIVATE);
        String u = sp.getString("tree", null);
        if (u != null) {
            tree = Uri.parse(u);
            try { onTreeReady(); } catch (Exception e) { tree = null; }
        }
    }

    private void pickTree() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i, REQ_TREE);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req != REQ_TREE || res != RESULT_OK || data == null || data.getData() == null) return;
        tree = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(tree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception e) { /* no persistente: se pedirá de nuevo */ }
        getSharedPreferences("build", MODE_PRIVATE).edit().putString("tree", tree.toString()).apply();
        onTreeReady();
    }

    private String treeName() {
        String id = android.provider.DocumentsContract.getTreeDocumentId(tree);
        String n = id.substring(id.lastIndexOf(':') + 1);
        n = n.substring(n.lastIndexOf('/') + 1);
        return n.isEmpty() ? "disasm" : n.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private void onTreeReady() {
        work = new File(getFilesDir(), "build/" + treeName());
        status.setText("Carpeta: " + treeName() + "\nCopiando al teléfono (la primera vez tarda)...");
        pickBtn.setEnabled(false); buildBtn.setEnabled(false);
        new Thread(new Runnable() { public void run() {
            try {
                new DocTree(getContentResolver(), tree).pull(work, progress);
                final List<String> bats = new ArrayList<String>();
                File[] l = work.listFiles();
                if (l != null) for (File f : l) {
                    String n = f.getName().toLowerCase(Locale.ROOT);
                    if (f.isFile() && (n.endsWith(".bat") || n.endsWith(".cmd"))) bats.add(f.getName());
                }
                java.util.Collections.sort(bats);
                ui.post(new Runnable() { public void run() {
                    pickBtn.setEnabled(true);
                    if (bats.isEmpty()) { status.setText("No hay .bat en esa carpeta."); return; }
                    batSpin.setAdapter(new ArrayAdapter<String>(BuildActivity.this, android.R.layout.simple_spinner_dropdown_item, bats));
                    SharedPreferences sp = getSharedPreferences("build", MODE_PRIVATE);
                    int at = bats.indexOf(sp.getString("bat:" + treeName(), ""));
                    if (at >= 0) batSpin.setSelection(at);
                    buildBtn.setEnabled(true);
                    status.setText("Listo: elige el .bat y pulsa Compilar.");
                } });
            } catch (final Exception e) {
                ui.post(new Runnable() { public void run() {
                    pickBtn.setEnabled(true);
                    status.setText("Error al copiar: " + e.getMessage());
                } });
            }
        } }).start();
    }

    private final DocTree.Progress progress = new DocTree.Progress() {
        public void msg(String s) { log(s); }
        public boolean cancelled() { return false; }
    };

    private void log(final String s) {
        ui.post(new Runnable() { public void run() {
            logBuf.append(s).append('\n');
            if (logBuf.length() > 60000) logBuf.delete(0, logBuf.length() - 40000);
            logView.setText(logBuf);
            scroll.post(new Runnable() { public void run() { scroll.fullScroll(View.FOCUS_DOWN); } });
        } });
    }

    private void toggleBuild() {
        if (busy) { BatRunner r = runner; if (r != null) r.cancel(); return; }
        final String bat = (String) batSpin.getSelectedItem();
        if (bat == null) return;
        getSharedPreferences("build", MODE_PRIVATE).edit().putString("bat:" + treeName(), bat).apply();
        busy = true; romOut = null;
        buildBtn.setText("Cancelar"); pickBtn.setEnabled(false); openBtn.setEnabled(false);
        status.setText("Compilando " + bat + "...");
        logBuf.setLength(0);
        new Thread(new Runnable() { public void run() { doBuild(bat); } }).start();
    }

    private void doBuild(String bat) {
        long start = System.currentTimeMillis() - 2000;
        String result;
        try {
            final Map<String, String> env = prepareTools();
            final String nat = getApplicationInfo().nativeLibraryDir;
            BatRunner r = new BatRunner(new BatRunner.Tools() {
                public String resolve(String n) {
                    if (n.equals("lua") || n.equals("lua54") || n.equals("lua5.4")) return nat + "/liblua.so";
                    if (n.equals("asw") || n.equals("asl") || n.equals("as")) return nat + "/libasl.so";
                    if (n.equals("p2bin")) return nat + "/libp2bin.so";
                    return null;
                }
            }, env, new BatRunner.Log() { public void line(String s) { log(s); } });
            runner = r;
            int rc = r.run(new File(work, bat));
            // Devolver a la carpeta original lo que se haya generado (ROM, .lst, .log...).
            log("--- Guardando resultados en la carpeta original ---");
            int n = new DocTree(getContentResolver(), tree).push(work, start, progress);
            romOut = findRom(work, start);
            result = rc == 0 && romOut != null
                ? "Listo: " + romOut.getName() + " (" + romOut.length() / 1024 + " KB). " + n + " archivos guardados en la carpeta."
                : (rc != 0 ? "Terminó con error (código " + rc + "). Revisa el registro." : "Terminó pero no se encontró ninguna ROM nueva.");
        } catch (Throwable e) {
            result = "Error: " + e;
            log(result);
        }
        runner = null;
        final String res = result;
        ui.post(new Runnable() { public void run() {
            busy = false; status.setText(res);
            buildBtn.setText("Compilar"); pickBtn.setEnabled(true); openBtn.setEnabled(romOut != null);
        } });
    }

    private static File findRom(File dir, long since) {
        File best = null;
        File[] l = dir.listFiles();
        if (l == null) return null;
        for (File f : l) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (f.isFile() && f.lastModified() >= since && f.length() >= 64 * 1024
                && (n.endsWith(".bin") || n.endsWith(".md") || n.endsWith(".gen") || n.endsWith(".smd"))
                && !n.endsWith(".prev.bin") && (best == null || f.length() > best.length())) best = f;
        }
        return best;
    }

    /** Deja listas las herramientas y el entorno que esperan los scripts de compilación. */
    private Map<String, String> prepareTools() throws Exception {
        String nat = getApplicationInfo().nativeLibraryDir;
        for (String n : new String[] { "liblua.so", "libasl.so", "libp2bin.so" }) {
            if (!new File(nat, n).exists())
                throw new IllegalStateException("Esta APK no incluye las herramientas de compilación (" + n + ").");
        }
        File root = new File(getFilesDir(), "bt");
        File msg = new File(root, "msg"), bin = new File(root, "bin");
        msg.mkdirs(); bin.mkdirs();
        for (String m : new String[] { "as.msg", "cmdarg.msg", "ioerrs.msg" }) {
            InputStream in = getAssets().open("bt/msg/" + m);
            FileOutputStream o = new FileOutputStream(new File(msg, m));
            try { byte[] bb = new byte[8192]; int k; while ((k = in.read(bb)) > 0) o.write(bb, 0, k); }
            finally { in.close(); o.close(); }
        }
        // Los scripts de Lua buscan <BUILD_TOOLS_DIR>/<SO>-<arquitectura>/{asl,p2bin}.
        for (String dn : new String[] { "Android-arm", "Android-aarch64", "Linux-arm", "Linux-aarch64" }) {
            File dd = new File(root, dn); dd.mkdirs();
            link(nat + "/libasl.so", new File(dd, "asl"));
            link(nat + "/libp2bin.so", new File(dd, "p2bin"));
        }
        // 'uname -o' en Android no dice "Android": el script de Lua lo necesita para elegir la carpeta.
        File un = new File(bin, "uname");
        FileOutputStream uo = new FileOutputStream(un);
        uo.write(("#!/system/bin/sh\nif [ \"$1\" = \"-o\" ]; then echo Android; else exec /system/bin/uname \"$@\"; fi\n").getBytes("UTF-8"));
        uo.close();
        un.setExecutable(true, false);
        Map<String, String> env = new HashMap<String, String>();
        String path = System.getenv("PATH");
        env.put("PATH", bin.getPath() + (path == null ? "" : ":" + path));
        env.put("BUILD_TOOLS_DIR", root.getPath());
        env.put("AS_MSGPATH", msg.getPath());
        env.put("HOME", getFilesDir().getPath());
        env.put("TMPDIR", getCacheDir().getPath());
        return env;
    }

    private static void link(String target, File at) throws Exception {
        at.delete();
        Os.symlink(target, at.getPath());
    }

    private void openRom() {
        if (romOut == null) return;
        Intent i = new Intent(this, EmuActivity.class);
        i.putExtra("rom", romOut.getPath());
        startActivity(i);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        BatRunner r = runner;
        if (r != null) r.cancel();
    }
}
