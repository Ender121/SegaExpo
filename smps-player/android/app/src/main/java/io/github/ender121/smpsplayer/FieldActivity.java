package io.github.ender121.smpsplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;

/** Editor de fields: colisión, altura, punto de inicio y dibujo con bloques de 16×16. */
public class FieldActivity extends Activity {
    private static final int REQ_TREE = 1;
    private static final int COL = 0, HEI = 1, START = 2, STAMP = 3, PICK = 4, MAXBRUSH = 16;
    private static final String[] KIND = { "Piso", "Pared", "Agua", "Salida" };
    private static final int[] TINT = { 0, 0x90000000, 0x802060FF, 0xA000FF40 };

    private FieldData f;
    private Uri tree;
    private final LinkedHashMap<String, String> files = new LinkedHashMap<String, String>();   // nombre -> id de documento
    private String dirId, name;
    private boolean dirty, showOver = true;
    private int mode = COL, kind = 1, level = 8, brush = 2;
    private int blockNo = -1;
    private SeekBar size;
    private boolean playing;
    private long clock, last;
    private MapView view;
    private TextView info;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Editor de Fields");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        LinearLayout r = row(root);
        r.addView(btn("Abrir carpeta", new Runnable() { public void run() { pickTree(); } }));
        r.addView(btn("Elegir field", new Runnable() { public void run() { chooseField(); } }));
        r.addView(btn("Guardar", new Runnable() { public void run() { save(); } }));
        r.addView(btn("↶", new Runnable() { public void run() {
            if (f != null && f.undo()) { dirty = true; view.rebuild(); } } }));
        r.addView(btn("Capa ◐", new Runnable() { public void run() { showOver = !showOver; view.invalidate(); } }));

        r = row(root);
        for (int i = 0; i < 4; i++) {
            final int k = i;
            r.addView(btn(KIND[i], new Runnable() { public void run() { mode = COL; kind = k; status(); view.invalidate(); } }));
        }
        r.addView(btn("Altura", new Runnable() { public void run() { mode = HEI; status(); view.invalidate(); } }));
        r.addView(btn("Alt −", new Runnable() { public void run() { level = Math.max(0, level - 1); mode = HEI; status(); view.invalidate(); } }));
        r.addView(btn("Alt +", new Runnable() { public void run() { level = Math.min(16, level + 1); mode = HEI; status(); view.invalidate(); } }));
        r.addView(btn("Rampas", new Runnable() { public void run() {
            if (f != null) { f.push(); f.smooth(); dirty = true; mode = HEI; status(); view.invalidate(); } } }));

        r = row(root);
        r.addView(btn("Inicio", new Runnable() { public void run() { mode = START; status(); view.invalidate(); } }));
        r.addView(btn("Bloques", new Runnable() { public void run() { blockList(); } }));
        r.addView(btn("Editar bloque", new Runnable() { public void run() {
            if (f == null) return;
            if (blockNo < 0) toast("Primero elegí un bloque en «Bloques»"); else editBlock(blockNo); } }));
        r.addView(btn("Nuevo bloque", new Runnable() { public void run() { if (f != null) editBlock(-1); } }));
        r.addView(btn("Borrar bloque", new Runnable() { public void run() {
            if (f == null) return;
            if (blockNo < 0) toast("Primero elegí un bloque en «Bloques»"); else deleteBlock(blockNo); } }));
        r.addView(btn("Tomar del mapa", new Runnable() { public void run() { mode = PICK; status(); view.invalidate(); } }));

        r = row(root);
        r.addView(btn("Animar bloque", new Runnable() { public void run() {
            if (f == null) return;
            if (blockNo < 0) toast("Primero elegí un bloque en «Bloques»"); else animDialog(blockNo); } }));
        r.addView(btn("Ciclos de paleta", new Runnable() { public void run() { if (f != null) cycleList(); } }));
        r.addView(btn("▶ / ■ Vista previa", new Runnable() { public void run() { play(!playing); } }));
        r.addView(btn("Ver todo", new Runnable() { public void run() { view.fit(); } }));

        info = new TextView(this);
        info.setPadding(12, 4, 12, 4);
        info.setText("Abrí la carpeta «field» del disassembly (o la raíz).\nUn dedo pinta; dos dedos mueven y hacen zoom.");
        root.addView(info);
        size = new SeekBar(this);
        size.setMax(MAXBRUSH - 1);
        size.setProgress(brush - 1);
        size.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) { brush = p + 1; status(); }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        root.addView(size);
        view = new MapView(this);
        root.addView(view, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
    }

    private LinearLayout row(LinearLayout root) {
        HorizontalScrollView s = new HorizontalScrollView(this);
        LinearLayout l = new LinearLayout(this);
        s.addView(l);
        root.addView(s);
        return l;
    }

    private Button btn(String t, final Runnable r) {
        Button x = new Button(this);
        x.setText(t); x.setTextSize(12); x.setAllCaps(false);
        x.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return x;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private void status() {
        if (f == null) return;
        String m = mode == COL ? "Colisión: " + KIND[kind] : mode == HEI ? "Altura: " + level + " px"
            : mode == START ? "Tocá dónde empiezan los pies de Sonic" : mode == PICK ? "Tocá un bloque del mapa" : "Bloque " + blockNo;
        int side = mode == STAMP ? (brush + 1) / 2 : brush;
        info.setText(name + (dirty ? " *" : "") + "  ·  " + m
            + (mode == COL || mode == HEI || mode == STAMP ? "  ·  pincel " + side + "×" + side + (mode == STAMP ? " bloques" : " celdas") : ""));
    }

    // ---------------------------------------------------------------- archivos
    private void pickTree() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        startActivityForResult(i, REQ_TREE);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req != REQ_TREE || res != RESULT_OK || data == null || data.getData() == null) return;
        tree = data.getData();
        f = null; name = null; blockNo = -1;
        view.rebuild();
        dirId = DocumentsContract.getTreeDocumentId(tree);
        list(dirId);
        String sub = files.get("field");
        if (sub != null) { dirId = sub; list(dirId); }
        chooseField();
    }

    private void list(String id) {
        files.clear();
        Cursor c = getContentResolver().query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id),
            new String[] { DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME }, null, null, null);
        if (c == null) return;
        try { while (c.moveToNext()) files.put(c.getString(1), c.getString(0)); } finally { c.close(); }
    }

    private void chooseField() {
        if (tree == null) { pickTree(); return; }
        final ArrayList<String> names = new ArrayList<String>();
        for (String s : files.keySet()) if (s.endsWith(" map.bin")) names.add(s.substring(0, s.length() - 8));
        if (names.isEmpty()) { toast("No hay ningún «NOMBRE map.bin» en esa carpeta"); return; }
        if (names.size() == 1 && f == null) { load(names.get(0)); return; }
        new AlertDialog.Builder(this).setTitle("Field").setItems(names.toArray(new String[0]), new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) { load(names.get(w)); }
        }).show();
    }

    private byte[] read(String file) throws IOException {
        String id = files.get(file);
        if (id == null) return null;
        InputStream in = getContentResolver().openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id));
        if (in == null) throw new IOException("No se puede leer " + file);
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n);
            return o.toByteArray();
        } finally { in.close(); }
    }

    private void load(String n) {
        try {
            FieldData d = new FieldData();
            byte[] art = read(n + " art.unc"), pal = read(n + " pal.bin"), map = read(n + " map.bin");
            if (art == null || pal == null || map == null) { toast("Faltan art.unc, pal.bin o map.bin de " + n); return; }
            d.art = art; d.setPal(pal); d.setMap(map);
            byte[] x = read(n + " mask.bin");
            if (x != null && x.length == 4096) d.mask = x;
            x = read(n + " height.bin");
            if (x != null && x.length == 4096) d.height = x;
            x = read(n + " start.bin");
            if (x != null) d.setStart(x);
            d.loadBlocks(read(n + " blocks.bin"));
            d.loadAnims(read(n + " anim.bin"));
            d.loadCycles(read(n + " cycle.bin"));
            play(false);
            f = d; name = n; dirty = false; blockNo = -1; mode = COL;
            view.rebuild();
            view.fit();
            status();
        } catch (Exception e) { toast("Error: " + e.getMessage()); }
    }

    private void write(String file, byte[] data) throws IOException {
        String id = files.get(file);
        Uri doc = id != null ? DocumentsContract.buildDocumentUriUsingTree(tree, id)
            : DocumentsContract.createDocument(getContentResolver(), DocumentsContract.buildDocumentUriUsingTree(tree, dirId), "application/octet-stream", file);
        if (doc == null) throw new IOException("No se pudo crear " + file);
        if (id == null) files.put(file, DocumentsContract.getDocumentId(doc));
        OutputStream o = getContentResolver().openOutputStream(doc, "wt");
        if (o == null) throw new IOException("No se puede escribir " + file);
        try { o.write(data); } finally { o.close(); }
    }

    /** PNG con los mismos colores que lee field/mask2bin.py, para que no pise lo guardado. */
    private byte[] png(boolean heights) {
        int[] col = { 0xFFFFFFFF, 0xFF000000, 0xFF0000FF, 0xFF00FF00 };
        int[] px = new int[4096];
        for (int i = 0; i < 4096; i++) {
            if (heights) { int v = f.height[i] & 255; px[i] = 0xFF000000 | v << 16 | v << 8 | v; }
            else px[i] = col[f.mask[i] & 3];
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        Bitmap.createBitmap(px, 64, 64, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, o);
        return o.toByteArray();
    }

    private void save() {
        if (f == null) return;
        try {
            write(name + " mask.bin", f.mask);
            write(name + " height.bin", f.height);
            write(name + " mask.png", png(false));
            write(name + " height.png", png(true));
            write(name + " map.bin", f.mapBytes());
            write(name + " start.bin", f.startBytes());
            write(name + " art.unc", f.art);
            write(name + " blocks.bin", f.blockBytes());
            write(name + " anim.bin", f.animBytes());
            write(name + " cycle.bin", f.cycleBytes());
            dirty = false;
            status();
            toast("Guardado " + name + ". Recompilá para verlo.");
        } catch (Exception e) { toast("Error al guardar: " + e.getMessage()); }
    }

    @Override public void onBackPressed() {
        if (!dirty) { super.onBackPressed(); return; }
        new AlertDialog.Builder(this).setMessage("Hay cambios sin guardar. ¿Salir igual?")
            .setPositiveButton("Salir", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { finish(); } })
            .setNegativeButton("Seguir", null).show();
    }

    // ---------------------------------------------------------------- bloques
    private Bitmap blockBitmap(int[] b) {
        int[] px = new int[256];
        for (int k = 0; k < 4; k++)
            for (int y = 0; y < 8; y++)
                for (int x = 0; x < 8; x++)
                    px[(k / 2 * 8 + y) * 16 + k % 2 * 8 + x] = f.color((b[k] >> 13) & 3, f.pixel(b[k], x, y));
        return Bitmap.createBitmap(px, 16, 16, Bitmap.Config.ARGB_8888);
    }

    private void blockList() {
        if (f == null) return;
        GridView g = new GridView(this);
        g.setNumColumns(GridView.AUTO_FIT);
        final int cell = (int) (56 * getResources().getDisplayMetrics().density);
        g.setColumnWidth(cell);
        g.setVerticalSpacing(6);
        g.setAdapter(new BaseAdapter() {
            public int getCount() { return f.blocks.size(); }
            public Object getItem(int i) { return f.blocks.get(i); }
            public long getItemId(int i) { return i; }
            public View getView(int i, View old, ViewGroup parent) {
                ImageView v = old instanceof ImageView ? (ImageView) old : new ImageView(FieldActivity.this);
                v.setLayoutParams(new AbsListView.LayoutParams(cell, cell));
                v.setPadding(4, 4, 4, 4);
                v.setScaleType(ImageView.ScaleType.FIT_CENTER);
                BitmapDrawable d = new BitmapDrawable(getResources(), blockBitmap(f.blocks.get(i)));
                d.setFilterBitmap(false);
                v.setImageDrawable(d);
                v.setBackgroundColor(i == blockNo ? 0xFFFFC000 : 0);
                return v;
            }
        });
        final AlertDialog dlg = new AlertDialog.Builder(this).setTitle("Bloques (" + f.blocks.size() + ") · dejá apretado para borrar").setView(g).create();
        g.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int i, long id) {
                blockNo = i; mode = STAMP; dlg.dismiss(); status(); view.invalidate();
            }
        });
        g.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(AdapterView<?> p, View v, int i, long id) {
                dlg.dismiss(); deleteBlock(i); return true;
            }
        });
        dlg.show();
    }

    private void deleteBlock(final int i) {
        int n = f.uses(i);
        String msg = n == 0 ? "No está puesto en el mapa."
            : "Está puesto " + n + (n == 1 ? " vez" : " veces") + " en el mapa: esos lugares quedan vacíos.";
        new AlertDialog.Builder(this).setTitle("¿Borrar el bloque " + i + "?").setMessage(msg)
            .setPositiveButton("Borrar", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    f.push();
                    if (!f.removeBlock(i)) { f.undo(); toast("No se puede borrar: es el bloque vacío y está en uso, o no entran más baldosas"); return; }
                    blockNo = -1; mode = COL; dirty = true; view.rebuild(); status();
                }
            }).setNegativeButton("Cancelar", null).show();
    }

    /** Herramientas + lienzo, dentro de un ScrollView. */
    private LinearLayout editorBox(final BlockEditor ed) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout r = row(box);
        r.addView(btn("Lápiz", new Runnable() { public void run() { ed.tool = BlockEditor.PEN; } }));
        r.addView(btn("Rellenar", new Runnable() { public void run() { ed.tool = BlockEditor.FILL; } }));
        r.addView(btn("Gotero", new Runnable() { public void run() { ed.tool = BlockEditor.DROP; } }));
        r.addView(btn("↔", new Runnable() { public void run() { ed.flip(true); } }));
        r.addView(btn("↕", new Runnable() { public void run() { ed.flip(false); } }));
        box.addView(ed);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        return box;
    }

    /** i >= 0 edita ese bloque; -1 crea uno nuevo (parte del elegido, o vacío). */
    private void editBlock(final int i) {
        if (i >= 0 && f.animOf(f.blocks.get(i)) != null) { animDialog(i); return; }
        final int from = i >= 0 ? i : blockNo;
        final int[] old = from >= 0 ? f.blocks.get(from).clone() : new int[] { 0xC000, 0xC000, 0xC000, 0xC000 };
        final BlockEditor ed = new BlockEditor(this);
        if (from >= 0) f.decode(old, ed.px, ed.line);
        System.arraycopy(f.pal, 0, ed.pal, 0, 64);

        LinearLayout box = editorBox(ed);
        final CheckBox all = new CheckBox(this);
        all.setText("Cambiar también donde está puesto en el mapa");
        all.setChecked(true);
        if (i >= 0) box.addView(all);
        ScrollView sv = (ScrollView) box.getParent();

        new AlertDialog.Builder(this).setTitle(i >= 0 ? "Editar bloque " + i : "Nuevo bloque").setView(sv)
            .setPositiveButton("Listo", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    f.push();
                    int[] b = f.encode(ed.px, ed.line, old);
                    if (b == null) { f.undo(); toast("No entran más baldosas (máximo " + FieldData.MAX_TILES + ")"); return; }
                    if (i >= 0) { f.replaceBlock(i, b, all.isChecked()); blockNo = i; }
                    else blockNo = f.addBlock(b);
                    dirty = true; mode = STAMP; view.rebuild(); status();
                }
            }).setNegativeButton("Cancelar", null).show();
    }

    // ---------------------------------------------------------------- animaciones
    private Bitmap frameBitmap(int[] block, byte[] frame) {
        byte[] ix = FieldData.framePixels(frame);
        int[] px = new int[256];
        for (int i = 0; i < 256; i++) px[i] = f.color((block[(i / 16 / 8) * 2 + i % 16 / 8] >> 13) & 3, ix[i]);
        return Bitmap.createBitmap(px, 16, 16, Bitmap.Config.ARGB_8888);
    }

    private SeekBar slider(LinearLayout box, final String label, final int min, int max, int value, final int[] out) {
        final TextView t = new TextView(this);
        t.setText(label + ": " + value);
        box.addView(t);
        SeekBar s = new SeekBar(this);
        s.setMax(max - min);
        s.setProgress(value - min);
        out[0] = value;
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b, int p, boolean user) { out[0] = min + p; t.setText(label + ": " + out[0]); }
            public void onStartTrackingTouch(SeekBar b) {}
            public void onStopTrackingTouch(SeekBar b) {}
        });
        box.addView(s);
        return s;
    }

    /** Cuadros y velocidad del bloque número i; lo vuelve animado si no lo era. */
    private void animDialog(final int i) {
        FieldData.Anim a = f.animOf(f.blocks.get(i));
        if (a == null) {
            f.push();
            a = f.animate(i);
            if (a == null) { f.undo(); toast("No se puede: máximo " + FieldData.MAX_ANIMS + " animaciones y " + FieldData.MAX_TILES + " baldosas"); return; }
            dirty = true; view.rebuild(); status();
        }
        final FieldData.Anim an = a;
        final int[] block = f.blocks.get(i);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(24, 8, 24, 8);
        TextView help = new TextView(this);
        help.setText("Tocá un cuadro para dibujarlo.");
        box.addView(help);
        final LinearLayout strip = row(box);
        final Runnable refresh = new Runnable() {
            public void run() {
                strip.removeAllViews();
                int side = (int) (56 * getResources().getDisplayMetrics().density);
                for (int k = 0; k < an.frames.size(); k++) {
                    final int n = k;
                    ImageView v = new ImageView(FieldActivity.this);
                    BitmapDrawable d = new BitmapDrawable(getResources(), frameBitmap(block, an.frames.get(k)));
                    d.setFilterBitmap(false);
                    v.setImageDrawable(d);
                    v.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    v.setPadding(4, 4, 4, 4);
                    final Runnable again = this;
                    v.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { editFrame(an, block, n, again); } });
                    strip.addView(v, new LinearLayout.LayoutParams(side, side));
                }
            }
        };
        refresh.run();
        LinearLayout r = row(box);
        r.addView(btn("+ Cuadro", new Runnable() { public void run() {
            if (an.frames.size() >= FieldData.MAX_FRAMES) { toast("Máximo " + FieldData.MAX_FRAMES + " cuadros"); return; }
            f.push(); FieldData.Anim x = f.animOf(block); x.frames.add(x.frames.get(x.frames.size() - 1)); dirty = true; refresh.run(); } }));
        r.addView(btn("− Último", new Runnable() { public void run() {
            if (an.frames.size() < 2) return;
            f.push(); an.frames.remove(an.frames.size() - 1); dirty = true; refresh.run(); } }));
        final int[] speed = { an.speed };
        slider(box, "Cuadros de video por dibujo (menos = más rápido)", 1, 60, Math.max(1, Math.min(60, an.speed)), speed);
        new AlertDialog.Builder(this).setTitle("Animación del bloque " + i).setView(box)
            .setPositiveButton("Listo", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { an.speed = speed[0]; dirty = true; mode = STAMP; status(); play(true); } })
            .setNegativeButton("Quitar animación", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { f.push(); f.anims.remove(an); dirty = true; view.rebuild(); status(); } })
            .show();
    }

    private void editFrame(final FieldData.Anim an, int[] block, final int n, final Runnable done) {
        final BlockEditor ed = new BlockEditor(this);
        ed.lock = true;
        System.arraycopy(FieldData.framePixels(an.frames.get(n)), 0, ed.px, 0, 256);
        for (int k = 0; k < 4; k++) ed.line[k] = (block[k] >> 13) & 3;
        System.arraycopy(f.pal, 0, ed.pal, 0, 64);
        new AlertDialog.Builder(this).setTitle("Cuadro " + (n + 1)).setView((View) editorBox(ed).getParent())
            .setPositiveButton("Listo", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    f.setFrame(an, n, ed.px);
                    dirty = true; view.rebuild(); done.run();
                } }).setNegativeButton("Cancelar", null).show();
    }

    // ---------------------------------------------------------------- ciclos de paleta
    private void cycleList() {
        final ArrayList<String> items = new ArrayList<String>();
        for (int[] c : f.cycles) items.add("Línea " + c[1] + ", colores " + c[2] + " a " + (c[2] + c[3] - 1) + ", velocidad " + c[0]);
        if (f.cycles.size() < FieldData.MAX_CYCLES) items.add("+ Nuevo ciclo");
        new AlertDialog.Builder(this).setTitle("Ciclos de paleta").setItems(items.toArray(new String[0]), new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) { cycleDialog(w < f.cycles.size() ? w : -1); }
        }).show();
    }

    private void cycleDialog(final int i) {
        int[] c = i >= 0 ? f.cycles.get(i) : new int[] { 8, 2, 1, 4 };
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(24, 8, 24, 8);
        final int[] line = { 0 }, first = { 0 }, count = { 0 }, speed = { 0 };
        final View swatch = new View(this) {
            @Override protected void onDraw(Canvas g) {
                Paint p = new Paint();
                float s = getWidth() / 16f;
                for (int k = 0; k < 16; k++) {
                    boolean in = k >= first[0] && k < first[0] + count[0];
                    p.setColor(f.color(line[0], k));
                    g.drawRect(k * s, in ? 0 : s / 2, (k + 1) * s - 2, in ? s * 1.5f : s, p);
                }
            }
        };
        box.addView(swatch, new LinearLayout.LayoutParams(-1, (int) (36 * getResources().getDisplayMetrics().density)));
        SeekBar[] bars = {
            slider(box, "Línea", 2, 3, c[1], line), slider(box, "Primer color", 1, 14, c[2], first),
            slider(box, "Cantidad de colores", 2, 15, c[3], count), slider(box, "Velocidad (menos = más rápido)", 1, 60, c[0], speed) };
        final Runnable redraw = new Runnable() { public void run() { swatch.invalidate(); swatch.postDelayed(this, 150); } };
        swatch.post(redraw);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(i >= 0 ? "Editar ciclo" : "Nuevo ciclo").setView(sv)
            .setPositiveButton("Listo", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    f.push();
                    int[] n = { speed[0], line[0], first[0], Math.min(count[0], 16 - first[0]) };
                    if (i >= 0) f.cycles.set(i, n); else f.cycles.add(n);
                    dirty = true; status(); play(true);
                } }).setNegativeButton("Cancelar", null);
        if (i >= 0) b.setNeutralButton("Borrar", new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) { f.push(); f.cycles.remove(i); dirty = true; view.rebuild(); status(); } });
        b.show().setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface d) { swatch.removeCallbacks(redraw); } });
    }

    // ---------------------------------------------------------------- vista previa
    private final Runnable tick = new Runnable() {
        public void run() {
            if (!playing || f == null) return;
            long now = SystemClock.uptimeMillis();
            clock += (now - last) * 60 / 1000;        // en cuadros de video
            last = now;
            view.rebuild();
            view.postDelayed(this, 100);
        }
    };

    private void play(boolean on) {
        view.removeCallbacks(tick);
        playing = on && f != null;
        if (playing) { clock = 0; last = SystemClock.uptimeMillis(); view.post(tick); }
        else view.rebuild();
    }

    @Override protected void onPause() { super.onPause(); play(false); }

    // ---------------------------------------------------------------- vista
    private class MapView extends View {
        private final int[] px = new int[FieldData.SIZE * FieldData.SIZE];
        private Bitmap bmp;
        private final Paint p = new Paint(), t = new Paint();
        private final Rect dst = new Rect();
        private float zoom = 1, ox, oy, lastX, lastY, lastD;
        private boolean stroke, two;

        MapView(Context c) { super(c); }

        void rebuild() {
            if (f == null) { bmp = null; invalidate(); return; }
            byte[] art = f.art;
            int[] pal = null;
            if (playing) {                             // se dibuja con el cuadro y la paleta del momento
                for (FieldData.Anim a : f.anims) f.art = FieldData.withFrame(f.art, a, (int) (clock / Math.max(1, a.speed) % a.frames.size()));
                pal = f.pal.clone();
                System.arraycopy(f.palAt(clock), 0, f.pal, 0, 64);
            }
            for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) f.drawCell(px, x, y);
            f.art = art;
            if (pal != null) System.arraycopy(pal, 0, f.pal, 0, 64);
            if (bmp == null) bmp = Bitmap.createBitmap(FieldData.SIZE, FieldData.SIZE, Bitmap.Config.ARGB_8888);
            bmp.setPixels(px, 0, FieldData.SIZE, 0, 0, FieldData.SIZE, FieldData.SIZE);
            invalidate();
        }

        void fit() {
            zoom = Math.max(1, Math.min(getWidth(), getHeight())) / (float) FieldData.SIZE;
            ox = oy = 0;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            if (bmp == null) return;
            dst.set((int) ox, (int) oy, (int) (ox + FieldData.SIZE * zoom), (int) (oy + FieldData.SIZE * zoom));
            p.setFilterBitmap(false);
            c.drawBitmap(bmp, null, dst, p);
            float s = 8 * zoom;
            if (showOver && mode != STAMP && mode != PICK) {
                t.setTextSize(s * 0.8f);
                for (int y = 0; y < 64; y++)
                    for (int x = 0; x < 64; x++) {
                        float l = ox + x * s, u = oy + y * s;
                        if (l + s < 0 || u + s < 0 || l > getWidth() || u > getHeight()) continue;
                        int color, v = 0;
                        if (mode == HEI) { v = f.height[y * 64 + x] & 255; color = v == 0 ? 0 : (Math.min(220, 50 + v * 12) << 24) | 0xFF8000; }
                        else color = TINT[f.mask[y * 64 + x] & 3];
                        if (color == 0) continue;
                        t.setColor(color);
                        c.drawRect(l, u, l + s, u + s, t);
                        if (mode == HEI && s >= 20) { t.setColor(0xFFFFFFFF); c.drawText(String.valueOf(v), l + 1, u + s * 0.8f, t); }
                    }
            }
            float mx = ox + f.startX * zoom, my = oy + (f.startY + FieldData.FEET) * zoom;
            t.setColor(0xFFFFFFFF); c.drawCircle(mx, my, 6 * zoom, t);
            t.setColor(0xFFE00000); c.drawCircle(mx, my, 4 * zoom, t);
        }

        private void touchCell(float x, float y) {
            int mx = (int) Math.floor((x - ox) / zoom), my = (int) Math.floor((y - oy) / zoom);
            if (mx < 0 || my < 0 || mx >= FieldData.SIZE || my >= FieldData.SIZE) return;
            int cx = mx / 8, cy = my / 8;
            if (mode == PICK) { blockNo = f.addBlock(f.pick(cx, cy)); mode = STAMP; status(); invalidate(); stroke = false; return; }
            if (!stroke) { f.push(); stroke = true; dirty = true; status(); }
            if (mode == COL) f.paint(f.mask, cx, cy, brush, kind);
            else if (mode == HEI) f.paint(f.height, cx, cy, brush, level);
            else if (mode == START) f.startAtFeet(mx, my);
            else {
                int side = (brush + 1) / 2;            // en bloques
                for (int j = 0; j < side; j++)
                    for (int i = 0; i < side; i++) {
                        int bx = (cx & ~1) + (i - side / 2) * 2, by = (cy & ~1) + (j - side / 2) * 2;
                        if (bx < 0 || by < 0 || bx >= 64 || by >= 64) continue;
                        f.stamp(bx, by, f.blocks.get(blockNo));
                        for (int k = 0; k < 4; k++) f.drawCell(px, bx + k % 2, by + k / 2);
                    }
                bmp.setPixels(px, 0, FieldData.SIZE, 0, 0, FieldData.SIZE, FieldData.SIZE);
            }
            invalidate();
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (f == null) return true;
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) { two = false; stroke = false; lastX = e.getX(); lastY = e.getY(); return true; }
            if (e.getPointerCount() >= 2) {
                float x = (e.getX(0) + e.getX(1)) / 2, y = (e.getY(0) + e.getY(1)) / 2;
                float d = (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
                if (a == MotionEvent.ACTION_MOVE && two && lastD > 0) {
                    float z = Math.max(0.5f, Math.min(12f, zoom * d / lastD));
                    ox = x - (lastX - ox) * z / zoom;
                    oy = y - (lastY - oy) * z / zoom;
                    zoom = z;
                    invalidate();
                }
                if (!two && stroke) { f.undo(); stroke = false; rebuild(); }   // era un gesto, no una pincelada
                lastX = x; lastY = y; lastD = d;
                two = true;
                if (a == MotionEvent.ACTION_POINTER_UP) lastD = 0;
                return true;
            }
            if (two) return true;
            if (a == MotionEvent.ACTION_MOVE) touchCell(e.getX(), e.getY());
            else if (a == MotionEvent.ACTION_UP && !stroke) touchCell(e.getX(), e.getY());
            return true;
        }
    }
}
