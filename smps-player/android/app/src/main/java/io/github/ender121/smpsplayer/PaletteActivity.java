package io.github.ender121.smpsplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Editor de paletas de Mega Drive: 4 líneas x 16 colores, 9 bits (0BGR, 3 bits por canal). */
public class PaletteActivity extends Activity {
    static final int REQ_OPEN = 1, REQ_SAVE_BIN = 2, REQ_SAVE_ASM = 3, REQ_SAVE_C = 4;
    int[] pal = new int[64];                 // valores 0x0BGR
    int sel = 0, rangeStart = -1;
    int[] clip = new int[16];
    int clipColor = 0;
    List<int[]> undo = new ArrayList<int[]>();
    boolean rangeMode;
    String baseName = "paleta";

    Grid grid;
    SeekBar sr, sg, sb;
    TextView lr, lg, lb, info;
    EditText hex;
    boolean updating;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Editor de paletas");
        // paleta inicial: gris a negro
        for (int i = 0; i < 64; i++) { int v = (i % 16) * 7 / 15; pal[i] = (v << 9) | (v << 5) | (v << 1); }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(8, 8, 8, 8);

        LinearLayout r1 = new LinearLayout(this);
        r1.addView(btn("Abrir", new View.OnClickListener() { public void onClick(View v) { open(); } }), w());
        r1.addView(btn("Guardar .bin", new View.OnClickListener() { public void onClick(View v) { save(REQ_SAVE_BIN, baseName + ".bin"); } }), w());
        r1.addView(btn("Exportar…", new View.OnClickListener() { public void onClick(View v) { export(); } }), w());
        r1.addView(btn("Deshacer", new View.OnClickListener() { public void onClick(View v) { undo(); } }), w());
        root.addView(r1);

        grid = new Grid(this);
        root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1f));

        info = new TextView(this);
        info.setTextSize(13);
        root.addView(info);

        lr = new TextView(this); lg = new TextView(this); lb = new TextView(this);
        sr = seek(); sg = seek(); sb = seek();
        root.addView(row(lr, sr));
        root.addView(row(lg, sg));
        root.addView(row(lb, sb));

        LinearLayout hx = new LinearLayout(this);
        hx.addView(label("Hex 0BGR $"));
        hex = new EditText(this);
        hex.setSingleLine(true);
        hex.setTextSize(14);
        hex.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int a, android.view.KeyEvent e) { applyHex(); return false; } });
        hx.addView(hex, new LinearLayout.LayoutParams(0, -2, 1f));
        hx.addView(btn("OK", new View.OnClickListener() { public void onClick(View v) { applyHex(); } }));
        root.addView(hx);

        LinearLayout r2 = new LinearLayout(this), r3 = new LinearLayout(this);
        r2.addView(btn("Copiar color", new View.OnClickListener() { public void onClick(View v) { clipColor = pal[sel]; toast("Color copiado"); } }), w());
        r2.addView(btn("Pegar color", new View.OnClickListener() { public void onClick(View v) { push(); pal[sel] = clipColor; refresh(); } }), w());
        r2.addView(btn("Degradé…", new View.OnClickListener() { public void onClick(View v) {
            rangeMode = true; rangeStart = sel; toast("Tocá el color final del degradé"); grid.invalidate(); } }), w());
        r3.addView(btn("Copiar línea", new View.OnClickListener() { public void onClick(View v) { System.arraycopy(pal, (sel / 16) * 16, clip, 0, 16); toast("Línea " + (sel / 16) + " copiada"); } }), w());
        r3.addView(btn("Pegar línea", new View.OnClickListener() { public void onClick(View v) { push(); System.arraycopy(clip, 0, pal, (sel / 16) * 16, 16); refresh(); } }), w());
        r3.addView(btn("Más…", new View.OnClickListener() { public void onClick(View v) { more(); } }), w());
        root.addView(r2);
        root.addView(r3);
        setContentView(root);
        refresh();
    }

    private LinearLayout.LayoutParams w() { return new LinearLayout.LayoutParams(0, -2, 1f); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    private TextView label(String s) { TextView t = new TextView(this); t.setText(s); t.setPadding(0, 0, 8, 0); return t; }

    private Button btn(String t, View.OnClickListener l) {
        Button x = new Button(this); x.setText(t); x.setAllCaps(false); x.setTextSize(12); x.setOnClickListener(l); return x;
    }

    private SeekBar seek() {
        SeekBar s = new SeekBar(this);
        s.setMax(7);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b, int p, boolean user) {
                if (!user || updating) return;
                int v = (sb.getProgress() << 9) | (sg.getProgress() << 5) | (sr.getProgress() << 1);
                pal[sel] = v;
                refresh();
            }
            public void onStartTrackingTouch(SeekBar b) { push(); }
            public void onStopTrackingTouch(SeekBar b) {}
        });
        return s;
    }

    private LinearLayout row(TextView l, SeekBar s) {
        LinearLayout r = new LinearLayout(this);
        l.setMinWidth(90);
        r.addView(l);
        r.addView(s, new LinearLayout.LayoutParams(0, -2, 1f));
        return r;
    }

    private void push() {
        undo.add(pal.clone());
        if (undo.size() > 60) undo.remove(0);
    }

    private void undo() {
        if (undo.isEmpty()) { toast("Nada que deshacer"); return; }
        pal = undo.remove(undo.size() - 1);
        refresh();
    }

    private void applyHex() {
        try {
            int v = Integer.parseInt(hex.getText().toString().trim().replace("$", "").replace("0x", ""), 16);
            push();
            pal[sel] = v & 0xEEE;
            refresh();
        } catch (Exception e) { toast("Hex inválido"); }
    }

    static int r3(int v) { return (v >> 1) & 7; }
    static int g3(int v) { return (v >> 5) & 7; }
    static int b3(int v) { return (v >> 9) & 7; }
    static int argb(int v) { return 0xFF000000 | ((r3(v) * 255 / 7) << 16) | ((g3(v) * 255 / 7) << 8) | (b3(v) * 255 / 7); }

    private void refresh() {
        int v = pal[sel];
        updating = true;
        sr.setProgress(r3(v)); sg.setProgress(g3(v)); sb.setProgress(b3(v));
        updating = false;
        lr.setText("R " + r3(v)); lg.setText("G " + g3(v)); lb.setText("B " + b3(v));
        hex.setText(String.format("%04X", v));
        info.setText(String.format("Línea %d, color %d  ($%04X)  RGB %d,%d,%d", sel / 16, sel % 16, v, (argb(v) >> 16) & 255, (argb(v) >> 8) & 255, argb(v) & 255)
            + (rangeMode ? "  — elegí el color final" : ""));
        grid.invalidate();
    }

    private void gradient(int a, int z) {
        if (a == z) return;
        push();
        int n = Math.abs(z - a), dir = z > a ? 1 : -1;
        int va = pal[a], vz = pal[z];
        for (int i = 0; i <= n; i++) {
            int r = Math.round(r3(va) + (r3(vz) - r3(va)) * (float) i / n);
            int g = Math.round(g3(va) + (g3(vz) - g3(va)) * (float) i / n);
            int b = Math.round(b3(va) + (b3(vz) - b3(va)) * (float) i / n);
            pal[a + dir * i] = (b << 9) | (g << 5) | (r << 1);
        }
    }

    private void more() {
        final String[] items = { "Invertir orden de la línea", "Aclarar línea (+1)", "Oscurecer línea (-1)", "Intercambiar con color copiado", "Fundido a negro (línea)", "Escala de grises (línea)" };
        new AlertDialog.Builder(this).setItems(items, new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface d, int which) {
                push();
                int base = (sel / 16) * 16;
                if (which == 0) { for (int i = 0; i < 8; i++) { int t = pal[base + i]; pal[base + i] = pal[base + 15 - i]; pal[base + 15 - i] = t; } }
                else if (which == 1 || which == 2) {
                    int dlt = which == 1 ? 1 : -1;
                    for (int i = 0; i < 16; i++) { int v = pal[base + i]; pal[base + i] = (cl(b3(v) + dlt) << 9) | (cl(g3(v) + dlt) << 5) | (cl(r3(v) + dlt) << 1); }
                } else if (which == 3) { int t = pal[sel]; pal[sel] = clipColor; clipColor = t; }
                else if (which == 4) { for (int i = 0; i < 16; i++) { int v = pal[base + i]; int f = 15 - i; pal[base + i] = (b3(v) * f / 15 << 9) | (g3(v) * f / 15 << 5) | (r3(v) * f / 15 << 1); } }
                else { for (int i = 0; i < 16; i++) { int v = pal[base + i]; int y = Math.round((r3(v) * 0.3f + g3(v) * 0.59f + b3(v) * 0.11f)); pal[base + i] = (y << 9) | (y << 5) | (y << 1); } }
                refresh();
            }
        }).show();
    }

    private static int cl(int x) { return Math.max(0, Math.min(7, x)); }

    // ------------------------------------------------------------ archivos

    private void open() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("*/*");
        startActivityForResult(i, REQ_OPEN);
    }

    private void save(int req, String name) {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, name);
        startActivityForResult(i, req);
    }

    private void export() {
        final String[] items = { "Copiar como .asm (dc.w)", "Copiar como C (SGDK)", "Guardar .asm", "Guardar .c" };
        new AlertDialog.Builder(this).setItems(items, new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface d, int which) {
                if (which == 0 || which == 1) {
                    ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("pal", which == 0 ? asmText() : cText()));
                    toast("Copiado");
                } else if (which == 2) save(REQ_SAVE_ASM, baseName + ".asm");
                else save(REQ_SAVE_C, baseName + ".c");
            }
        }).show();
    }

    private String asmText() {
        StringBuilder s = new StringBuilder();
        for (int l = 0; l < 4; l++) {
            s.append(String.format("; línea %d\n", l));
            s.append("\tdc.w ");
            for (int i = 0; i < 16; i++) { if (i > 0) s.append(','); s.append(String.format("$%04X", pal[l * 16 + i])); }
            s.append('\n');
        }
        return s.toString();
    }

    private String cText() {
        StringBuilder s = new StringBuilder("#include <genesis.h>\n\n");
        for (int l = 0; l < 4; l++) {
            s.append("const u16 paleta").append(l).append("[16] = { ");
            for (int i = 0; i < 16; i++) { if (i > 0) s.append(", "); s.append(String.format("0x%04X", pal[l * 16 + i])); }
            s.append(" };\n");
        }
        s.append("\n/* uso: PAL_setPalette(PAL0, paleta0, DMA); */\n");
        return s.toString();
    }

    private byte[] binBytes() {
        byte[] o = new byte[128];
        for (int i = 0; i < 64; i++) { o[i * 2] = (byte) (pal[i] >> 8); o[i * 2 + 1] = (byte) pal[i]; }
        return o;
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        try {
            if (req == REQ_OPEN) {
                InputStream in = getContentResolver().openInputStream(u);
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) > 0 && bo.size() < (1 << 22)) bo.write(buf, 0, n);
                in.close();
                baseName = name(u).replaceAll("\\.[^.]*$", "").replaceAll("[^A-Za-z0-9_]", "_");
                load(bo.toByteArray());
            } else {
                OutputStream os = getContentResolver().openOutputStream(u, "wt");
                if (req == REQ_SAVE_BIN) os.write(binBytes());
                else os.write((req == REQ_SAVE_ASM ? asmText() : cText()).getBytes("UTF-8"));
                os.close();
                toast("Guardado");
            }
        } catch (Exception e) { toast("Error: " + e.getMessage()); }
    }

    private void load(byte[] d) {
        push();
        List<Integer> vals = new ArrayList<Integer>();
        boolean text = d.length > 0;
        for (int i = 0; i < Math.min(d.length, 4096) && text; i++) { int c = d[i] & 255; if (c > 126 || (c < 32 && c != 9 && c != 10 && c != 13)) text = false; }
        if (text) {
            // .asm / .c: toma todos los $XXXX o 0xXXXX de hasta 4 dígitos
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:\\$|0[xX])([0-9A-Fa-f]{1,4})\\b").matcher(new String(d));
            while (m.find()) vals.add(Integer.parseInt(m.group(1), 16) & 0xEEE);
        } else {
            for (int i = 0; i + 1 < d.length && vals.size() < 64; i += 2) vals.add((((d[i] & 255) << 8) | (d[i + 1] & 255)) & 0xEEE);
        }
        if (vals.isEmpty()) { toast("No encontré colores en el archivo"); return; }
        for (int i = 0; i < 64 && i < vals.size(); i++) pal[i] = vals.get(i);
        sel = 0;
        refresh();
        toast(Math.min(64, vals.size()) + " colores cargados" + (vals.size() > 64 ? " (de " + vals.size() + ", primeros 64)" : ""));
    }

    private String name(Uri u) {
        Cursor c = getContentResolver().query(u, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null);
        try { if (c != null && c.moveToFirst()) return c.getString(0); } finally { if (c != null) c.close(); }
        return "paleta";
    }

    // ------------------------------------------------------------ rejilla

    class Grid extends View {
        Paint p = new Paint();
        float cell, ox, oy;
        Grid(Context c) { super(c); }

        @Override protected void onDraw(Canvas c) {
            cell = Math.min(getWidth() / 16f, getHeight() / 4f);
            ox = (getWidth() - cell * 16) / 2f; oy = 0;
            for (int i = 0; i < 64; i++) {
                float x = ox + (i % 16) * cell, y = oy + (i / 16) * cell;
                p.setStyle(Paint.Style.FILL);
                p.setColor(argb(pal[i]));
                c.drawRect(x + 1, y + 1, x + cell - 1, y + cell - 1, p);
                if (i == sel || (rangeMode && i == rangeStart)) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(4);
                    p.setColor(i == sel ? 0xFFFFFF00 : 0xFF00FFFF);
                    c.drawRect(x + 2, y + 2, x + cell - 2, y + cell - 2, p);
                    p.setColor(0xFF000000);
                    p.setStrokeWidth(1.5f);
                    c.drawRect(x + 0.5f, y + 0.5f, x + cell - 0.5f, y + cell - 0.5f, p);
                }
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() != MotionEvent.ACTION_DOWN && e.getAction() != MotionEvent.ACTION_MOVE) return true;
            int cx = (int) ((e.getX() - ox) / cell), cy = (int) ((e.getY() - oy) / cell);
            if (cx < 0 || cx > 15 || cy < 0 || cy > 3) return true;
            int i = cy * 16 + cx;
            if (rangeMode) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) { gradient(rangeStart, i); rangeMode = false; sel = i; refresh(); }
                return true;
            }
            sel = i;
            refresh();
            return true;
        }
    }
}
