package io.github.ender121.smpsplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Editor de niveles de Sonic 1 / 2 / 3&K: carga los archivos del disassembly, edita y los guarda de vuelta. */
public class LevelActivity extends Activity {
    // ranuras de archivo
    static final int TILES = 0, BLOCKS = 1, CHUNKS = 2, LAYFG = 3, LAYBG = 4, OBJS = 5, RINGS = 6, PAL = 7, NSLOT = 8;
    static final String[] SLOT = {"Baldosas", "Bloques 16×16", "Chunks", "Layout", "Layout BG", "Objetos", "Anillos", "Paleta"};
    static final int REQ_OPEN = 100, REQ_SAVE = 200, REQ_ADD = 300;
    static final String[] GAMES = {"Sonic 1", "Sonic 2", "Sonic 3 & Knuckles"};

    LevelData lv = new LevelData(LevelData.Game.S2);
    LevelRenderer rn = new LevelRenderer(lv);
    final Uri[] uris = new Uri[NSLOT];
    final String[] names = new String[NSLOT];
    final int[] fmts = new int[NSLOT];
    final boolean[] loaded = new boolean[NSLOT];
    final boolean[] dirty = new boolean[NSLOT];
    final Button[] openBtn = new Button[NSLOT];
    final Spinner[] fmtSp = new Spinner[NSLOT];
    final LinearLayout[] rows = new LinearLayout[NSLOT];
    int pendingSlot = -1;

    /** Un archivo de baldosas / bloques / chunks; varios se juntan (primario + secundario) en posiciones distintas. */
    static final class Seg { Uri uri; String name; int off, len; }
    final java.util.ArrayList<java.util.ArrayList<Seg>> segs = new java.util.ArrayList<java.util.ArrayList<Seg>>();
    int pendingSeg = 0;
    { for (int i = 0; i < 3; i++) segs.add(new java.util.ArrayList<Seg>()); }

    static boolean isSeg(int s) { return s == TILES || s == BLOCKS || s == CHUNKS; }
    static final String[] UNIT = {"baldosas", "bloques", "chunks"};

    int unitBytes(int s) { return s == TILES ? 32 : s == BLOCKS ? 8 : lv.chunkWords() * 2; }
    byte[] whole(int s) { return s == TILES ? rn.tiles : s == BLOCKS ? LevelData.bytes(lv.blocks) : LevelData.bytes(lv.chunks); }
    void putWhole(int s, byte[] w) { if (s == TILES) rn.tiles = w; else if (s == BLOCKS) lv.setBlocks(w); else lv.setChunks(w); }

    final LevelEditors editors = new LevelEditors(this);
    LevelView view;
    LinearLayout strip;
    HorizontalScrollView stripScroll;
    TextView status;
    int selValue = 1;
    Button planeBtn;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Editor de levels");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // --- selector de juego + panel de archivos (plegable)
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        final Spinner gs = new Spinner(this);
        gs.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, GAMES));
        gs.setSelection(1);
        top.addView(gs, new LinearLayout.LayoutParams(0, -2, 1f));
        final Button filesBtn = btn("Archivos ▾", null);
        top.addView(filesBtn, new LinearLayout.LayoutParams(0, -2, 1f));
        planeBtn = btn("Plano: FG", new View.OnClickListener() { public void onClick(View v) {
            view.bgPlane = !view.bgPlane;
            planeBtn.setText("Plano: " + (view.bgPlane ? "BG" : "FG"));
            view.fit();
        } });
        top.addView(planeBtn, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(top);

        final LinearLayout files = new LinearLayout(this);
        files.setOrientation(LinearLayout.VERTICAL);
        for (int s = 0; s < NSLOT; s++) files.addView(slotRow(s));
        ScrollView fsv = new ScrollView(this);
        fsv.addView(files);
        final LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, 0, 0f);
        root.addView(fsv, flp);
        filesBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            boolean open = flp.weight == 0f;
            flp.weight = open ? 1f : 0f;
            filesBtn.setText(open ? "Archivos ▴" : "Archivos ▾");
            ((View) files.getParent()).setLayoutParams(flp);
        } });

        // --- herramientas
        LinearLayout tools = new LinearLayout(this);
        tools.addView(tb("Mover", LevelView.PAN), lp());
        tools.addView(tb("Pintar", LevelView.PAINT), lp());
        tools.addView(tb("Gotero", LevelView.PICK), lp());
        tools.addView(btn("Ajustar", new View.OnClickListener() { public void onClick(View v) { view.fit(); } }), lp());
        root.addView(tools);
        LinearLayout tools2 = new LinearLayout(this);
        tools2.addView(btn("Editar chunk", new View.OnClickListener() { public void onClick(View v) { editChunk(); } }), lp());
        tools2.addView(btn("Duplicar", new View.OnClickListener() { public void onClick(View v) { dupChunk(); } }), lp());
        tools2.addView(btn("Borrar chunk", new View.OnClickListener() { public void onClick(View v) { delChunk(); } }), lp());
        tools2.addView(tb("Loop", LevelView.LOOP), lp());
        tools.addView(tb("Goma", LevelView.ERASE), lp());
        root.addView(tools2);
        LinearLayout tools3 = new LinearLayout(this);
        tools3.addView(tb("Entidad", LevelView.ENT_SEL), lp());
        tools3.addView(tb("+Objeto", LevelView.ENT_OBJ), lp());
        tools3.addView(tb("+Anillo", LevelView.ENT_RING), lp());
        tools3.addView(btn("Editar", new View.OnClickListener() { public void onClick(View v) { editEntity(); } }), lp());
        tools3.addView(btn("Borrar", new View.OnClickListener() { public void onClick(View v) { deleteEntity(); } }), lp());
        root.addView(tools3);

        view = new LevelView(this);
        view.lv = lv; view.rn = rn;
        view.ent = new LevelView.EntListener() {
            public void down(float x, float y) { entDown(x, y); }
            public void drag(float x, float y) { entDrag(x, y); }
            public void up() {}
        };
        view.listener = new LevelView.Listener() { public void cell(int cx, int cy, int tool) { onCell(cx, cy, tool); } };
        root.addView(view, new LinearLayout.LayoutParams(-1, 0, 1f));

        status = new TextView(this);
        status.setTextSize(12);
        root.addView(status);

        stripScroll = new HorizontalScrollView(this);
        strip = new LinearLayout(this);
        stripScroll.addView(strip);
        root.addView(stripScroll, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);

        gs.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> a, View v, int pos, long id) { setGame(LevelData.Game.values()[pos]); }
            public void onNothingSelected(AdapterView<?> a) {}
        });
        setGame(LevelData.Game.S2);
        flp.weight = 1f;       // al arrancar se muestran los archivos
        filesBtn.setText("Archivos ▴");
    }

    private LinearLayout.LayoutParams lp() { return new LinearLayout.LayoutParams(0, -2, 1f); }

    private Button btn(String t, View.OnClickListener l) {
        Button x = new Button(this);
        x.setText(t); x.setTextSize(12); x.setAllCaps(false);
        if (l != null) x.setOnClickListener(l);
        return x;
    }

    private Button tb(String t, final int tool) {
        return btn(t, new View.OnClickListener() { public void onClick(View v) { view.tool = tool; updateStatus(); } });
    }

    // ---------- selector de juego ----------
    void setGame(LevelData.Game g) {
        lv = new LevelData(g);
        rn = new LevelRenderer(lv);
        view.lv = lv; view.rn = rn; view.bgPlane = false;
        planeBtn.setText("Plano: FG");
        for (int i = 0; i < 3; i++) segs.get(i).clear();
        for (int s = 0; s < NSLOT; s++) { uris[s] = null; names[s] = null; loaded[s] = false; dirty[s] = false; }
        int[] def = defaults(g);
        for (int s = 0; s < NSLOT; s++) {
            fmtSp[s].setSelection(def[s]);
            openBtn[s].setText(SLOT[s] + (g == LevelData.Game.S1 && s == LAYFG ? " FG" : ""));
            rows[s].setVisibility(s == LAYBG && g != LevelData.Game.S1 || s == RINGS && g == LevelData.Game.S1 ? View.GONE : View.VISIBLE);
        }
        view.invalidateAll();
        rebuildStrip();
        updateStatus();
    }

    static int[] defaults(LevelData.Game g) {
        int R = GfxCodec.RAW, N = GfxCodec.NEM, K = GfxCodec.KOS, M = GfxCodec.KOSM, E = GfxCodec.ENI;
        switch (g) {
            case S1:  return new int[] {N, E, K, R, R, R, R, R};
            case S2:  return new int[] {N, K, K, K, R, R, R, R};
            default:  return new int[] {M, K, K, R, R, R, R, R};
        }
    }

    // ---------- filas de archivos ----------
    private View slotRow(final int s) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        openBtn[s] = btn(SLOT[s], new View.OnClickListener() { public void onClick(View v) { pendingSlot = s; pickFile(REQ_OPEN + s); } });
        r.addView(openBtn[s], new LinearLayout.LayoutParams(0, -2, 2f));
        fmtSp[s] = new Spinner(this);
        fmtSp[s].setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, GfxCodec.NAMES));
        r.addView(fmtSp[s], new LinearLayout.LayoutParams(0, -2, 2f));
        if (isSeg(s)) r.addView(btn("+", new View.OnClickListener() { public void onClick(View v) { pendingSlot = s; pickFile(REQ_ADD + s); } }), new LinearLayout.LayoutParams(0, -2, 0.8f));
        r.addView(btn("Guardar", new View.OnClickListener() { public void onClick(View v) { save(s); } }), new LinearLayout.LayoutParams(0, -2, 1.5f));
        rows[s] = r;
        return r;
    }

    private void pickFile(int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i, req);
    }

    private byte[] readAll(Uri u) throws Exception {
        InputStream in = getContentResolver().openInputStream(u);
        if (in == null) throw new Exception("no se pudo abrir el archivo");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) { bo.write(buf, 0, n); if (bo.size() > 16 << 20) throw new Exception("archivo demasiado grande"); }
        } finally { in.close(); }
        return bo.toByteArray();
    }

    private String displayName(Uri u) {
        Cursor c = getContentResolver().query(u, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null);
        try { if (c != null && c.moveToFirst()) return c.getString(0); } finally { if (c != null) c.close(); }
        return "archivo";
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        try {
            if (req >= REQ_SAVE && req < REQ_SAVE + NSLOT) {
                int s = req - REQ_SAVE;
                if (isSeg(s)) {
                    segs.get(s).get(pendingSeg).uri = u;
                    writeSeg(s, pendingSeg);
                    saveFrom(s, pendingSeg + 1);
                } else { writeTo(u, s); uris[s] = u; }
            } else if (req >= REQ_ADD && req < REQ_ADD + NSLOT) {
                int s = req - REQ_ADD;
                try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); } catch (Exception ignore) {}
                askOffset(s, u, readAll(u), displayName(u));
            } else if (req >= REQ_OPEN && req < REQ_OPEN + NSLOT) {
                int s = req - REQ_OPEN;
                try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); } catch (Exception ignore) {}
                load(s, u, readAll(u), displayName(u));
            }
        } catch (Exception e) {
            Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    // ---------- carga ----------
    void load(int s, Uri u, byte[] f, String name) throws Exception {
        int want = fmtSp[s].getSelectedItemPosition();
        boolean packed = s == TILES || s == BLOCKS || s == CHUNKS || s == LAYFG && lv.game == LevelData.Game.S2 || s == LAYFG && lv.game == LevelData.Game.S3K;
        GfxCodec.R r = packed ? GfxCodec.open(f, name, want) : null;
        byte[] d = r != null ? r.data : f;
        if (r != null && want != GfxCodec.RAW && r.fmt == GfxCodec.RAW) {
            Toast.makeText(this, name + ": no es " + GfxCodec.NAMES[want] + ", se abrió como crudo", Toast.LENGTH_LONG).show();
            fmtSp[s].setSelection(GfxCodec.RAW);
        }
        if (isSeg(s)) { placeSeg(s, u, name, d, 0, true); return; }
        switch (s) {
            case LAYFG:
                if (lv.game == LevelData.Game.S1) {
                    int[] wh = new int[2]; byte[][] pl = new byte[1][];
                    if (!LevelData.parseLayoutS1(d, wh, pl)) throw new Exception("layout S1 no válido");
                    lv.fgW = wh[0]; lv.fgH = wh[1]; lv.fg = pl[0];
                } else if (lv.game == LevelData.Game.S2) { if (!lv.parseLayoutS2(d)) throw new Exception("layout S2 no válido"); }
                else if (!lv.parseLayoutS3K(d)) throw new Exception("layout S3K no válido");
                break;
            case LAYBG: {
                int[] wh = new int[2]; byte[][] pl = new byte[1][];
                if (!LevelData.parseLayoutS1(d, wh, pl)) throw new Exception("layout S1 no válido");
                lv.bgW = wh[0]; lv.bgH = wh[1]; lv.bg = pl[0];
                break;
            }
            case OBJS: lv.parseObjects(d); break;
            case RINGS: lv.parseRings(d); break;
            case PAL: rn.loadPalette(d, 0); break;
        }
        uris[s] = u; names[s] = name; loaded[s] = true; dirty[s] = false;
        openBtn[s].setText(SLOT[s] + ": " + name);
        onDataChanged(s);
        Toast.makeText(this, name + " cargado", Toast.LENGTH_SHORT).show();
    }

    /** Descomprime un archivo de ranura segmentada con el formato elegido (si no coincide, lo abre crudo). */
    byte[] decodeSeg(int s, byte[] f, String name) {
        int want = fmtSp[s].getSelectedItemPosition();
        GfxCodec.R r = GfxCodec.open(f, name, want);
        if (want != GfxCodec.RAW && r.fmt == GfxCodec.RAW) {
            Toast.makeText(this, name + ": no es " + GfxCodec.NAMES[want] + ", se abrió como crudo", Toast.LENGTH_LONG).show();
            fmtSp[s].setSelection(GfxCodec.RAW);
        }
        return r.data;
    }

    void askOffset(final int s, final Uri u, byte[] f, final String name) {
        final byte[] d = decodeSeg(s, f, name);
        final android.widget.EditText e = new android.widget.EditText(this);
        e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        e.setText(String.valueOf(whole(s).length / unitBytes(s)));
        new AlertDialog.Builder(this).setTitle(name)
            .setMessage("Posición (en " + UNIT[s] + ", empezando en 0) donde se coloca este archivo. Por defecto va a continuación de lo ya cargado.")
            .setView(e)
            .setPositiveButton("Colocar", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface x, int w) {
                try { placeSeg(s, u, name, d, Integer.parseInt(e.getText().toString().trim()), false); }
                catch (Exception ex) { Toast.makeText(LevelActivity.this, "Error: " + ex.getMessage(), Toast.LENGTH_LONG).show(); }
            } }).setNegativeButton("Cancelar", null).show();
    }

    void placeSeg(int s, Uri u, String name, byte[] d, int off, boolean replace) throws Exception {
        int ub = unitBytes(s);
        int n = (d.length + ub - 1) / ub;
        if (n == 0) throw new Exception("el archivo está vacío");
        if (off < 0 || off > 100000) throw new Exception("posición no válida");
        if (d.length != n * ub) d = java.util.Arrays.copyOf(d, n * ub);
        byte[] w = replace ? new byte[0] : whole(s);
        if (w.length < (off + n) * ub) w = java.util.Arrays.copyOf(w, (off + n) * ub);
        System.arraycopy(d, 0, w, off * ub, n * ub);
        putWhole(s, w);
        java.util.ArrayList<Seg> l = segs.get(s);
        if (replace) l.clear();
        Seg g = new Seg(); g.uri = u; g.name = name; g.off = off; g.len = n;
        l.add(g);
        loaded[s] = true; dirty[s] = false;
        StringBuilder sb = new StringBuilder(SLOT[s] + ": ");
        for (int i = 0; i < l.size(); i++) sb.append(i > 0 ? " + " : "").append(l.get(i).name);
        openBtn[s].setText(sb.toString());
        onDataChanged(s);
        Toast.makeText(this, name + " cargado en " + UNIT[s] + " " + off + "–" + (off + n - 1), Toast.LENGTH_SHORT).show();
    }

    void onDataChanged(int s) {
        view.invalidateAll();
        if (s == BLOCKS || s == CHUNKS || s == TILES || s == PAL || s == LAYFG) rebuildStrip();
        if (s == LAYFG || s == LAYBG) view.fit();
        updateStatus();
    }

    // ---------- guardado ----------
    byte[] serialize(int s) throws Exception {
        int fmt = fmtSp[s].getSelectedItemPosition();
        switch (s) {
            case TILES: return GfxCodec.encode(fmt, rn.tiles);
            case BLOCKS: return GfxCodec.encode(fmt, LevelData.bytes(lv.blocks));
            case CHUNKS: return GfxCodec.encode(fmt, LevelData.bytes(lv.chunks));
            case LAYFG:
                if (lv.game == LevelData.Game.S1) return LevelData.encodeLayoutS1(lv.fgW, lv.fgH, lv.fg);
                return GfxCodec.encode(fmt, lv.game == LevelData.Game.S2 ? lv.encodeLayoutS2() : lv.encodeLayoutS3K());
            case LAYBG: return LevelData.encodeLayoutS1(lv.bgW, lv.bgH, lv.bg);
            case OBJS: return lv.encodeObjects();
            case RINGS: return lv.encodeRings();
        }
        throw new Exception("esta ranura no se guarda");
    }

    void save(int s) {
        if (s == PAL) { Toast.makeText(this, "La paleta es solo de lectura", Toast.LENGTH_SHORT).show(); return; }
        if (!loaded[s]) { Toast.makeText(this, "Primero abrí " + SLOT[s], Toast.LENGTH_SHORT).show(); return; }
        if (isSeg(s)) { saveFrom(s, 0); return; }
        try {
            if (uris[s] != null) { writeTo(uris[s], s); return; }
        } catch (Exception e) { /* sin permiso de escritura: se pide un destino */ }
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, names[s] != null ? names[s] : SLOT[s].toLowerCase().replace(' ', '_') + GfxCodec.extFor(fmtSp[s].getSelectedItemPosition()));
        startActivityForResult(i, REQ_SAVE + s);
    }

    /** Guarda los archivos de la ranura desde el índice i; si uno no se puede escribir, pide destino y sigue después. */
    void saveFrom(int s, int i) {
        java.util.ArrayList<Seg> l = segs.get(s);
        for (; i < l.size(); i++) {
            Seg g = l.get(i);
            try {
                if (g.uri == null) throw new Exception("sin destino");
                writeSeg(s, i);
            } catch (Exception e) {
                pendingSeg = i;
                Intent it = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                it.addCategory(Intent.CATEGORY_OPENABLE);
                it.setType("application/octet-stream");
                it.putExtra(Intent.EXTRA_TITLE, g.name != null ? g.name : SLOT[s].toLowerCase().replace(' ', '_') + GfxCodec.extFor(fmtSp[s].getSelectedItemPosition()));
                startActivityForResult(it, REQ_SAVE + s);
                return;
            }
        }
        dirty[s] = false;
    }

    boolean lastSeg(int s, int i) {
        java.util.ArrayList<Seg> l = segs.get(s);
        int best = 0;
        for (int k = 0; k < l.size(); k++) if (l.get(k).off + l.get(k).len >= l.get(best).off + l.get(best).len) best = k;
        return best == i;
    }

    void writeSeg(int s, int i) throws Exception {
        Seg g = segs.get(s).get(i);
        byte[] w = whole(s);
        int ub = unitBytes(s), total = w.length / ub;
        int end = lastSeg(s, i) ? total : Math.min(total, g.off + g.len);
        int from = Math.min(g.off, end);
        byte[] part = java.util.Arrays.copyOfRange(w, from * ub, end * ub);
        byte[] out = GfxCodec.encode(fmtSp[s].getSelectedItemPosition(), part);
        if (out == null) throw new Exception("no se pudo comprimir");
        OutputStream os = getContentResolver().openOutputStream(g.uri, "wt");
        if (os == null) throw new Exception("no se pudo escribir");
        try { os.write(out); } finally { os.close(); }
        g.len = end - g.off;
        Toast.makeText(this, g.name + " guardado (" + out.length + " bytes)", Toast.LENGTH_LONG).show();
    }

    void writeTo(Uri u, int s) throws Exception {
        byte[] out = serialize(s);
        if (out == null) throw new Exception("no se pudo comprimir");
        OutputStream os = getContentResolver().openOutputStream(u, "wt");
        if (os == null) throw new Exception("no se pudo escribir");
        try { os.write(out); } finally { os.close(); }
        dirty[s] = false;
        Toast.makeText(this, SLOT[s] + " guardado (" + out.length + " bytes)", Toast.LENGTH_LONG).show();
    }

    // ---------- tira de chunks ----------
    void rebuildStrip() {
        strip.removeAllViews();
        if (lv.numChunks() == 0) return;
        boolean s1 = lv.game == LevelData.Game.S1;
        int n = lv.numChunks() + (s1 ? 1 : 0);
        for (int k = 0; k < n; k++) strip.addView(stripItem(k, s1));
    }

    private View stripItem(final int value, boolean s1) {
        ImageView iv = new ImageView(this);
        int chunk = s1 ? value - 1 : value;
        iv.setImageBitmap(view.thumb(chunk, 64));
        iv.setPadding(2, 2, 2, 2);
        iv.setBackgroundColor(value == selValue ? 0xFFFFD000 : 0xFF000000);
        iv.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { select(value); } });
        return iv;
    }

    void select(int value) {
        selValue = value;
        for (int i = 0; i < strip.getChildCount(); i++) strip.getChildAt(i).setBackgroundColor(i == value ? 0xFFFFD000 : 0xFF000000);
        updateStatus();
    }

    // ---------- interacción con el mapa ----------
    void onCell(int cx, int cy, int tool) {
        byte[] d = view.data();
        int w = view.pw(), i = cy * w + cx;
        if (tool == LevelView.LOOP) {
            if (lv.game != LevelData.Game.S1) { toast("El flag de loop solo existe en Sonic 1"); return; }
            d[i] = (byte) (d[i] ^ 0x80); dirty[LAYFG] = dirty[LAYBG] = true; view.invalidate();
        } else if (tool == LevelView.ERASE) {
            if (d[i] != 0) { d[i] = 0; dirty[LAYFG] = dirty[LAYBG] = true; view.invalidate(); }
        } else if (tool == LevelView.PAINT) {
            int nv = lv.game == LevelData.Game.S1 ? (selValue & 0x7F) | (d[i] & 0x80) : selValue & 0xFF;
            if ((d[i] & 255) != nv) { d[i] = (byte) nv; dirty[LAYFG] = dirty[LAYBG] = true; view.invalidate(); }
        } else if (tool == LevelView.PICK) {
            select(lv.game == LevelData.Game.S1 ? d[i] & 0x7F : d[i] & 0xFF);
        }
        updateStatus();
    }

    void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); }

    /** Los editores avisan aquí cuando cambian los datos de una ranura. */
    void edited(int slot) {
        dirty[slot] = true;
        view.invalidateAll();
        rebuildStrip();
        updateStatus();
    }

    void editChunk() {
        int c = view.chunkOf(selValue);
        if (c < 0) { toast("El chunk vacío no se edita"); return; }
        editors.chunkEditor(c, null);
    }

    void delChunk() {
        final int c = view.chunkOf(selValue);
        if (c < 0 || c >= lv.numChunks()) { toast("Elegí un chunk"); return; }
        new AlertDialog.Builder(this).setTitle("Borrar chunk " + c)
            .setMessage("Se quita el chunk y los siguientes se corren una posición. En el layout, las celdas que usaban este chunk pasan a vacías y las demás se renumeran.")
            .setPositiveButton("Borrar", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) { doDelChunk(c); } })
            .setNegativeButton("Cancelar", null).show();
    }

    void doDelChunk(int c) {
        int n = lv.chunkWords();
        int[] nc = new int[lv.chunks.length - n];
        System.arraycopy(lv.chunks, 0, nc, 0, c * n);
        System.arraycopy(lv.chunks, (c + 1) * n, nc, c * n, nc.length - c * n);
        lv.chunks = nc;
        for (Seg g : segs.get(CHUNKS)) { if (g.off > c) g.off--; else if (c < g.off + g.len) g.len--; }
        boolean s1 = lv.game == LevelData.Game.S1;
        for (byte[] pl : new byte[][] { lv.fg, lv.bg })
            for (int i = 0; i < pl.length; i++) {
                int b = pl[i] & 255, flag = s1 ? b & 0x80 : 0, v = s1 ? b & 0x7F : b;
                int ci = s1 ? v - 1 : v;
                if (ci == c) v = 0; else if (ci > c) v--;
                pl[i] = (byte) (v | flag);
            }
        dirty[LAYFG] = dirty[LAYBG] = true;
        int max = lv.numChunks() - 1 + (s1 ? 1 : 0);
        selValue = Math.max(0, Math.min(selValue, max));
        edited(CHUNKS);
        toast("Chunk " + c + " borrado");
    }

    void dupChunk() {
        int n = lv.chunkWords();
        int c = view.chunkOf(selValue);
        if (c < 0 || c >= lv.numChunks()) { toast("Elegí un chunk"); return; }
        int maxc = lv.game == LevelData.Game.S1 ? 0x7F : 0x100;
        if (lv.numChunks() >= maxc) { toast("Ya hay el máximo de chunks (" + maxc + ")"); return; }
        int[] nc = java.util.Arrays.copyOf(lv.chunks, lv.chunks.length + n);
        System.arraycopy(lv.chunks, c * n, nc, lv.chunks.length, n);
        lv.chunks = nc;
        edited(CHUNKS);
        select(lv.numChunks() - 1 + (lv.game == LevelData.Game.S1 ? 1 : 0));
        toast("Chunk duplicado: " + (lv.numChunks() - 1));
    }

    // ---------- entidades ----------
    int newId = 1, newSub = 0;

    void entDown(float x, float y) {
        int tool = view.tool;
        float rad = 14 + 6 / Math.max(0.2f, view.scale);
        int bk = 0, bi = -1; float bd = rad * rad;
        for (int i = 0; i < lv.objs.size(); i++) {
            LevelData.Obj o = lv.objs.get(i);
            float d = (o.x - x) * (o.x - x) + (o.y - y) * (o.y - y);
            if (d < bd) { bd = d; bk = 1; bi = i; }
        }
        for (int i = 0; i < lv.rings.size(); i++) {
            LevelData.Ring r = lv.rings.get(i);
            float d = (r.x - x) * (r.x - x) + (r.y - y) * (r.y - y);
            if (d < bd) { bd = d; bk = 2; bi = i; }
        }
        if (bk == 0 && tool == LevelView.ENT_OBJ) {
            LevelData.Obj o = new LevelData.Obj();
            o.x = Math.max(0, (int) x); o.y = Math.max(0, (int) y); o.id = newId; o.sub = newSub;
            lv.objs.add(o); bk = 1; bi = lv.objs.size() - 1; dirty[OBJS] = true;
        } else if (bk == 0 && tool == LevelView.ENT_RING) {
            LevelData.Ring r = new LevelData.Ring();
            r.x = Math.max(0, (int) x); r.y = Math.max(0, (int) y);
            lv.rings.add(r); bk = 2; bi = lv.rings.size() - 1; dirty[RINGS] = true;
        }
        view.selKind = bk; view.selIdx = bi;
        view.invalidate();
        updateStatus();
    }

    void entDrag(float x, float y) {
        int px = Math.max(0, (int) x), py = Math.max(0, (int) y);
        if (view.selKind == 1 && view.selIdx >= 0) { LevelData.Obj o = lv.objs.get(view.selIdx); o.x = px; o.y = py; dirty[OBJS] = true; }
        else if (view.selKind == 2 && view.selIdx >= 0) { LevelData.Ring r = lv.rings.get(view.selIdx); r.x = px; r.y = py; dirty[RINGS] = true; }
        else return;
        view.invalidate();
    }

    void deleteEntity() {
        if (view.selKind == 1 && view.selIdx >= 0) { lv.objs.remove(view.selIdx); dirty[OBJS] = true; }
        else if (view.selKind == 2 && view.selIdx >= 0) { lv.rings.remove(view.selIdx); dirty[RINGS] = true; }
        else { toast("Elegí una entidad"); return; }
        view.selKind = 0; view.selIdx = -1;
        view.invalidate();
        updateStatus();
    }

    void editEntity() {
        if (view.selKind == 0 || view.selIdx < 0) { toast("Elegí una entidad"); return; }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(24, 8, 24, 8);
        final boolean isObj = view.selKind == 1;
        final LevelData.Obj o = isObj ? lv.objs.get(view.selIdx) : null;
        final LevelData.Ring r = isObj ? null : lv.rings.get(view.selIdx);
        final android.widget.EditText ex = field(box, "X (decimal)", String.valueOf(isObj ? o.x : r.x));
        final android.widget.EditText ey = field(box, "Y (decimal)", String.valueOf(isObj ? o.y : r.y));
        final android.widget.EditText ei = isObj ? field(box, "ID (hex)", Integer.toHexString(o.id)) : null;
        final android.widget.EditText es = isObj ? field(box, "Subtipo (hex)", Integer.toHexString(o.sub)) : null;
        final android.widget.CheckBox cx = new android.widget.CheckBox(this), cy = new android.widget.CheckBox(this), cr = new android.widget.CheckBox(this);
        if (isObj) {
            cx.setText("Flip X"); cy.setText("Flip Y"); cr.setText("Recordar (respawn)");
            cx.setChecked(o.xflip); cy.setChecked(o.yflip); cr.setChecked(o.respawn);
            box.addView(cx); box.addView(cy); box.addView(cr);
        }
        new AlertDialog.Builder(this).setTitle(isObj ? "Objeto" : "Anillo").setView(box)
            .setPositiveButton("Aceptar", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) {
                try {
                    int x = Integer.parseInt(ex.getText().toString().trim()), y = Integer.parseInt(ey.getText().toString().trim());
                    if (isObj) {
                        o.x = x & 0xFFFF; o.y = y & 0xFFF;
                        o.id = Integer.parseInt(ei.getText().toString().trim(), 16) & 0xFF;
                        o.sub = Integer.parseInt(es.getText().toString().trim(), 16) & 0xFF;
                        o.xflip = cx.isChecked(); o.yflip = cy.isChecked(); o.respawn = cr.isChecked();
                        newId = o.id; newSub = o.sub; dirty[OBJS] = true;
                    } else { r.x = x & 0xFFFF; r.y = y & 0xFFF; dirty[RINGS] = true; }
                    view.invalidate();
                } catch (NumberFormatException e) { toast("Valor no válido"); }
            } }).setNegativeButton("Cancelar", null).show();
    }

    private android.widget.EditText field(LinearLayout box, String label, String val) {
        TextView t = new TextView(this); t.setText(label); box.addView(t);
        android.widget.EditText e = new android.widget.EditText(this);
        e.setSingleLine(true); e.setText(val);
        box.addView(e);
        return e;
    }

    void updateStatus() {
        String[] tn = {"mover", "pintar", "gotero", "entidad", "añadir objeto", "añadir anillo", "loop", "goma"};
        status.setText(lv.numBlocks() + " bloques · " + lv.numChunks() + " chunks · " + rn.numTiles() + " baldosas · chunk activo " + selValue + " · " + lv.objs.size() + " obj · " + lv.rings.size() + " anillos · modo " + tn[view.tool]);
    }
}
