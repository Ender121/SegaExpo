package io.github.ender121.smpsplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;

/** Editor de gráficos de archivo: .nem (Nemesis), .kos (Kosinski), .kosm (Kosinski con módulos) o crudos (baldosas 4 bits, 32 bytes cada una). */
public class SpriteFileActivity extends Activity {
    private static final int REQ_OPEN = 31, REQ_SAVE = 32, REQ_PAL = 33, REQ_ENI = 34, REQ_SAVEMAP = 35, REQ_PNG = 36, REQ_SAVEPAL = 37, REQ_MERGE = 38;
    private boolean imported;    // baldosas venidas de un PNG: «Formato» solo cambia cómo se guardan
    private static final int[] COLS = {8, 16, 24, 32, 40};
    private static final int[][] BLOCKS = {{1, 1}, {2, 1}, {1, 2}, {2, 2}, {3, 2}, {2, 3}, {3, 3}, {4, 4}};

    private TextView status;
    private TileSheetView sheet;
    private Button fmtBtn, palBtn, saveBtn;
    private Spinner blockSpin;
    private byte[] file, data = new byte[0], tail = new byte[0];
    private String name = "gráficos";
    private int fmt;     // formato con el que se abrió / se guardará: índice en FMT
    private int saveChoice;     // última opción elegida en «Guardar como»
    private static final String[] FMT = {"Crudo", "Nemesis", "Kosinski", "KosinskiM", "SSC", "RNC"};
    private static final String[] EXT = {".bin", ".nem", ".kos", ".kosm", ".ssc", ".rnc"};
    // Opciones de «Guardar como»: nombre, formato, extensión.
    private static final String[] SAVE_NAMES = {"Sin comprimir (.unc)", "Sin comprimir (.bin)", "Nemesis (.nem)", "Kosinski (.kos)",
            "Kosinski con módulos (.kosm)", "SSC, Spinball (.ssc)", "RNC, 3D Blast (.rnc)"};
    private static final int[] SAVE_FMT = {0, 0, 1, 2, 3, 4, 5};
    private static final String[] SAVE_EXT = {".unc", ".bin", ".nem", ".kos", ".kosm", ".ssc", ".rnc"};
    private int palPreset;
    private byte[] palFile;
    private int palLine;
    private boolean dirty;
    private TileMapView mapView;
    private ScrollView sv;
    private boolean showingMap;
    private byte[] eniFile;
    private int eniStart;
    private int[] eniWords;      // entradas tal como están en el archivo (baldosa inicial 0)
    private boolean mapDirty;
    private Button saveMapBtn;
    private String eniName = "";
    private Button viewBtn;

    @Override protected void onResume() {
        super.onResume();
        byte[] r = SpriteMapActivity.sharedResult;
        if (r != null && data != null && r.length == data.length && !Arrays.equals(r, data)) {
            SpriteMapActivity.sharedResult = null;
            data = r.clone(); dirty = true;
            sheet.setData(data, data.length / 32);
            mapView.tiles = data;
            if (mapView.words.length > 0) mapView.rebuild();
            info();
            Toast.makeText(this, "Se aplicaron los píxeles pintados sobre los mapeos", Toast.LENGTH_SHORT).show();
        }
    }
    private Spinner mapW;
    private static final int[] MAPW = {8, 16, 20, 28, 32, 40, 64, 128};

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (8 * d);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        LinearLayout r1 = new LinearLayout(this);
        r1.addView(btn("Abrir baldosas", new View.OnClickListener() { public void onClick(View v) { pick(REQ_OPEN); } }), lp());
        saveBtn = btn("Guardar", new View.OnClickListener() { public void onClick(View v) { save(); } });
        saveBtn.setEnabled(false);
        r1.addView(saveBtn, lp());
        root.addView(r1);

        LinearLayout r2 = new LinearLayout(this);
        fmtBtn = btn("Formato: Nemesis", new View.OnClickListener() { public void onClick(View v) {
            if (file == null) return;
            if (imported) { fmt = (fmt + 1) % FMT.length; fmtBtn.setText("Formato: " + FMT[fmt]); info(); return; }
            parse((fmt + 1) % FMT.length);
        } });
        r2.addView(fmtBtn, lp());
        palBtn = btn("Paleta: gris", new View.OnClickListener() { public void onClick(View v) { nextPalette(); } });
        r2.addView(palBtn, lp());
        r2.addView(btn("Cargar paleta", new View.OnClickListener() { public void onClick(View v) { pick(REQ_PAL); } }), lp());
        root.addView(r2);

        LinearLayout rPng = new LinearLayout(this);
        rPng.addView(btn("Importar PNG/GIF", new View.OnClickListener() { public void onClick(View v) { pick(REQ_PNG); } }), lp());
        rPng.addView(btn("Fusionar archivos", new View.OnClickListener() { public void onClick(View v) { pickMerge(); } }), lp());
        rPng.addView(btn("Guardar paleta", new View.OnClickListener() { public void onClick(View v) { savePalette(); } }), lp());
        root.addView(rPng);

        LinearLayout r3 = new LinearLayout(this);
        final Spinner cs = new Spinner(this);
        String[] cn = new String[COLS.length];
        for (int i = 0; i < COLS.length; i++) cn[i] = COLS[i] + " columnas";
        cs.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, cn));
        cs.setSelection(1);
        cs.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                if (sheet != null && sheet.cols != COLS[pos]) { sheet.cols = COLS[pos]; sheet.rebuild(); sheet.requestLayout(); }
            }
            public void onNothingSelected(android.widget.AdapterView<?> p) { }
        });
        r3.addView(cs, lp());
        blockSpin = new Spinner(this);
        String[] bn = new String[BLOCKS.length];
        for (int i = 0; i < BLOCKS.length; i++) bn[i] = "Editar " + BLOCKS[i][0] + "×" + BLOCKS[i][1];
        blockSpin.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, bn));
        r3.addView(blockSpin, lp());
        root.addView(r3);

        LinearLayout r5 = new LinearLayout(this);
        r5.addView(btn("Cargar mapa Enigma", new View.OnClickListener() { public void onClick(View v) { pick(REQ_ENI); } }), lp());
        viewBtn = btn("Ver: hoja", new View.OnClickListener() { public void onClick(View v) { setView(!showingMap); } });
        r5.addView(viewBtn, lp());
        mapW = new Spinner(this);
        String[] mn = new String[MAPW.length];
        for (int i = 0; i < MAPW.length; i++) mn[i] = "Mapa " + MAPW[i] + " de ancho";
        mapW.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, mn));
        mapW.setSelection(5);
        mapW.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                if (mapView != null && mapView.cols != MAPW[pos]) { mapView.cols = MAPW[pos]; mapView.rebuild(); }
            }
            public void onNothingSelected(android.widget.AdapterView<?> p) { }
        });
        r5.addView(mapW, lp());
        saveMapBtn = btn("Guardar mapa", new View.OnClickListener() { public void onClick(View v) { saveMap(); } });
        saveMapBtn.setEnabled(false);
        r5.addView(saveMapBtn, lp());
        root.addView(r5);

        LinearLayout r6 = new LinearLayout(this);
        r6.addView(btn("Pintar en el mapa (todo el mapa)", new View.OnClickListener() { public void onClick(View v) { mapPaint(); } }), lp());
        root.addView(r6);

        LinearLayout r7 = new LinearLayout(this);
        r7.addView(btn("Mapeos y animación de sprites", new View.OnClickListener() { public void onClick(View v) {
            SpriteMapActivity.sharedTiles = data.clone();
            int[][] pp = new int[4][16];
            for (int l = 0; l < 4; l++) System.arraycopy(mapView.pal[l], 0, pp[l], 0, 16);
            SpriteMapActivity.sharedPal = pp;
            startActivity(new Intent(SpriteFileActivity.this, SpriteMapActivity.class));
        } }), lp());
        root.addView(r7);

        LinearLayout r4 = new LinearLayout(this);
        r4.addView(btn("+ baldosa", new View.OnClickListener() { public void onClick(View v) { resize(1); } }), lp());
        r4.addView(btn("− baldosa", new View.OnClickListener() { public void onClick(View v) { resize(-1); } }), lp());
        root.addView(r4);

        status = new TextView(this);
        status.setText("Abre un .nem, .kos, .kosm o un archivo crudo de baldosas. Toca una baldosa para editarla.");
        root.addView(status);

        sheet = new TileSheetView(this);
        sheet.listener = new TileSheetView.OnTile() { public void tile(int t) { editBlock(t); } };
        mapView = new TileMapView(this);
        mapView.listener = new TileMapView.OnCell() { public void cell(int x, int y, int w) { cellMenu(x, y, w); } };
        sv = new ScrollView(this);
        sv.addView(sheet, new ScrollView.LayoutParams(-1, -2));
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
        applyPalette();
    }

    private Button btn(String t, View.OnClickListener l) {
        Button x = new Button(this);
        x.setText(t); x.setTextSize(12); x.setOnClickListener(l);
        return x;
    }
    private static LinearLayout.LayoutParams lp() { return new LinearLayout.LayoutParams(0, -2, 1f); }

    private void pick(int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, req);
    }

    private byte[] readAll(Uri u) throws Exception {
        InputStream in = getContentResolver().openInputStream(u);
        if (in == null) throw new Exception("no se pudo abrir el archivo");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) { bo.write(buf, 0, n); if (bo.size() > 8 << 20) throw new Exception("archivo demasiado grande"); }
        } finally { in.close(); }
        return bo.toByteArray();
    }

    private String displayName(Uri u) {
        Cursor c = getContentResolver().query(u, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null);
        try { if (c != null && c.moveToFirst()) return c.getString(0); } finally { if (c != null) c.close(); }
        return "gráficos";
    }

    @Override protected void onActivityResult(int req, int res, Intent data0) {
        if (res != RESULT_OK || data0 == null) return;
        if (req == REQ_MERGE) { mergePicked(data0); return; }
        if (data0.getData() == null) return;
        Uri u = data0.getData();
        try {
            if (req == REQ_OPEN) {
                file = readAll(u);
                name = displayName(u);
                parse(detect());
            } else if (req == REQ_ENI) {
                askStart(readAll(u), displayName(u));
            } else if (req == REQ_SAVEMAP) {
                byte[] out = Enigma.encode(eniWords);
                OutputStream os = getContentResolver().openOutputStream(u, "wt");
                if (os == null) throw new Exception("no se pudo escribir");
                try { os.write(out); } finally { os.close(); }
                mapDirty = false;
                Toast.makeText(this, "Mapa guardado (" + out.length + " bytes, Enigma)", Toast.LENGTH_LONG).show();
            } else if (req == REQ_PNG) {
                final String png = displayName(u);
                PngImport.show(this, readAll(u), data, palPreset < 0 ? palFile : null, palLine, sheet.pal, new PngImport.Done() {
                    public void done(PngTiles.Result r, boolean append) { applyPng(r, append, png); }
                });
            } else if (req == REQ_SAVEPAL) {
                OutputStream os = getContentResolver().openOutputStream(u, "wt");
                if (os == null) throw new Exception("no se pudo escribir");
                try { os.write(palFile); } finally { os.close(); }
                Toast.makeText(this, "Paleta guardada (" + palFile.length + " bytes)", Toast.LENGTH_LONG).show();
            } else if (req == REQ_PAL) {
                palFile = readAll(u);
                palLine = 0;
                palPreset = -1;
                applyPalette();
            } else if (req == REQ_SAVE) {
                byte[] out = encode();
                if (out == null) throw new Exception("no se pudo comprimir");
                OutputStream os = getContentResolver().openOutputStream(u, "wt");
                if (os == null) throw new Exception("no se pudo escribir");
                try { os.write(out); } finally { os.close(); }
                dirty = false;
                Toast.makeText(this, "Guardado (" + out.length + " bytes" + ", " + FMT[fmt] + ")", Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void applyPng(PngTiles.Result r, boolean append, String png) {
        if (file == null) { file = new byte[0]; fmt = 1; }
        if (!append) { name = png; tail = new byte[0]; }
        imported = true; dirty = true;
        data = r.tiles;
        fmtBtn.setText("Formato: " + FMT[fmt]);
        saveBtn.setEnabled(true);
        saveMapBtn.setEnabled(true);
        sheet.sel = -1;
        if (!append && r.words == null) sheet.cols = r.cols;
        sheet.setData(data, data.length / 32);
        if (r.palette != null) { palFile = r.palette; palLine = 0; palPreset = -1; }
        mapView.tiles = data;
        applyPalette();
        if (r.words != null) {
            eniWords = r.words; eniStart = 0; eniName = png; mapDirty = true;
            saveMapBtn.setEnabled(true);
            refreshMapWords();
            mapView.cols = r.cols;
            setView(true);
        } else setView(false);
        info();
        Toast.makeText(this, r.added + " baldosas importadas. Pulsa Guardar para escribir los gráficos"
            + (r.words != null ? " y Guardar mapa para el mapa" : "") + (r.palette != null ? "; la paleta se guarda con Guardar paleta" : "") + ".", Toast.LENGTH_LONG).show();
    }

    private void savePalette() {
        if (palPreset >= 0 || palFile == null) { Toast.makeText(this, "No hay una paleta cargada ni creada desde un PNG.", Toast.LENGTH_SHORT).show(); return; }
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, name.replaceFirst("\\.[^.]*$", "") + " paleta.bin");
        startActivityForResult(i, REQ_SAVEPAL);
    }

    private static byte[] join(byte[] a, byte[] b) {
        byte[] r = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    /** Datos descomprimidos si 'f' es el formato del archivo cargado (consumiendo casi todo el archivo), si no null. */
    private byte[] tryFmt(int f) {
        int len = file.length;
        if (f == 1) {
            Nemesis.Block bl = Nemesis.decode(file, 0);
            return bl != null && bl.data.length > 0 && bl.data.length % 32 == 0 && bl.consumed <= len ? bl.data : null;
        }
        if (f == 2) {
            Kosinski.Block bl = Kosinski.decode(file, 0);
            return bl != null && bl.data.length > 0 && bl.consumed <= len + 2 ? bl.data : null;
        }
        if (f == 3) {
            Kosinski.Block bl = Kosinski.decodeModuled(file, 0);
            return bl != null && bl.data.length > 0 ? bl.data : null;
        }
        if (f == 4) {
            Ssc.Block bl = Ssc.decode(file, 0);
            return bl != null && bl.data.length > 0 ? bl.data : null;
        }
        if (f == 5) {
            Rnc.Block bl = Rnc.decode(file, 0);
            return bl != null && bl.data.length > 0 ? bl.data : null;
        }
        return null;
    }

    private int detect() {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        if (n.endsWith(".unc")) return 0;
        if (n.endsWith(".ssc")) return tryFmt(4) != null ? 4 : 0;
        if (n.endsWith(".rnc")) return tryFmt(5) != null ? 5 : 0;
        int[] order = n.endsWith(".kosm") ? new int[] {3, 1, 2} : n.endsWith(".kos") ? new int[] {2, 3, 1} : n.endsWith(".nem") ? new int[] {1, 3, 2} : new int[] {1, 3, 2};
        boolean byExt = n.endsWith(".kosm") || n.endsWith(".kos") || n.endsWith(".nem");
        for (int f : order) {
            byte[] d = tryFmt(f);
            if (d == null) continue;
            // Sin extensión conocida solo se acepta si el flujo ocupa casi todo el archivo (evita falsos positivos con datos crudos).
            if (byExt || endsNearEnd(f)) return f;
        }
        return 0;
    }

    private boolean endsNearEnd(int f) {
        int c = f == 1 ? Nemesis.decode(file, 0).consumed : f == 2 ? Kosinski.decode(file, 0).consumed : Kosinski.decodeModuled(file, 0).consumed;
        return file.length - c >= 0 && file.length - c < 16;
    }

    private byte[] encode() {
        if (fmt == 1) return Nemesis.encode(data);
        if (fmt == 2) return Kosinski.encode(join(data, tail));
        if (fmt == 3) return Kosinski.encodeModuled(join(data, tail));
        if (fmt == 4) return Ssc.encode(join(data, tail));
        if (fmt == 5) return Rnc.encode(join(data, tail));
        return join(data, tail);
    }

    private void parse(int f) {
        byte[] d = f == 0 ? null : tryFmt(f);
        if (f != 0 && d == null) {
            Toast.makeText(this, "No es un bloque " + FMT[f] + " válido: se abre como crudo.", Toast.LENGTH_LONG).show();
            f = 0;
        }
        if (d != null) {
            if (d.length % 32 != 0) { tail = Arrays.copyOfRange(d, d.length / 32 * 32, d.length); d = Arrays.copyOf(d, d.length / 32 * 32); }
            else tail = new byte[0];
            data = d;
        } else {
            int n = file.length / 32 * 32;
            data = Arrays.copyOf(file, n);
            tail = Arrays.copyOfRange(file, n, file.length);
        }
        fmt = f; dirty = false; imported = false;
        fmtBtn.setText("Formato: " + FMT[fmt]);
        saveBtn.setEnabled(true);
        saveMapBtn.setEnabled(true);
        sheet.sel = -1;
        sheet.setData(data, data.length / 32);
        mapView.tiles = data;
        if (mapView.words.length > 0) mapView.rebuild();
        info();
    }

    private void info() {
        status.setText(name + " — " + FMT[fmt] + ", " + data.length / 32 + " baldosas"
            + (tail.length > 0 ? " (+" + tail.length + " bytes sueltos)" : "") + (dirty ? " — modificado" : ""));
    }

    private void resize(int delta) {
        if (file == null) return;
        int n = data.length / 32 + delta;
        if (n < 1 || n > 4096) return;
        data = Arrays.copyOf(data, n * 32);
        dirty = true;
        mapView.tiles = data;
        sheet.setData(data, n);
        info();
    }

    private static final int[][] PRESETS = {
        gray(), {
        0x000000, 0x242424, 0x6D6D6D, 0xB6B6B6, 0xFFFFFF, 0xFF0000, 0xFF9200, 0xFFDB00, 0x00B600, 0x00DB92, 0x0092FF, 0x0000FF, 0x9200FF, 0xFF00DB, 0xB66D49, 0x6D4924 } };
    private static final String[] PRESET_NAMES = {"gris", "colores"};

    private static int[] gray() {
        int[] g = new int[16];
        for (int i = 0; i < 16; i++) g[i] = (i * 17) * 0x010101;
        return g;
    }

    private void nextPalette() {
        if (palFile != null && palFile.length >= 64 && palPreset == -1) {
            int lines = Math.min(4, palFile.length / 32);
            palLine++;
            if (palLine >= lines) { palLine = 0; palPreset = 0; }
        } else palPreset = (palPreset + 1) % PRESETS.length;
        applyPalette();
    }

    private void applyPalette() {
        int[] pal = sheet.pal;
        if (palPreset >= 0) {
            for (int i = 0; i < 16; i++) pal[i] = PRESETS[palPreset][i];
            palBtn.setText("Paleta: " + PRESET_NAMES[palPreset]);
        } else if (palFile != null) {
            for (int i = 0; i < 16; i++) {
                int o = palLine * 32 + i * 2;
                int w = o + 1 < palFile.length ? ((palFile[o] & 255) << 8) | (palFile[o + 1] & 255) : 0;
                pal[i] = (cv((w >> 1) & 7) << 16) | (cv((w >> 5) & 7) << 8) | cv((w >> 9) & 7);
            }
            palBtn.setText("Paleta: archivo, línea " + palLine);
        }
        sheet.rebuild();
        for (int l = 0; l < 4; l++)
            for (int i = 0; i < 16; i++) {
                if (palPreset < 0 && palFile != null) {
                    int o = l * 32 + i * 2;
                    int w = o + 1 < palFile.length ? ((palFile[o] & 255) << 8) | (palFile[o + 1] & 255) : 0;
                    mapView.pal[l][i] = (cv((w >> 1) & 7) << 16) | (cv((w >> 5) & 7) << 8) | cv((w >> 9) & 7);
                } else mapView.pal[l][i] = sheet.pal[i];
            }
        mapView.tiles = data;
        if (mapView.words.length > 0) mapView.rebuild();
    }

    private void setView(boolean map) {
        if (map && mapView.words.length == 0) { Toast.makeText(this, "Primero carga un mapa Enigma.", Toast.LENGTH_SHORT).show(); return; }
        showingMap = map;
        sv.removeAllViews();
        if (map) { mapView.tiles = data; mapView.rebuild(); sv.addView(mapView, new ScrollView.LayoutParams(-1, -2)); }
        else sv.addView(sheet, new ScrollView.LayoutParams(-1, -2));
        viewBtn.setText("Ver: " + (map ? "mapa" : "hoja"));
    }

    private void loadEnigma(byte[] f, String nm, int start) {
        Enigma.Map m = Enigma.decode(f, 0, 0);
        if (m == null || m.words.length == 0) { Toast.makeText(this, "No es un mapa Enigma válido.", Toast.LENGTH_LONG).show(); return; }
        eniFile = f; eniStart = start; eniName = nm;
        int n = m.words.length, w = n % 40 == 0 ? 40 : n % 64 == 0 ? 64 : n % 32 == 0 ? 32 : n % 20 == 0 ? 20 : 16;
        eniWords = m.words; mapDirty = false; saveMapBtn.setEnabled(true);
        refreshMapWords();
        mapView.cols = w;
        for (int i = 0; i < MAPW.length; i++) if (MAPW[i] == w) mapW.setSelection(i);
        mapView.tiles = data;
        mapView.rebuild();
        setView(true);
        status.setText("Mapa " + nm + " — " + n + " entradas (" + w + "×" + (n + w - 1) / w + ")" + (start != 0 ? ", baldosa inicial " + Integer.toHexString(start) : "")
            + (data.length == 0 ? ". Abre antes los gráficos (.nem, .kos, .kosm o crudo) para ver las baldosas." : ""));
    }

    private void refreshMapWords() {
        int[] d = new int[eniWords.length];
        for (int i = 0; i < d.length; i++) d[i] = (eniWords[i] + eniStart) & 0xFFFF;
        mapView.words = d;
    }

    private void askStart(final byte[] f, final String nm) {
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setText(Integer.toHexString(eniStart));
        et.setHint("hex, p. ej. 0 o 2A0");
        new AlertDialog.Builder(this)
            .setTitle("Baldosa inicial del mapa")
            .setMessage("Número (hex) de la baldosa donde el juego carga estos gráficos en la VRAM. Se suma a cada entrada; con 0 se ven los índices tal cual.")
            .setView(et)
            .setPositiveButton("Aceptar", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                int v = 0;
                try { v = Integer.parseInt(et.getText().toString().trim(), 16); } catch (Exception e) { }
                loadEnigma(f, nm, v);
            } })
            .setNegativeButton("Cancelar", null)
            .show();
    }

    private static int cv(int v3) { return v3 * 255 / 7; }

    /** Paleta de 16 colores, zoom y la cuadrícula de píxeles dentro de un ScrollView. */
    private ScrollView editorView(final PixelEditor ed, int w) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(16, 8, 16, 8);
        final TextView sel = new TextView(this);
        sel.setText("Color 1 seleccionado (0 = transparente)");
        box.addView(sel);
        LinearLayout[] rows = {new LinearLayout(this), new LinearLayout(this)};
        for (int i = 0; i < 16; i++) {
            final int ci = i;
            Button c = new Button(this);
            c.setText(Integer.toHexString(i).toUpperCase());
            c.setMinWidth(0); c.setMinimumWidth(0); c.setPadding(0, 0, 0, 0);
            c.setBackgroundColor(i == 0 ? 0xFF404040 : ed.pal[i]);
            int lum = ((ed.pal[i] >> 16 & 255) * 3 + (ed.pal[i] >> 8 & 255) * 6 + (ed.pal[i] & 255)) / 10;
            c.setTextColor(i != 0 && lum > 128 ? 0xFF000000 : 0xFFFFFFFF);
            c.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { ed.sel = ci; sel.setText("Color " + Integer.toHexString(ci).toUpperCase() + " seleccionado" + (ci == 0 ? " (transparente)" : "")); }
            });
            rows[i / 8].addView(c, new LinearLayout.LayoutParams(0, (int) (40 * getResources().getDisplayMetrics().density), 1f));
        }
        box.addView(rows[0]);
        box.addView(rows[1]);
        ed.cellPx = Math.max(8, (getResources().getDisplayMetrics().widthPixels - 120) / w);
        LinearLayout zr = new LinearLayout(this);
        zr.addView(btn("Zoom −", new View.OnClickListener() {
            public void onClick(View v) { ed.cellPx = Math.max(4, ed.cellPx * 2 / 3); ed.requestLayout(); ed.invalidate(); } }), lp());
        zr.addView(btn("Zoom +", new View.OnClickListener() {
            public void onClick(View v) { ed.cellPx = Math.min(160, ed.cellPx * 3 / 2 + 1); ed.requestLayout(); ed.invalidate(); } }), lp());
        final Button mv = btn("Pintar", null);
        mv.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { ed.pan = !ed.pan; mv.setText(ed.pan ? "Mover" : "Pintar"); } });
        zr.addView(mv, lp());
        box.addView(zr);
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.addView(ed, new HorizontalScrollView.LayoutParams(-2, -2));
        box.addView(hsv);
        ScrollView dsv = new ScrollView(this);
        dsv.addView(box);
        return dsv;
    }

    private void editBlock(int tile) {
        final int bw = BLOCKS[blockSpin.getSelectedItemPosition()][0], bh = BLOCKS[blockSpin.getSelectedItemPosition()][1];
        final int cols = sheet.cols, total = data.length / 32;
        final int w = bw * 8, h = bh * 8;
        final int tx = tile % cols, ty = tile / cols;
        final PixelEditor ed = new PixelEditor(this, w, h);
        System.arraycopy(sheet.pal, 0, ed.pal, 0, 16);
        for (int i = 1; i < 16; i++) ed.pal[i] |= 0xFF000000;
        final int[] map = new int[bw * bh];
        for (int cy = 0; cy < bh; cy++)
            for (int cx = 0; cx < bw; cx++) {
                int t = (ty + cy) * cols + tx + cx;
                boolean ok = tx + cx < cols && t < total;
                map[cy * bw + cx] = ok ? t : -1;
                if (ok) PixelEditor.tileToPixels(Arrays.copyOfRange(data, t * 32, t * 32 + 32), ed.idx, w, cx * 8, cy * 8);
            }
        sheet.sel = tile; sheet.selW = bw; sheet.selH = bh; sheet.invalidate();

        ScrollView dsv = editorView(ed, w);

        new AlertDialog.Builder(this)
            .setTitle("Baldosa " + tile + (bw * bh > 1 ? " (" + bw + "×" + bh + ")" : ""))
            .setView(dsv)
            .setPositiveButton("Aplicar", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int which) {
                    for (int cy = 0; cy < bh; cy++)
                        for (int cx = 0; cx < bw; cx++) {
                            int t = map[cy * bw + cx];
                            if (t < 0) continue;
                            byte[] nt = new byte[32];
                            PixelEditor.pixelsToTile(ed.idx, w, cx * 8, cy * 8, nt);
                            if (!Arrays.equals(nt, Arrays.copyOfRange(data, t * 32, t * 32 + 32))) {
                                System.arraycopy(nt, 0, data, t * 32, 32);
                                dirty = true;
                            }
                        }
                    sheet.rebuild(); info();
                }
            })
            .setNegativeButton("Cancelar", null)
            .show();
    }

    private void save() {
        if (file == null) return;
        int sel = saveChoice;
        if (SAVE_FMT[sel] != fmt)
            for (int i = 0; i < SAVE_FMT.length; i++) if (SAVE_FMT[i] == fmt) { sel = i; break; }
        final int[] pick = {sel};
        new AlertDialog.Builder(this)
            .setTitle("Guardar " + data.length / 32 + " baldosas como")
            .setSingleChoiceItems(SAVE_NAMES, sel, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int which) { pick[0] = which; }
            })
            .setPositiveButton("Guardar", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int which) { createSaveFile(pick[0]); }
            })
            .setNegativeButton("Cancelar", null)
            .show();
    }

    private void createSaveFile(int choice) {
        if (SAVE_FMT[choice] == 3 && data.length + tail.length > 0xFFFF) {
            Toast.makeText(this, "KosinskiM admite como máximo 65535 bytes (2047 baldosas). Elegí otro formato.", Toast.LENGTH_LONG).show();
            return;
        }
        saveChoice = choice;
        fmt = SAVE_FMT[choice];
        fmtBtn.setText("Formato: " + FMT[fmt]);
        imported = true;             // desde aquí «Formato» solo cambia cómo se guarda: no vuelve a leer el archivo original
        info();
        String base = name.replaceFirst("\\.[^.]*$", "");
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, base + SAVE_EXT[choice]);
        startActivityForResult(i, REQ_SAVE);
    }

    private void pickMerge() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        Toast.makeText(this, "Elegí uno o varios archivos (mantené pulsado para marcar varios).", Toast.LENGTH_LONG).show();
        startActivityForResult(i, REQ_MERGE);
    }

    private void mergePicked(Intent r) {
        final java.util.List<Uri> uris = new java.util.ArrayList<Uri>();
        if (r.getClipData() != null)
            for (int k = 0; k < r.getClipData().getItemCount(); k++) uris.add(r.getClipData().getItemAt(k).getUri());
        else if (r.getData() != null) uris.add(r.getData());
        if (uris.isEmpty()) return;
        try {
            final java.util.List<String> names = new java.util.ArrayList<String>();
            final java.util.List<byte[]> files = new java.util.ArrayList<byte[]>();
            for (Uri u : uris) {
                String n = displayName(u);
                int at = 0;          // ordenados por nombre: 1, 2, 3…
                while (at < names.size() && TileMerge.compareNames(names.get(at), n) <= 0) at++;
                names.add(at, n);
                files.add(at, readAll(u));
            }
            merge(names, files);
        } catch (Exception e) {
            Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** Añade las baldosas de cada archivo (descomprimido según su formato) al final de las abiertas. */
    private void merge(java.util.List<String> names, java.util.List<byte[]> files) {
        byte[] all = data.clone();
        StringBuilder rep = new StringBuilder();
        if (all.length > 0) rep.append(range(0, all.length / 32)).append("  ").append(name).append('\n');
        byte[] oldFile = file, oldTail = tail;
        String oldName = name;
        int added = 0, firstFmt = -1;
        for (int k = 0; k < files.size(); k++) {
            file = files.get(k);
            name = names.get(k);
            int f = detect();
            byte[] d = f == 0 ? file : tryFmt(f);
            int n = d.length / 32;
            if (n == 0) { rep.append("Omitido (no tiene ni una baldosa): ").append(name).append('\n'); continue; }
            if (all.length / 32 + n > 4096) { rep.append("Omitido (se pasan las 4096 baldosas): ").append(name).append('\n'); continue; }
            rep.append(range(all.length / 32, n)).append("  ").append(name).append(" (").append(FMT[f]).append(')');
            if (d.length % 32 != 0) rep.append(" — se descartan ").append(d.length % 32).append(" bytes sueltos");
            rep.append('\n');
            all = join(all, Arrays.copyOf(d, n * 32));
            if (firstFmt < 0) firstFmt = f;
            added++;
        }
        file = oldFile; name = oldName; tail = oldTail;
        if (added > 0) {
            if (file == null) { file = new byte[0]; name = names.get(0); fmt = firstFmt; }
            if (tail.length > 0) { rep.append("Se descartan ").append(tail.length).append(" bytes sueltos del archivo abierto.\n"); tail = new byte[0]; }
            data = all; dirty = true; imported = true;
            fmtBtn.setText("Formato: " + FMT[fmt]);
            saveBtn.setEnabled(true);
            saveMapBtn.setEnabled(true);
            sheet.sel = -1;
            sheet.setData(data, data.length / 32);
            mapView.tiles = data;
            if (mapView.words.length > 0) mapView.rebuild();
            setView(false);
            info();
            rep.append("\nTotal: ").append(data.length / 32).append(" baldosas. Tocá «Guardar» para escribirlas en un solo archivo.");
        }
        new AlertDialog.Builder(this).setTitle(added > 0 ? "Archivos fusionados" : "No se fusionó nada")
                .setMessage(rep.toString()).setPositiveButton("OK", null).show();
    }

    private static String range(int from, int n) {
        return String.format("$%03X–$%03X", from, from + n - 1);
    }

    /** Sin mapa cargado: uno secuencial con las baldosas de la hoja (baldosa 0, 1, 2…), de ancho = columnas de la hoja y línea de paleta actual. */
    private void makeSequentialMap() {
        int n = data.length / 32, w = Math.max(1, sheet.cols);
        eniWords = new int[(n + w - 1) / w * w];
        for (int i = 0; i < eniWords.length; i++) eniWords[i] = (i < n ? i : 0) | (palLine & 3) << 13;
        eniStart = 0; eniName = name; mapDirty = true;
        refreshMapWords();
        mapView.cols = w;
        mapView.tiles = data;
    }

    private void saveMap() {
        if (eniWords == null) {
            if (data.length == 0) { Toast.makeText(this, "Abre antes unos gráficos o importa un PNG.", Toast.LENGTH_SHORT).show(); return; }
            makeSequentialMap();
            Toast.makeText(this, "No había mapa: se crea uno con las " + data.length / 32 + " baldosas en orden (" + sheet.cols + " por fila).", Toast.LENGTH_LONG).show();
        }
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, (eniName.isEmpty() ? "mapa" : eniName.replaceFirst("\\.[^.]*$", "")) + ".eni");
        startActivityForResult(i, REQ_SAVEMAP);
    }

    private void cellMenu(final int x, final int y, final int w) {
        final int bw = BLOCKS[blockSpin.getSelectedItemPosition()][0], bh = BLOCKS[blockSpin.getSelectedItemPosition()][1];
        String info = "Celda " + x + "," + y + " — baldosa " + (w & 0x7FF) + ", paleta " + ((w >> 13) & 3)
            + ((w & 0x8000) != 0 ? ", prioridad" : "") + ((w & 0x800) != 0 ? ", flip X" : "") + ((w & 0x1000) != 0 ? ", flip Y" : "");
        new AlertDialog.Builder(this).setTitle(info)
            .setItems(new String[] { "Editar los gráficos (" + bw + "×" + bh + " celdas, según «Editar» de arriba)", "Cambiar la entrada del mapa (baldosa, paleta, flips)" },
                new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int which) {
                    if (which == 0) editFromMap(x, y); else editEntry(x, y);
                } })
            .setNegativeButton("Cerrar", null).show();
    }

    /** Edita los píxeles tal como se ven en el mapa (con flips); al aplicar se escriben en las baldosas deshaciendo el flip. */
    private void editFromMap(int x, int y) {
        if (data.length == 0) { Toast.makeText(this, "Abre antes los gráficos.", Toast.LENGTH_SHORT).show(); return; }
        final int bw = BLOCKS[blockSpin.getSelectedItemPosition()][0], bh = BLOCKS[blockSpin.getSelectedItemPosition()][1];
        final int cols = mapView.cols, w = bw * 8, h = bh * 8, nt = data.length / 32;
        final int[] cells = new int[bw * bh];            // índice en el mapa o -1
        final PixelEditor ed = new PixelEditor(this, w, h);
        int first = (y * cols + x < mapView.words.length) ? mapView.words[y * cols + x] : 0;
        int line = (first >> 13) & 3;
        for (int i = 0; i < 16; i++) ed.pal[i] = mapView.pal[line][i] | 0xFF000000;
        final int[] tmp = new int[64];
        for (int cy = 0; cy < bh; cy++)
            for (int cx = 0; cx < bw; cx++) {
                int k = (y + cy) * cols + x + cx;
                boolean ok = x + cx < cols && k < mapView.words.length && (mapView.words[k] & 0x7FF) < nt;
                cells[cy * bw + cx] = ok ? k : -1;
                if (!ok) continue;
                int e = mapView.words[k], t = e & 0x7FF;
                PixelEditor.tileToPixels(Arrays.copyOfRange(data, t * 32, t * 32 + 32), tmp, 8, 0, 0);
                for (int py = 0; py < 8; py++)
                    for (int px = 0; px < 8; px++) {
                        int sx = (e & 0x800) != 0 ? 7 - px : px, sy = (e & 0x1000) != 0 ? 7 - py : py;
                        ed.idx[(cy * 8 + py) * w + cx * 8 + px] = tmp[sy * 8 + sx];
                    }
            }
        ScrollView dsv = editorView(ed, w);
        new AlertDialog.Builder(this)
            .setTitle("Gráficos desde el mapa (" + bw + "×" + bh + ")")
            .setView(dsv)
            .setPositiveButton("Aplicar", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int which) {
                    int[] flat = new int[64];
                    for (int cy = 0; cy < bh; cy++)
                        for (int cx = 0; cx < bw; cx++) {
                            int k = cells[cy * bw + cx];
                            if (k < 0) continue;
                            int e = mapView.words[k], t = e & 0x7FF;
                            for (int py = 0; py < 8; py++)
                                for (int px = 0; px < 8; px++) {
                                    int sx = (e & 0x800) != 0 ? 7 - px : px, sy = (e & 0x1000) != 0 ? 7 - py : py;
                                    flat[sy * 8 + sx] = ed.idx[(cy * 8 + py) * w + cx * 8 + px];
                                }
                            byte[] nt2 = new byte[32];
                            PixelEditor.pixelsToTile(flat, 8, 0, 0, nt2);
                            if (!Arrays.equals(nt2, Arrays.copyOfRange(data, t * 32, t * 32 + 32))) {
                                System.arraycopy(nt2, 0, data, t * 32, 32);
                                dirty = true;
                            }
                        }
                    sheet.rebuild(); mapView.rebuild(); info();
                }
            })
            .setNegativeButton("Cancelar", null)
            .show();
    }

    /** Cambia a mano la entrada del mapa de una celda: baldosa, línea de paleta, prioridad y flips. */
    private void editEntry(final int x, final int y) {
        final int k = y * mapView.cols + x;
        if (k >= eniWords.length) return;
        final int e = eniWords[k];
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(24, 8, 24, 8);
        TextView t1 = new TextView(this);
        t1.setText("Baldosa (hex, tal como está en el archivo; la baldosa inicial " + Integer.toHexString(eniStart) + " se suma al verlo)");
        box.addView(t1);
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setText(Integer.toHexString(e & 0x7FF));
        box.addView(et);
        final Spinner ps = new Spinner(this);
        ps.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, new String[] { "Paleta 0", "Paleta 1", "Paleta 2", "Paleta 3" }));
        ps.setSelection((e >> 13) & 3);
        box.addView(ps);
        final android.widget.CheckBox pr = new android.widget.CheckBox(this); pr.setText("Prioridad alta"); pr.setChecked((e & 0x8000) != 0); box.addView(pr);
        final android.widget.CheckBox fx = new android.widget.CheckBox(this); fx.setText("Flip horizontal"); fx.setChecked((e & 0x800) != 0); box.addView(fx);
        final android.widget.CheckBox fy = new android.widget.CheckBox(this); fy.setText("Flip vertical"); fy.setChecked((e & 0x1000) != 0); box.addView(fy);
        new AlertDialog.Builder(this).setTitle("Entrada del mapa " + x + "," + y).setView(box)
            .setPositiveButton("Aplicar", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int which) {
                int t = e & 0x7FF;
                try { t = Integer.parseInt(et.getText().toString().trim(), 16) & 0x7FF; } catch (Exception ex) { }
                eniWords[k] = (pr.isChecked() ? 0x8000 : 0) | (ps.getSelectedItemPosition() << 13) | (fy.isChecked() ? 0x1000 : 0) | (fx.isChecked() ? 0x800 : 0) | t;
                mapDirty = true;
                refreshMapWords(); mapView.rebuild();
            } })
            .setNegativeButton("Cancelar", null).show();
    }

    /** Pantalla completa: todo el mapa compuesto como un solo lienzo; lo pintado vuelve a las baldosas. */
    private void mapPaint() {
        if (mapView.words.length == 0) { Toast.makeText(this, "Primero carga un mapa Enigma.", Toast.LENGTH_SHORT).show(); return; }
        if (data.length == 0) { Toast.makeText(this, "Abre antes los gráficos.", Toast.LENGTH_SHORT).show(); return; }
        final int cols = mapView.cols, rows = mapView.rows(), nt = data.length / 32;
        final int W = cols * 8, H = rows * 8;
        final int[] words = mapView.words;
        final PixelEditor ed = new PixelEditor(this, W, H);
        ed.lineMap = new byte[cols * rows];
        ed.pals = mapView.pal;
        final boolean[] ok = new boolean[cols * rows];
        final int[] tmp = new int[64];
        for (int k = 0; k < words.length; k++) {
            int e = words[k], t = e & 0x7FF, cx = k % cols, cy = k / cols;
            ed.lineMap[k] = (byte) ((e >> 13) & 3);
            if (t >= nt) continue;
            ok[k] = true;
            PixelEditor.tileToPixels(Arrays.copyOfRange(data, t * 32, t * 32 + 32), tmp, 8, 0, 0);
            for (int py = 0; py < 8; py++)
                for (int px = 0; px < 8; px++) {
                    int sx = (e & 0x800) != 0 ? 7 - px : px, sy = (e & 0x1000) != 0 ? 7 - py : py;
                    ed.idx[(cy * 8 + py) * W + cx * 8 + px] = tmp[sy * 8 + sx];
                }
        }
        final int[] orig = ed.idx.clone();
        final int[] pickLine = {0};
        for (int i = 0; i < 16; i++) ed.pal[i] = mapView.pal[0][i];

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(8, 8, 8, 8);
        final TextView info = new TextView(this);
        info.setText("Color 1 (0 = transparente). Los cambios en una baldosa que se repite se ven en todas sus copias al aplicar.");
        info.setTextSize(11);
        box.addView(info);
        final Button[] pk = new Button[16];
        LinearLayout[] pr = {new LinearLayout(this), new LinearLayout(this)};
        for (int i = 0; i < 16; i++) {
            final int ci = i;
            Button c = new Button(this);
            c.setText(Integer.toHexString(i).toUpperCase());
            c.setMinWidth(0); c.setMinimumWidth(0); c.setPadding(0, 0, 0, 0);
            c.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                ed.sel = ci; if (ed.tool == 1) ed.tool = 0;
                info.setText("Color " + Integer.toHexString(ci).toUpperCase() + (ci == 0 ? " (transparente)" : ""));
            } });
            pk[i] = c;
            pr[i / 8].addView(c, new LinearLayout.LayoutParams(0, (int) (36 * getResources().getDisplayMetrics().density), 1f));
        }
        final Runnable recolor = new Runnable() { public void run() {
            for (int i = 0; i < 16; i++) {
                int col = mapView.pal[pickLine[0]][i] | 0xFF000000;
                pk[i].setBackgroundColor(i == 0 ? 0xFF404040 : col);
                int lum = ((col >> 16 & 255) * 3 + (col >> 8 & 255) * 6 + (col & 255)) / 10;
                pk[i].setTextColor(i != 0 && lum > 128 ? 0xFF000000 : 0xFFFFFFFF);
            }
        } };
        recolor.run();
        box.addView(pr[0]); box.addView(pr[1]);

        LinearLayout tr = new LinearLayout(this);
        final Button toolB = btn("Lápiz", null);
        toolB.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            ed.pan = false;
            ed.tool = (ed.tool + 1) % 3;
            toolB.setText(ed.tool == 0 ? "Lápiz" : ed.tool == 1 ? "Cuentagotas" : "Relleno");
        } });
        tr.addView(toolB, lp());
        final Button panB = btn("Pintar", null);
        panB.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { ed.pan = !ed.pan; panB.setText(ed.pan ? "Mover" : "Pintar"); } });
        tr.addView(panB, lp());
        tr.addView(btn("Zoom −", new View.OnClickListener() { public void onClick(View v) {
            ed.cellPx = Math.max(1, ed.cellPx * 2 / 3); ed.requestLayout(); ed.invalidate(); } }), lp());
        tr.addView(btn("Zoom +", new View.OnClickListener() { public void onClick(View v) {
            ed.cellPx = Math.min(80, ed.cellPx * 3 / 2 + 1); ed.requestLayout(); ed.invalidate(); } }), lp());
        final Button lineB = btn("Colores: paleta 0", null);
        lineB.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            pickLine[0] = (pickLine[0] + 1) & 3; lineB.setText("Colores: paleta " + pickLine[0]); recolor.run(); } });
        tr.addView(lineB, lp());
        box.addView(tr);
        ed.onPick = new PixelEditor.OnPick() { public void picked(int i) {
            info.setText("Color " + Integer.toHexString(i).toUpperCase() + " tomado"); ed.tool = 0; toolB.setText("Lápiz"); } };

        ed.cellPx = Math.max(1, (getResources().getDisplayMetrics().widthPixels - 40) / W);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.addView(ed, new HorizontalScrollView.LayoutParams(-2, -2));
        ScrollView vs = new ScrollView(this);
        vs.addView(hs);
        box.addView(vs, new LinearLayout.LayoutParams(-1, 0, 1f));

        AlertDialog dlg = new AlertDialog.Builder(this)
            .setTitle("Pintar en el mapa (" + cols + "×" + rows + " baldosas)")
            .setView(box)
            .setPositiveButton("Aplicar", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int which) {
                    int[] flat = new int[64];
                    int changedTiles = 0, shared = 0;
                    java.util.HashMap<Integer, byte[]> written = new java.util.HashMap<Integer, byte[]>();
                    for (int k = 0; k < words.length; k++) {
                        if (!ok[k]) continue;
                        int cx = k % cols, cy = k / cols;
                        boolean ch = false;
                        for (int py = 0; py < 8 && !ch; py++)
                            for (int px = 0; px < 8; px++)
                                if (ed.idx[(cy * 8 + py) * W + cx * 8 + px] != orig[(cy * 8 + py) * W + cx * 8 + px]) { ch = true; break; }
                        if (!ch) continue;
                        int e = words[k], t = e & 0x7FF;
                        for (int py = 0; py < 8; py++)
                            for (int px = 0; px < 8; px++) {
                                int sx = (e & 0x800) != 0 ? 7 - px : px, sy = (e & 0x1000) != 0 ? 7 - py : py;
                                flat[sy * 8 + sx] = ed.idx[(cy * 8 + py) * W + cx * 8 + px];
                            }
                        byte[] nt2 = new byte[32];
                        PixelEditor.pixelsToTile(flat, 8, 0, 0, nt2);
                        byte[] prev = written.get(t);
                        if (prev != null && !Arrays.equals(prev, nt2)) shared++;
                        written.put(t, nt2);
                        System.arraycopy(nt2, 0, data, t * 32, 32);
                    }
                    changedTiles = written.size();
                    if (changedTiles > 0) dirty = true;
                    sheet.rebuild(); mapView.rebuild(); info();
                    Toast.makeText(SpriteFileActivity.this, changedTiles + " baldosas modificadas"
                        + (shared > 0 ? " (" + shared + " con ediciones distintas en copias de la misma baldosa: se quedó la última)" : "") + ". Pulsa Guardar para escribir el archivo.", Toast.LENGTH_LONG).show();
                }
            })
            .setNegativeButton("Cancelar", null)
            .create();
        dlg.show();
        dlg.getWindow().setLayout(-1, -1);
    }
}
