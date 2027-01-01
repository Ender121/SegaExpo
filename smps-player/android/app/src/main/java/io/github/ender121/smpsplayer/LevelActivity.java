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
import android.widget.EditText;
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
    static final String[] GAMES = {"Sonic 1", "Sonic 2", "Sonic 3 & Knuckles", "Sonic CD", "Knuckles' Chaotix", "Sonic 2 Nick Arcade (prototipo)", "Sonic Spinball"};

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
    static final class Seg { Uri uri; String name; int off, len; int romOff = -1, romComp; }
    final java.util.ArrayList<java.util.ArrayList<Seg>> segs = new java.util.ArrayList<java.util.ArrayList<Seg>>();
    int pendingSeg = 0;
    // ROM abierta (para ROMs sin disassembly): se buscan bloques comprimidos y el usuario elige cuál es cada cosa
    byte[] rom;
    String romName = "";
    java.util.List<RomScan.Hit> hits = new java.util.ArrayList<RomScan.Hit>();
    int[] nextRom = null;                       // {desplazamiento, bytes comprimidos} del siguiente bloque cargado desde la ROM
    final int[] romOffSlot = new int[NSLOT], romLenSlot = new int[NSLOT];
    static final int REQ_ROM = 400, REQ_TREE = 401, REQ_KCCOL = 402, REQ_KCROT = 403, REQ_BASEH = 404, REQ_BASER = 405, REQ_BASEA = 406, REQ_INFO_OPEN = 500, REQ_INFO_SAVE = 501, REQ_SONED = 600;
    { for (int i = 0; i < 3; i++) segs.add(new java.util.ArrayList<Seg>()); }

    static boolean isSeg(int s) { return s == TILES || s == BLOCKS || s == CHUNKS; }
    static final String[] UNIT = {"baldosas", "bloques", "chunks"};
    Button flipHBtn, flipVBtn;
    int selFlip = 0;     // Spinball: flips (H/V) con los que se pinta el pincel activo

    int unitBytes(int s) { return s == TILES ? 32 : s == BLOCKS ? (lv.spin() ? 32 : 8) : lv.chunkWords() * 2; }
    byte[] whole(int s) { return s == TILES ? rn.tiles : s == BLOCKS ? (lv.spin() ? lv.encodeBrushes() : LevelData.bytes(lv.blocks)) : LevelData.bytes(lv.chunks); }
    void putWhole(int s, byte[] w) throws Exception { if (s == TILES) rn.tiles = w; else if (s == BLOCKS) { if (lv.spin()) lv.setBrushes(w); else lv.setBlocks(w); } else lv.setChunks(w); }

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

        LinearLayout top2 = new LinearLayout(this);
        top2.addView(btn("Abrir ROM", new View.OnClickListener() { public void onClick(View v) { pickFile(REQ_ROM); } }), new LinearLayout.LayoutParams(0, -2, 1f));
        top2.addView(btn("Niveles", new View.OnClickListener() { public void onClick(View v) { levelList(); } }), new LinearLayout.LayoutParams(0, -2, 0.8f));
        top2.addView(btn("Paletas", new View.OnClickListener() { public void onClick(View v) { paletteList(); } }), new LinearLayout.LayoutParams(0, -2, 0.8f));
        top2.addView(btn("Guardar todo en carpeta", new View.OnClickListener() { public void onClick(View v) { chooseSaveFormat(); } }), new LinearLayout.LayoutParams(0, -2, 1.4f));
        root.addView(top2);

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
        tools2.addView(btn("Reordenar", new View.OnClickListener() { public void onClick(View v) { reorderChunks(); } }), lp());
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
        HorizontalScrollView tsv = new HorizontalScrollView(this);
        LinearLayout tools4 = new LinearLayout(this);
        tools4.addView(tb("Selección", LevelView.SELECT), wc());
        tools4.addView(tb("Balde", LevelView.FILL), wc());
        tools4.addView(btn("Copiar", new View.OnClickListener() { public void onClick(View v) { copySel(false); } }), wc());
        tools4.addView(btn("Cortar", new View.OnClickListener() { public void onClick(View v) { copySel(true); } }), wc());
        tools4.addView(tb("Pegar", LevelView.PASTE), wc());
        tools4.addView(btn("Rellenar sel.", new View.OnClickListener() { public void onClick(View v) { fillSel(true); } }), wc());
        tools4.addView(btn("Vaciar sel.", new View.OnClickListener() { public void onClick(View v) { fillSel(false); } }), wc());
        tools4.addView(btn("Voltear ↔", new View.OnClickListener() { public void onClick(View v) { flipSel(true); } }), wc());
        tools4.addView(btn("Voltear ↕", new View.OnClickListener() { public void onClick(View v) { flipSel(false); } }), wc());
        tools4.addView(btn("↶ Deshacer", new View.OnClickListener() { public void onClick(View v) { undoLayout(); } }), wc());
        tools4.addView(btn("↷ Rehacer", new View.OnClickListener() { public void onClick(View v) { redoLayout(); } }), wc());
        flipHBtn = btn("Flip H: no", new View.OnClickListener() { public void onClick(View v) { selFlip ^= LevelData.SPIN_FLIPH; flipHBtn.setText("Flip H: " + ((selFlip & LevelData.SPIN_FLIPH) != 0 ? "sí" : "no")); } });
        flipVBtn = btn("Flip V: no", new View.OnClickListener() { public void onClick(View v) { selFlip ^= LevelData.SPIN_FLIPV; flipVBtn.setText("Flip V: " + ((selFlip & LevelData.SPIN_FLIPV) != 0 ? "sí" : "no")); } });
        tools4.addView(flipHBtn, wc());
        tools4.addView(flipVBtn, wc());
        tools4.addView(btn("Rejilla", new View.OnClickListener() { public void onClick(View v) { view.grid = !view.grid; view.invalidate(); } }), wc());
        tools4.addView(tb("Inicio", LevelView.START), wc());
        tools4.addView(btn("Fields ▸", new View.OnClickListener() { public void onClick(View v) { startActivity(new android.content.Intent(LevelActivity.this, FieldActivity.class)); } }), wc());
        tools4.addView(btn("Datos del nivel", new View.OnClickListener() { public void onClick(View v) { infoDialog(); } }), wc());
        tools4.addView(btn("Objetos ▸", new View.OnClickListener() { public void onClick(View v) { objectsMenu(); } }), wc());
        tools4.addView(btn("Colisión ▸", new View.OnClickListener() { public void onClick(View v) { collisionMenu(); } }), wc());
        tools4.addView(btn("Ver colisión", new View.OnClickListener() { public void onClick(View v) {
            view.showCol = !view.showCol;
            if (view.showCol && !CollisionData.hasIndex()) toast("Cargá el índice de colisión (Colisión ▸) para ver la capa");
            view.invalidate(); } }), wc());
        tools4.addView(tb("Col. gotero", LevelView.COLPICK), wc());
        tools4.addView(tb("Col. pincel", LevelView.COLSET), wc());
        tools4.addView(btn("▶ Jugar / Demos", new View.OnClickListener() { public void onClick(View v) {
            CollisionData.art = rn;
            startActivity(new Intent(LevelActivity.this, DemoActivity.class));
        } }), wc());
        tools4.addView(tb("Col. editar", LevelView.COLEDIT), wc());
        tools4.addView(tb("Col. destino", LevelView.COLCONV), wc());
        tsv.addView(tools4);
        root.addView(tsv);

        view = new LevelView(this);
        view.colEdit = new LevelView.BlockOpen() { public void open(int b) {
            if ((b & 0x10000) != 0) {   // colisión del resultado de la conversión: qué baldosa de Sonic usa este bloque
                b &= 0xFFFF;
                if (!ensureConv()) return;
                CollisionData.block = b;
                if (b < CollisionData.convI.length) CollisionData.sel = CollisionData.convI[b] & 255;
                startActivity(new Intent(LevelActivity.this, CollisionActivity.class).putExtra("conv", true).putExtra("blk", b));
                return;
            }
            CollisionData.block = b;
            boolean kc = lv.game == LevelData.Game.KC;
            int t = kc ? (b < CollisionData.kcTypes.length ? CollisionData.kcTypes[b] & 255 : -1) : CollisionData.tileOf(b);
            if (t >= 0) CollisionData.sel = t;
            startActivity(new Intent(LevelActivity.this, CollisionActivity.class).putExtra("kc", kc));
        } };
        view.lv = lv; view.rn = rn; CollisionData.art = rn;
        view.startMove = new LevelView.StartMove() { public void move(float x, float y) { setStart(x, y); } };
        view.ent = new LevelView.EntListener() {
            public void down(float x, float y) { entDown(x, y); }
            public void drag(float x, float y) { entDrag(x, y); }
            public void up() {}
        };
        view.names = new LevelView.Names() { public String name(int id) { return ObjectNames.name(lv.game, objZone, id); } };
        view.colInfo = new LevelView.Info() { public void info(String m) { status.setText(m); } };
        view.onStroke = new Runnable() { public void run() { pushUndo(); } };
        view.onStrokeEnd = new Runnable() { public void run() { strokeEnd(); } };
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

    private LinearLayout.LayoutParams wc() { return new LinearLayout.LayoutParams(-2, -2); }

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
        view.lv = lv; view.rn = rn; CollisionData.art = rn; view.bgPlane = false;
        view.romBytes = rom; loadSprites();
        planeBtn.setText("Plano: FG");
        for (int i = 0; i < 3; i++) segs.get(i).clear();
        undoS.clear(); redoS.clear();
        for (int s = 0; s < NSLOT; s++) { uris[s] = null; names[s] = null; loaded[s] = false; dirty[s] = false; }
        SLOT[BLOCKS] = lv.spin() ? "Pinceles 4×4" : "Bloques 16×16";
        UNIT[BLOCKS] = lv.spin() ? "pinceles" : "bloques";
        selFlip = 0; selValue = lv.s1() ? 1 : 0;
        flipHBtn.setVisibility(lv.spin() ? View.VISIBLE : View.GONE); flipVBtn.setVisibility(lv.spin() ? View.VISIBLE : View.GONE);
        flipHBtn.setText("Flip H: no"); flipVBtn.setText("Flip V: no");
        int[] def = defaults(g);
        for (int s = 0; s < NSLOT; s++) {
            fmtSp[s].setSelection(def[s]);
            openBtn[s].setText(SLOT[s] + (lv.sepLayout() && s == LAYFG ? " FG" : ""));
            rows[s].setVisibility(s == LAYBG && !lv.sepLayout() || s == RINGS && lv.noRingFile() || lv.spin() && (s == CHUNKS || s == LAYBG || s == OBJS || s == RINGS) ? View.GONE : View.VISIBLE);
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
            case SPIN: return new int[] {GfxCodec.SSC, R, R, R, R, R, R, R};   // Spinball: baldosas SSC; pinceles y layout sin comprimir
            case S2NA: return new int[] {N, R, R, R, R, R, R, R};  // Nick Arcade: baldosas Nemesis; bloques, chunks y layouts sin comprimir (como en SonLVL)
            case SCD: return new int[] {N, N, R, R, R, R, R, R};     // Sonic CD: baldosas y bloques Nemesis, chunks sin comprimir
            case KC:  return new int[] {N, E, E, E, E, R, R, R};     // Chaotix: baldosas Nemesis; bloques, chunks y layouts Enigma (según el desensamblado de sonicretro/chaotix)
            default:  return new int[] {M, K, K, R, R, R, R, R};
        }
    }

    // ---------- filas de archivos ----------
    private View slotRow(final int s) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        openBtn[s] = btn(SLOT[s], new View.OnClickListener() { public void onClick(View v) { pendingSlot = s; chooseSource(s, false); } });
        r.addView(openBtn[s], new LinearLayout.LayoutParams(0, -2, 2f));
        fmtSp[s] = new Spinner(this);
        fmtSp[s].setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, GfxCodec.NAMES));
        r.addView(fmtSp[s], new LinearLayout.LayoutParams(0, -2, 2f));
        if (isSeg(s)) r.addView(btn("+", new View.OnClickListener() { public void onClick(View v) { pendingSlot = s; chooseSource(s, true); } }), new LinearLayout.LayoutParams(0, -2, 0.8f));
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
        if (req == REQ_SONED && res == RESULT_OK && data != null) { importSonEd(data); return; }
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        try {
            if (req == REQ_ROM) { openRom(u); return; }
            if (req == REQ_TREE) { saveAllToTree(u, saveTarget); return; }
            if (req == REQ_KCCOL) {
                byte[] f = readAll(u);
                CollisionData.kcTypes = f;
                int sol = 0, sp = 0;
                for (byte b : f) { if (b != 0) sol++; if ((b & 255) > 1) sp++; }
                toast("Colisión de Chaotix cargada: " + f.length + " bloques, " + sol + " con colisión (" + sp + " pendientes). Para conservar las formas cargá también HMaps (alturas), HMapsR y Angles.");
                return;
            }
            if (req == REQ_BASEH) { CollisionData.baseH = readAll(u); toast("Destino: alturas cargadas (" + CollisionData.baseH.length + " bytes)"); return; }
            if (req == REQ_BASER) { CollisionData.baseR = readAll(u); toast("Destino: rotadas cargadas (" + CollisionData.baseR.length + " bytes)"); return; }
            if (req == REQ_BASEA) { CollisionData.baseA = readAll(u); toast("Destino: ángulos cargados (" + CollisionData.baseA.length + " bytes)"); return; }
            if (req == REQ_KCROT) { CollisionData.kcRot = readAll(u); toast("Alturas rotadas de Chaotix cargadas (" + CollisionData.kcRot.length + " bytes)"); return; }
            if (req == REQ_INFO_OPEN) { infoFile = readAll(u); infoName = displayName(u); infoLoadRecord(); infoDialog(); return; }
            if (req == REQ_INFO_SAVE) {
                OutputStream os = getContentResolver().openOutputStream(u, "wt");
                if (os == null) throw new Exception("no se pudo escribir");
                try { os.write(infoOut); } finally { os.close(); }
                toast("Guardado (" + infoOut.length + " bytes)");
                return;
            }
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
        boolean packed = s == TILES || s == BLOCKS || s == CHUNKS || s == LAYFG && lv.game == LevelData.Game.S2 || (s == LAYFG || s == LAYBG) && lv.game == LevelData.Game.KC || s == LAYFG && lv.game == LevelData.Game.S3K;
        GfxCodec.R r = packed ? GfxCodec.open(f, name, want) : null;
        byte[] d = r != null ? r.data : f;
        if (r != null && want != GfxCodec.RAW && r.fmt == GfxCodec.RAW) {
            Toast.makeText(this, name + ": no es " + GfxCodec.NAMES[want] + ", se abrió como crudo", Toast.LENGTH_LONG).show();
            fmtSp[s].setSelection(GfxCodec.RAW);
        }
        if (isSeg(s)) { placeSeg(s, u, name, d, 0, true); return; }
        switch (s) {
            case LAYFG:
                if (lv.spin()) {
                    loadSpinLayout(d);
                } else if (lv.game == LevelData.Game.KC) {
                    loadKcLayout(false, d);
                } else if (lv.sepLayout()) {
                    int[] wh = new int[2]; int[][] pl = new int[1][];
                    if (!LevelData.parseLayoutS1(d, wh, pl)) throw new Exception("layout no válido");
                    lv.fgW = wh[0]; lv.fgH = wh[1]; lv.fg = pl[0];
                } else if (lv.game == LevelData.Game.S2) { if (!lv.parseLayoutS2(d)) throw new Exception("layout S2 no válido"); }
                else if (!lv.parseLayoutS3K(d)) throw new Exception("layout S3K no válido");
                break;
            case LAYBG: {
                if (lv.game == LevelData.Game.KC) { loadKcLayout(true, d); break; }
                int[] wh = new int[2]; int[][] pl = new int[1][];
                if (!LevelData.parseLayoutS1(d, wh, pl)) throw new Exception("layout S1 no válido");
                lv.bgW = wh[0]; lv.bgH = wh[1]; lv.bg = pl[0];
                break;
            }
            case OBJS: lv.parseObjects(d); break;
            case RINGS: lv.parseRings(d); break;
            case PAL: loadPalFile(d, name); break;
        }
        if (s == LAYFG || s == LAYBG) { undoS.clear(); redoS.clear(); }
        uris[s] = u; names[s] = name; loaded[s] = true; dirty[s] = false;
        if (nextRom != null) { romOffSlot[s] = nextRom[0]; romLenSlot[s] = nextRom[1]; nextRom = null; } else romOffSlot[s] = -1;
        openBtn[s].setText(SLOT[s] + ": " + name);
        onDataChanged(s);
        Toast.makeText(this, name + " cargado", Toast.LENGTH_SHORT).show();
    }

    /** Chaotix: el layout no tiene cabecera (el ancho está en la tabla de límites del nivel); se adivina y se puede cambiar. */
    void loadKcLayout(final boolean bg, byte[] d) {
        final byte[] raw = d.clone();
        int w = LevelData.guessRawWidth(raw.length);
        int[] wh = new int[2]; int[][] pl = new int[1][];
        LevelData.parseLayoutRaw(raw, w, wh, pl);
        if (bg) { lv.bgW = wh[0]; lv.bgH = wh[1]; lv.bg = pl[0]; } else { lv.fgW = wh[0]; lv.fgH = wh[1]; lv.fg = pl[0]; }
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        et.setText(String.valueOf(w));
        new AlertDialog.Builder(this).setTitle("Ancho del layout (chunks de 128 px)")
            .setMessage(raw.length + " bytes. El ancho real es el byte de la tabla de límites del nivel (p. ej. 64 para FG y 4 para BG en Botanic Base).")
            .setView(et)
            .setPositiveButton("OK", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface di, int which) {
                try {
                    int nw = Math.max(1, Math.min(256, Integer.parseInt(et.getText().toString().trim())));
                    int[] a = new int[2]; int[][] b = new int[1][];
                    LevelData.parseLayoutRaw(raw, nw, a, b);
                    if (bg) { lv.bgW = a[0]; lv.bgH = a[1]; lv.bg = b[0]; } else { lv.fgW = a[0]; lv.fgH = a[1]; lv.fg = b[0]; }
                    view.invalidateAll(); view.fit(); updateStatus();
                } catch (Exception e) { Toast.makeText(LevelActivity.this, "Ancho no válido", Toast.LENGTH_SHORT).show(); }
            } })
            .setNegativeButton("Dejar", null).show();
    }

    /** Spinball: el layout son palabras sin cabecera; el ancho no está en el archivo (se adivina y se puede cambiar). */
    void loadSpinLayout(byte[] d) {
        final byte[] raw = d.clone();
        int w = LevelData.guessSpinWidth(raw.length / 2);
        int[] wh = new int[2]; int[][] pl = new int[1][];
        LevelData.parseLayoutSpin(raw, w, wh, pl);
        lv.fgW = wh[0]; lv.fgH = wh[1]; lv.fg = pl[0];
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        et.setText(String.valueOf(w));
        new AlertDialog.Builder(this).setTitle("Ancho del layout (pinceles de 64 px)")
            .setMessage(raw.length / 2 + " celdas. El ancho no está en el archivo: probá hasta que el nivel se vea bien.")
            .setView(et)
            .setPositiveButton("OK", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface di, int which) {
                try {
                    int nw = Math.max(1, Math.min(1024, Integer.parseInt(et.getText().toString().trim())));
                    int[] a = new int[2]; int[][] b = new int[1][];
                    LevelData.parseLayoutSpin(raw, nw, a, b);
                    lv.fgW = a[0]; lv.fgH = a[1]; lv.fg = b[0];
                    view.invalidateAll(); view.fit(); updateStatus();
                } catch (Exception e) { Toast.makeText(LevelActivity.this, "Ancho no válido", Toast.LENGTH_SHORT).show(); }
            } })
            .setNegativeButton("Dejar", null).show();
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
        if (nextRom != null) { g.romOff = nextRom[0]; g.romComp = nextRom[1]; nextRom = null; }
        l.add(g);
        loaded[s] = true; dirty[s] = false;
        if (lv.spin() && s == BLOCKS) loaded[CHUNKS] = true;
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
    byte[] serialize(int s) throws Exception { return serializeOf(lv, s, fmtSp[s].getSelectedItemPosition()); }

    byte[] serializeOf(LevelData L, int s, int fmt) throws Exception {
        switch (s) {
            case TILES: return GfxCodec.encode(fmt, rn.tiles);
            case BLOCKS: return GfxCodec.encode(fmt, LevelData.bytes(L.blocks));
            case CHUNKS: return GfxCodec.encode(fmt, LevelData.bytes(L.chunks));
            case LAYFG:
                if (L.spin()) return LevelData.encodeLayoutSpin(L.fgW, L.fgH, L.fg);
                if (L.game == LevelData.Game.KC) return GfxCodec.encode(fmt, LevelData.fromCells(L.fg, L.fgW * L.fgH));
                if (L.sepLayout()) return LevelData.encodeLayoutS1(L.fgW, L.fgH, L.fg);
                return GfxCodec.encode(fmt, L.game == LevelData.Game.S2 ? L.encodeLayoutS2() : L.encodeLayoutS3K());
            case LAYBG:
                if (L.game == LevelData.Game.KC) return GfxCodec.encode(fmt, LevelData.fromCells(L.bg, L.bgW * L.bgH));
                return LevelData.encodeLayoutS1(L.bgW, L.bgH, L.bg);
            case OBJS: return L.encodeObjects();
            case RINGS: return L.encodeRings();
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

    // =====================================================================
    // ROM sin disassembly: buscar bloques comprimidos, elegir, y guardar en una carpeta
    // =====================================================================
    void openRom(final Uri u) throws Exception {
        rom = readAll(u);
        view.romBytes = rom; loadSprites();
        romName = displayName(u);
        hits.clear();
        levels = null; layoutHits = null; romPals = null;
        toast("Buscando bloques comprimidos en " + romName + "…");
        final byte[] r = rom;
        new Thread(new Runnable() { public void run() {
            final java.util.List<RomScan.Hit> h = RomScan.scan(r, RomScan.F_NEM | RomScan.F_KOS | RomScan.F_KOSM, 128, new RomScan.Progress() {
                int last = -1;
                public void update(final int pct) { if (pct / 10 != last) { last = pct / 10; runOnUiThread(new Runnable() { public void run() { status.setText("Buscando en la ROM… " + pct + "%"); } }); } }
                public boolean cancelled() { return r != rom; }
            });
            runOnUiThread(new Runnable() { public void run() {
                if (r != rom) return;
                hits = h;
                updateStatus();
                new AlertDialog.Builder(LevelActivity.this).setTitle(romName)
                    .setMessage(h.size() + " bloques comprimidos encontrados (Nemesis, Kosinski, KosinskiM).\n\nAhora tocá una ranura (Baldosas, Bloques, Chunks…) y elegí «Desde la ROM» para escoger cuál es cada cosa. Primero elegí el juego en el selector de arriba (S1, S2 o S3K) según el formato de tu ROM.")
                    .setPositiveButton("OK", null).show();
            } });
        } }).start();
    }

    java.util.List<RomLevels.Level> levels;

    java.util.List<RomPalettes.Pal> romPals;

    // =====================================================================
    // Visualizador de objetos: nombres por juego/zona, lista y catálogo
    // =====================================================================
    String objLabel(LevelData.Obj o) {
        String n = ObjectNames.name(lv.game, objZone, o.id);
        return (n != null ? n : "Obj") + " ($" + String.format("%02X", o.id) + ")";
    }

    final ObjSprites sprites = new ObjSprites();

    String sprKey() { return "spr_" + lv.game; }

    void loadSprites() {
        view.sprites = sprites;
        sprites.load(getSharedPreferences("objspr", MODE_PRIVATE).getString(sprKey(), ""));
        loadSonEd();
    }

    java.io.File sonEdFile() { return new java.io.File(getFilesDir(), "soned_" + lv.game.name() + ".bin"); }

    void loadSonEd() {
        try {
            java.io.File f = sonEdFile();
            if (!f.exists()) { sprites.setImages(null); return; }
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try { byte[] b = new byte[65536]; int n; while ((n = in.read(b)) > 0) bo.write(b, 0, n); } finally { in.close(); }
            sprites.setImages(SonEd.unpack(bo.toByteArray()));
        } catch (Exception e) { sprites.setImages(null); }
    }

    void pickSonEd() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, REQ_SONED);
    }

    /** Importa imágenes de objetos de SonED2: el .zip de utilidades del desensamblado, o el .lst y los .pcx sueltos. */
    void importSonEd(Intent data) {
        java.util.List<Uri> us = new java.util.ArrayList<Uri>();
        if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) us.add(data.getClipData().getItemAt(i).getUri());
        else if (data.getData() != null) us.add(data.getData());
        try {
            java.util.Map<String, byte[]> files = new java.util.HashMap<String, byte[]>();
            for (Uri u : us) {
                String n = displayName(u);
                if (n.toLowerCase(java.util.Locale.US).endsWith(".zip")) {
                    java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(readAll(u)));
                    java.util.zip.ZipEntry e;
                    while ((e = z.getNextEntry()) != null) {
                        String en = e.getName().toLowerCase(java.util.Locale.US);
                        if (e.isDirectory() || !(en.endsWith(".lst") || en.endsWith(".pcx"))) continue;
                        ByteArrayOutputStream bo = new ByteArrayOutputStream();
                        byte[] b = new byte[65536]; int k;
                        while ((k = z.read(b)) > 0) { bo.write(b, 0, k); if (bo.size() > 8 << 20) break; }
                        files.put(n + "/" + e.getName(), bo.toByteArray());
                    }
                    z.close();
                } else files.put(n, readAll(u));
            }
            java.util.List<String> rep = new java.util.ArrayList<String>();
            java.util.Map<Integer, SonEd.Img> m = SonEd.fromFiles(files, rep);
            if (!m.isEmpty()) {
                java.io.FileOutputStream fo = new java.io.FileOutputStream(sonEdFile());
                try { fo.write(SonEd.pack(m)); } finally { fo.close(); }
                sprites.setImages(m);
                view.invalidate();
            }
            StringBuilder sb = new StringBuilder();
            for (String r : rep) sb.append(r).append("\n");
            if (m.isEmpty()) sb.append("No se importó nada. Elegí el .zip «Legacy Utility Project Files» o juntos el .lst y los .pcx de la carpeta objdef.");
            else sb.append("Imágenes guardadas para ").append(lv.game.name()).append(". Un gráfico definido desde la ROM tiene prioridad sobre estas imágenes.");
            new AlertDialog.Builder(this).setTitle("Imágenes de objetos (SonED2)").setMessage(sb.toString()).setPositiveButton("OK", null).show();
        } catch (Exception e) {
            toast("Error: " + e.getMessage());
        }
    }

    void saveSprites() {
        getSharedPreferences("objspr", MODE_PRIVATE).edit().putString(sprKey(), sprites.serialize()).apply();
        view.invalidate();
    }

    void spritesMenu() {
        if (rom == null) { toast("Primero abrí la ROM (botón «Abrir ROM»): el arte y los mapeos se leen de ahí"); return; }
        final java.util.List<Integer> ids = new java.util.ArrayList<Integer>(sprites.defs.keySet());
        java.util.Collections.sort(ids);
        String[] it = new String[ids.size() + 1];
        it[0] = "+ Definir gráfico de un objeto";
        for (int i = 0; i < ids.size(); i++) {
            ObjSprites.Def d = sprites.defs.get(ids.get(i));
            String n = ObjectNames.name(lv.game, objZone, d.id);
            it[i + 1] = String.format("$%02X %s — arte $%X, mapeo $%X, cuadro %d", d.id, n == null ? "" : n, d.artOff, d.mapOff, d.frame);
        }
        new AlertDialog.Builder(this).setTitle("Gráficos de objetos").setItems(it, new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface dd, int w) { spriteEdit(w == 0 ? null : sprites.defs.get(ids.get(w - 1))); }
        }).setNegativeButton("Cerrar", null).show();
    }

    private android.widget.EditText hexField(android.widget.LinearLayout box, String label, String val) {
        android.widget.TextView t = new android.widget.TextView(this); t.setText(label); box.addView(t);
        android.widget.EditText e = new android.widget.EditText(this); e.setSingleLine(true); e.setText(val); box.addView(e);
        return e;
    }

    void spriteEdit(final ObjSprites.Def old) {
        final android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL); box.setPadding(24, 8, 24, 8);
        final android.widget.EditText fId = hexField(box, "ID del objeto (hex)", old == null ? String.format("%02X", newId) : String.format("%X", old.id));
        final android.widget.EditText fArt = hexField(box, "Dirección del arte en la ROM (hex)", old == null ? "" : Integer.toHexString(old.artOff).toUpperCase());
        final android.widget.Spinner sFmt = new android.widget.Spinner(this);
        sFmt.setAdapter(new android.widget.ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, GfxCodec.NAMES));
        sFmt.setSelection(old == null ? GfxCodec.NEM : old.artFmt);
        box.addView(sFmt);
        final android.widget.EditText fFirst = hexField(box, "Primera baldosa del arte en VRAM (hex; las piezas usan baldosa − este valor)", old == null ? "0" : Integer.toHexString(old.firstTile).toUpperCase());
        final android.widget.EditText fMap = hexField(box, "Dirección de la tabla de mapeos (hex)", old == null ? "" : Integer.toHexString(old.mapOff).toUpperCase());
        final android.widget.EditText fFrame = hexField(box, "Cuadro (decimal)", old == null ? "0" : String.valueOf(old.frame));
        final android.widget.Spinner sMap = new android.widget.Spinner(this);
        sMap.setAdapter(new android.widget.ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, ObjSprites.MAPFMT));
        sMap.setSelection(old != null ? old.mapFmt : lv.game == LevelData.Game.S1 ? 0 : lv.game == LevelData.Game.S2 ? 1 : 2);
        box.addView(sMap);
        final android.widget.EditText fPal = hexField(box, "Paleta forzada 0-3 (-1 = la de cada pieza)", old == null ? "-1" : String.valueOf(old.pal));
        android.app.AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Gráfico de objeto").setView(new android.widget.ScrollView(this) {{ addView(box); }});
        b.setPositiveButton("Guardar", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface dd, int w) {
            try {
                ObjSprites.Def d = new ObjSprites.Def();
                d.id = Integer.parseInt(fId.getText().toString().trim(), 16);
                d.artOff = Integer.parseInt(fArt.getText().toString().trim(), 16);
                d.artFmt = sFmt.getSelectedItemPosition();
                d.firstTile = Integer.parseInt(fFirst.getText().toString().trim(), 16);
                d.mapOff = Integer.parseInt(fMap.getText().toString().trim(), 16);
                d.frame = Integer.parseInt(fFrame.getText().toString().trim());
                d.mapFmt = sMap.getSelectedItemPosition();
                d.pal = Integer.parseInt(fPal.getText().toString().trim());
                if (!ObjSprites.prepare(d, rom) || !ObjSprites.render(d, rom, rn.pal)) { toast("No se pudo dibujar: revisá las direcciones y el formato"); return; }
                if (old != null) sprites.defs.remove(old.id);
                sprites.defs.put(d.id, d);
                saveSprites();
                toast("Gráfico del objeto $" + Integer.toHexString(d.id).toUpperCase() + " listo");
            } catch (NumberFormatException ex) { toast("Hay un número mal escrito"); }
        } });
        if (old != null) b.setNeutralButton("Quitar", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface dd, int w) {
            sprites.defs.remove(old.id); saveSprites();
        } });
        b.setNegativeButton("Cancelar", null).show();
    }

    void objectsMenu() {
        final boolean has = ObjectNames.has(lv.game);
        final String[] it = {
            "Zona de nombres: " + (objZone == null ? "(común)" : objZone),
            view.showNames ? "Ocultar nombres en el mapa" : "Mostrar nombres en el mapa",
            "Objetos de este nivel (" + lv.objs.size() + ")",
            "Catálogo: elegir objeto para «+Objeto»",
            "Gráficos de objetos (" + sprites.defs.size() + ")…",
            "Importar imágenes SonED2 (" + sprites.imgs.size() + ")…",
            "Quitar imágenes SonED2"
        };
        new AlertDialog.Builder(this).setTitle("Objetos" + (has ? "" : " (sin catálogo de nombres para este juego)")).setItems(it, new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface d, int w) {
                if (w == 0) pickObjZone();
                else if (w == 1) { view.showNames = !view.showNames; view.invalidate(); }
                else if (w == 2) objectList();
                else if (w == 3) objectCatalog();
                else if (w == 4) spritesMenu();
                else if (w == 5) pickSonEd();
                else { sonEdFile().delete(); sprites.setImages(null); view.invalidate(); toast("Imágenes SonED2 quitadas"); }
            }
        }).show();
    }

    void pickObjZone() {
        final java.util.List<String> z = new java.util.ArrayList<String>(ObjectNames.zones(lv.game));
        if (z.isEmpty()) { toast("Este juego no tiene zonas con nombres propios"); return; }
        z.add(0, "(común)");
        new AlertDialog.Builder(this).setTitle("Zona de los nombres").setItems(z.toArray(new String[0]), new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface d, int w) { objZone = w == 0 ? null : z.get(w); view.invalidate(); }
        }).show();
    }

    /** Lista agrupada por tipo: toca una fila para ir al primer objeto de ese tipo. */
    void objectList() {
        if (lv.objs.isEmpty()) { toast("Este nivel no tiene objetos cargados"); return; }
        final java.util.TreeMap<Integer, java.util.ArrayList<Integer>> g = new java.util.TreeMap<Integer, java.util.ArrayList<Integer>>();
        for (int i = 0; i < lv.objs.size(); i++) {
            int id = lv.objs.get(i).id;
            java.util.ArrayList<Integer> l = g.get(id);
            if (l == null) { l = new java.util.ArrayList<Integer>(); g.put(id, l); }
            l.add(i);
        }
        final java.util.ArrayList<Integer> ids = new java.util.ArrayList<Integer>(g.keySet());
        String[] rows = new String[ids.size()];
        for (int i = 0; i < rows.length; i++) {
            int id = ids.get(i);
            String n = ObjectNames.name(lv.game, objZone, id);
            rows[i] = String.format("%02X", id) + "  " + (n != null ? n : "(sin nombre)") + "  ×" + g.get(id).size();
        }
        new AlertDialog.Builder(this).setTitle("Objetos del nivel").setItems(rows, new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface d, int w) {
                final java.util.ArrayList<Integer> l = g.get(ids.get(w));
                if (l.size() == 1) { goToObject(l.get(0)); return; }
                String[] each = new String[l.size()];
                for (int i = 0; i < each.length; i++) { LevelData.Obj o = lv.objs.get(l.get(i)); each[i] = "#" + l.get(i) + "  X=$" + Integer.toHexString(o.x).toUpperCase() + " Y=$" + Integer.toHexString(o.y).toUpperCase() + "  sub $" + Integer.toHexString(o.sub).toUpperCase(); }
                new AlertDialog.Builder(LevelActivity.this).setTitle(rows0(ids.get(w))).setItems(each, new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d2, int w2) { goToObject(l.get(w2)); }
                }).show();
            }
        }).show();
    }

    private String rows0(int id) { String n = ObjectNames.name(lv.game, objZone, id); return String.format("%02X", id) + " " + (n != null ? n : ""); }

    void goToObject(int idx) {
        LevelData.Obj o = lv.objs.get(idx);
        view.selKind = 1; view.selIdx = idx;
        view.centerOn(o.x, o.y);
        status.setText(objLabel(o) + "  X=$" + Integer.toHexString(o.x).toUpperCase() + "  Y=$" + Integer.toHexString(o.y).toUpperCase() + "  sub $" + Integer.toHexString(o.sub).toUpperCase());
    }

    void objectCatalog() {
        final java.util.List<Object[]> cat = ObjectNames.catalog(lv.game, objZone);
        if (cat.isEmpty()) { toast("No hay catálogo de nombres para este juego"); return; }
        String[] rows = new String[cat.size()];
        for (int i = 0; i < rows.length; i++) rows[i] = String.format("%02X", (Integer) cat.get(i)[0]) + "  " + cat.get(i)[1];
        new AlertDialog.Builder(this).setTitle("Catálogo (" + (objZone == null ? "común" : objZone) + ")").setItems(rows, new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface d, int w) {
                newId = (Integer) cat.get(w)[0]; newSub = 0;
                view.tool = LevelView.ENT_OBJ;
                toast("Se añadirá «" + cat.get(w)[1] + "» ($" + String.format("%02X", newId) + ") con la herramienta +Objeto");
                updateStatus();
            }
        }).show();
    }

    // =====================================================================
    // Colisión dentro del editor de niveles
    // =====================================================================
    @Override protected void onResume() {
        super.onResume();
        if (view != null) view.invalidate();
    }

    void collisionMenu() {
        final String[] it = {"Abrir alturas (array 1)…", "Abrir ángulos…", "Abrir índice bloque → colisión…", "Leer de la ROM…", "Editor de baldosas / guardar archivos", "Abrir colisión de Chaotix (índice por bloque)…", "Abrir alturas rotadas de Chaotix (HMapsR)…", "Destino Sonic: alturas (array 1)…", "Destino Sonic: rotadas (array 2)…", "Destino Sonic: ángulos…", "Retocar el resultado de la última conversión…", "Baldosas que busca la conversión…"};
        new AlertDialog.Builder(this).setTitle("Colisión").setItems(it, new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface d, int w) {
                if (w == 3) { collisionFromRom(); return; }
                if (w == 5) { pickFile(REQ_KCCOL); return; }
                if (w == 6) { pickFile(REQ_KCROT); return; }
                if (w == 7) { pickFile(REQ_BASEH); return; }
                if (w == 8) { pickFile(REQ_BASER); return; }
                if (w == 9) { pickFile(REQ_BASEA); return; }
                if (w == 11) { askAllowedTiles(); return; }
                if (w == 10) {
                    if (!ensureConv()) return;
                    startActivity(new Intent(LevelActivity.this, CollisionActivity.class).putExtra("conv", true));
                    return;
                }
                Intent i = new Intent(LevelActivity.this, CollisionActivity.class);
                if (w < 3) i.putExtra("open", w + 1);
                i.putExtra("kc", lv.game == LevelData.Game.KC);
                startActivity(i);
            }
        }).show();
    }

    /** Prepara la colisión de destino (Sonic) sin pasar por «Guardar como»: si todavía no hay resultado, lo calcula con lo que esté cargado. */
    boolean ensureConv() {
        if (CollisionData.convI.length > 0) return true;
        int nb = Math.max(1, lv.numBlocks());
        try {
            StringBuilder log = new StringBuilder();
            java.util.LinkedHashMap<String, byte[]> cf = null;
            if (lv.game == LevelData.Game.KC && CollisionData.kcTypes.length > 0) {
                if (CollisionData.baseH.length >= 4096 && CollisionData.baseA.length >= 256 && CollisionData.heights.length >= 4096)
                    cf = ColConvert.fromKcToBase(CollisionData.kcTypes, nb, LevelData.Game.S1, log, CollisionData.heights, CollisionData.kcRot, CollisionData.angles, CollisionData.baseH, CollisionData.baseR, CollisionData.baseA);
                else cf = ColConvert.fromKc(CollisionData.kcTypes, nb, LevelData.Game.S1, log, CollisionData.heights, CollisionData.kcRot, CollisionData.angles);
            }
            byte[] h = null, a = null, ix = null;
            if (cf != null) {
                h = cf.get("Collision array 1.bin"); a = cf.get("Collision angles.bin");
                ix = cf.get("Collision index.bin"); if (ix == null) ix = cf.get("Collision index 1.bin");
                if (h == null && CollisionData.baseH.length >= 4096) h = CollisionData.baseH;
                if (a == null && CollisionData.baseA.length >= 256) a = CollisionData.baseA;
            } else if (lv.game != LevelData.Game.KC && CollisionData.hasIndex()) {
                h = CollisionData.heights; a = CollisionData.angles; ix = CollisionData.index;
            }
            if (h == null) h = CollisionData.baseH.length >= 4096 ? CollisionData.baseH : CollisionData.heights.length >= 4096 && lv.game != LevelData.Game.KC ? CollisionData.heights : new byte[4096];
            if (a == null) a = CollisionData.baseA.length >= 256 ? CollisionData.baseA : new byte[256];
            if (ix == null) ix = new byte[nb];
            CollisionData.convH = java.util.Arrays.copyOf(h, 4096); CollisionData.convA = java.util.Arrays.copyOf(a, 256); CollisionData.convI = ix.clone();
            if (cf == null) toast("Sin colisión de origen cargada: se parte de un índice vacío (podés cargar los archivos de Sonic en Colisión ▸)");
            return true;
        } catch (Exception e) { toast("Error: " + e.getMessage()); return false; }
    }

    void askAllowedTiles() {
        final android.content.SharedPreferences sp = getSharedPreferences("lvl", MODE_PRIVATE);
        ColConvert.setAllowed(sp.getString("allowedTiles", ColConvert.allowedText()));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL); box.setPadding(24, 8, 24, 0);
        TextView t = new TextView(this);
        t.setText("Baldosas de la tabla de Sonic que puede usar la conversión al buscar la más parecida (ej. 1-246, 251-255). Vacío = todas. La 0 siempre es «sin colisión».");
        box.addView(t);
        final EditText et = new EditText(this); et.setSingleLine(true); et.setText(ColConvert.allowedText()); box.addView(et);
        new AlertDialog.Builder(this).setTitle("Baldosas que busca").setView(box)
            .setPositiveButton("Guardar", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) {
                try { ColConvert.setAllowed(et.getText().toString()); sp.edit().putString("allowedTiles", ColConvert.allowedText()).apply();
                    toast(ColConvert.allowed == null ? "Se usarán todas las baldosas" : "Baldosas: " + ColConvert.allowedText()); }
                catch (Exception e) { toast("Formato no válido"); }
            } }).setNegativeButton("Cancelar", null).show();
    }

    void collisionFromRom() {
        if (rom == null) { toast("Primero abrí una ROM"); return; }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(24, 8, 24, 0);
        final EditText eh = new EditText(this), ea = new EditText(this), ei = new EditText(this), en = new EditText(this);
        for (EditText e : new EditText[] {eh, ea, ei}) e.setSingleLine(true);
        en.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); en.setText("256");
        String[] lb = {"Alturas (array 1, 4096 bytes) – dirección hex", "Ángulos (256 bytes) – dirección hex, vacío = no cargar", "Índice de bloques – dirección hex, vacío = no cargar", "Cantidad de bloques del índice"};
        EditText[] es = {eh, ea, ei, en};
        for (int i = 0; i < 4; i++) { TextView t = new TextView(this); t.setText(lb[i]); box.addView(t); box.addView(es[i]); }
        new AlertDialog.Builder(this).setTitle("Colisión desde la ROM").setView(box)
            .setPositiveButton("Cargar", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) {
                try {
                    String sh = eh.getText().toString().trim(), sa = ea.getText().toString().trim(), si = ei.getText().toString().trim();
                    if (!sh.isEmpty()) {
                        int o = Integer.parseInt(sh.replace("$", "").replace("0x", ""), 16);
                        if (o < 0 || o + 4096 > rom.length) throw new Exception("alturas fuera de la ROM");
                        CollisionData.heights = java.util.Arrays.copyOfRange(rom, o, o + 4096);
                    }
                    if (!sa.isEmpty()) {
                        int o = Integer.parseInt(sa.replace("$", "").replace("0x", ""), 16);
                        if (o < 0 || o + 256 > rom.length) throw new Exception("ángulos fuera de la ROM");
                        CollisionData.angles = java.util.Arrays.copyOfRange(rom, o, o + 256);
                    }
                    if (!si.isEmpty()) {
                        int o = Integer.parseInt(si.replace("$", "").replace("0x", ""), 16);
                        int n = Math.max(1, Integer.parseInt(en.getText().toString().trim()));
                        if (o < 0 || o + n > rom.length) throw new Exception("índice fuera de la ROM");
                        CollisionData.index = java.util.Arrays.copyOfRange(rom, o, o + n);
                    }
                    view.showCol = true; view.invalidate();
                    toast("Colisión cargada de la ROM");
                } catch (Exception e) { toast("Error: " + e.getMessage()); }
            } }).setNegativeButton("Cancelar", null).show();
    }

    // =====================================================================
    // Herramientas del layout: deshacer, selección, copiar/pegar, rellenar
    // =====================================================================
    static final class Snap { int[] fg, bg; int fgW, fgH, bgW, bgH; }
    final java.util.ArrayList<Snap> undoS = new java.util.ArrayList<Snap>(), redoS = new java.util.ArrayList<Snap>();
    int[] clipD; int clipW, clipH;

    Snap snap() {
        Snap s = new Snap();
        s.fg = lv.fg == null ? null : lv.fg.clone(); s.bg = lv.bg == null ? null : lv.bg.clone();
        s.fgW = lv.fgW; s.fgH = lv.fgH; s.bgW = lv.bgW; s.bgH = lv.bgH;
        return s;
    }

    static boolean same(Snap a, Snap b) {
        return a.fgW == b.fgW && a.fgH == b.fgH && a.bgW == b.bgW && a.bgH == b.bgH
            && java.util.Arrays.equals(a.fg, b.fg) && java.util.Arrays.equals(a.bg, b.bg);
    }

    void pushUndo() {
        undoS.add(snap());
        if (undoS.size() > 300) undoS.remove(0);
        redoS.clear();
    }

    /** Si el trazo no cambió nada, descarta la instantánea. */
    void strokeEnd() {
        if (!undoS.isEmpty() && same(undoS.get(undoS.size() - 1), snap())) undoS.remove(undoS.size() - 1);
    }

    void restore(Snap s) {
        lv.fg = s.fg; lv.bg = s.bg; lv.fgW = s.fgW; lv.fgH = s.fgH; lv.bgW = s.bgW; lv.bgH = s.bgH;
        dirty[LAYFG] = dirty[LAYBG] = true;
        view.invalidate();
        updateStatus();
    }

    void undoLayout() {
        if (undoS.isEmpty()) { toast("No hay nada que deshacer"); return; }
        redoS.add(snap());
        restore(undoS.remove(undoS.size() - 1));
    }

    void redoLayout() {
        if (redoS.isEmpty()) { toast("No hay nada que rehacer"); return; }
        undoS.add(snap());
        restore(redoS.remove(redoS.size() - 1));
    }

    int[] selRect() {
        if (view.sx0 < 0) return null;
        return new int[] {Math.min(view.sx0, view.sx1), Math.min(view.sy0, view.sy1), Math.max(view.sx0, view.sx1), Math.max(view.sy0, view.sy1)};
    }

    void copySel(boolean cut) {
        int[] r = selRect();
        if (r == null) { toast("Primero marcá una zona con «Selección»"); return; }
        int[] d = view.data(); int w = view.pw();
        clipW = r[2] - r[0] + 1; clipH = r[3] - r[1] + 1;
        clipD = new int[clipW * clipH];
        for (int y = 0; y < clipH; y++) for (int x = 0; x < clipW; x++) clipD[y * clipW + x] = d[(r[1] + y) * w + r[0] + x];
        if (cut) { pushUndo(); for (int y = r[1]; y <= r[3]; y++) for (int x = r[0]; x <= r[2]; x++) d[y * w + x] = 0; dirty[LAYFG] = dirty[LAYBG] = true; view.invalidate(); }
        toast((cut ? "Cortado " : "Copiado ") + clipW + "×" + clipH + " celdas. Tocá «Pegar» y la celda de destino (esquina superior izquierda).");
    }

    void pasteAt(int cx, int cy) {
        if (clipD == null) { toast("No hay nada copiado"); return; }
        int[] d = view.data(); int w = view.pw(), h = view.ph();
        for (int y = 0; y < clipH; y++) for (int x = 0; x < clipW; x++)
            if (cx + x < w && cy + y < h) d[(cy + y) * w + cx + x] = clipD[y * clipW + x];
        view.sx0 = cx; view.sy0 = cy; view.sx1 = Math.min(w - 1, cx + clipW - 1); view.sy1 = Math.min(h - 1, cy + clipH - 1);
        dirty[LAYFG] = dirty[LAYBG] = true; view.invalidate();
    }

    int paintValue(int old) { return lv.spin() ? lv.cellOf(selValue, selFlip) : lv.s1() ? (selValue & 0x7F) | (old & 0x80) : selValue & 0xFF; }

    void fillSel(boolean withChunk) {
        int[] r = selRect();
        if (r == null) { toast("Primero marcá una zona con «Selección»"); return; }
        pushUndo();
        int[] d = view.data(); int w = view.pw();
        for (int y = r[1]; y <= r[3]; y++) for (int x = r[0]; x <= r[2]; x++) d[y * w + x] = withChunk ? paintValue(d[y * w + x]) : 0;
        dirty[LAYFG] = dirty[LAYBG] = true; view.invalidate();
    }

    /** Devuelve el chunk espejado (crea una copia con los bloques invertidos y sus flips cambiados, o reutiliza una igual); -1 si no hay lugar. */
    int flippedChunk(int c, boolean horizontal) {
        int side = lv.chunkSide(), n = lv.chunkWords();
        int fm = horizontal ? lv.chunkFlipXMask() : lv.chunkFlipYMask();
        int[] w = new int[n];
        for (int y = 0; y < side; y++) for (int x = 0; x < side; x++) {
            int sx = horizontal ? side - 1 - x : x, sy = horizontal ? y : side - 1 - y;
            w[y * side + x] = lv.chunks[c * n + sy * side + sx] ^ fm;
        }
        int cnt = lv.numChunks();
        for (int k = 0; k < cnt; k++) {
            boolean same = true;
            for (int i = 0; i < n && same; i++) if (lv.chunks[k * n + i] != w[i]) same = false;
            if (same) return k;
        }
        int maxc = lv.maxChunks();
        if (cnt >= maxc) return -1;
        int[] nc = java.util.Arrays.copyOf(lv.chunks, lv.chunks.length + n);
        System.arraycopy(w, 0, nc, lv.chunks.length, n);
        lv.chunks = nc;
        return cnt;
    }

    void flipSel(boolean horizontal) {
        int[] r = selRect();
        if (r == null) { toast("Primero marcá una zona con «Selección»"); return; }
        pushUndo();
        int[] d = view.data(); int w = view.pw();
        int sw = r[2] - r[0] + 1, sh = r[3] - r[1] + 1;
        int[] t = new int[sw * sh];
        for (int y = 0; y < sh; y++) for (int x = 0; x < sw; x++) t[y * sw + x] = d[(r[1] + y) * w + r[0] + x];
        if (lv.spin()) {                 // Spinball: el flip es de la celda, no hace falta crear pinceles espejados
            for (int i = 0; i < t.length; i++) t[i] ^= horizontal ? LevelData.SPIN_FLIPH : LevelData.SPIN_FLIPV;
            for (int y = 0; y < sh; y++) for (int x = 0; x < sw; x++)
                d[(r[1] + y) * w + r[0] + x] = horizontal ? t[y * sw + (sw - 1 - x)] : t[(sh - 1 - y) * sw + x];
            dirty[LAYFG] = dirty[LAYBG] = true; view.invalidateAll();
            return;
        }
        // 1) los chunks también se espejan (copias con flips), si no solo cambiaría el orden de las celdas
        java.util.HashMap<Integer, Integer> map = new java.util.HashMap<Integer, Integer>();
        boolean full = false, madeNew = false;
        for (int i = 0; i < t.length; i++) {
            int v = t[i], c = view.chunkOf(v);
            if (c < 0 || c >= lv.numChunks()) continue;
            if (!map.containsKey(c)) {
                int before = lv.numChunks();
                int f = flippedChunk(c, horizontal);
                if (f < 0) { full = true; f = c; }
                if (lv.numChunks() > before) madeNew = true;
                map.put(c, f);
            }
            int f = map.get(c);
            t[i] = lv.s1() ? (f + 1) | (v & 0x80) : f;
        }
        for (int y = 0; y < sh; y++) for (int x = 0; x < sw; x++)
            d[(r[1] + y) * w + r[0] + x] = horizontal ? t[y * sw + (sw - 1 - x)] : t[(sh - 1 - y) * sw + x];
        if (madeNew) edited(CHUNKS);
        dirty[LAYFG] = dirty[LAYBG] = true; view.invalidateAll();
        if (full) toast("No hay lugar para más chunks: algunos solo cambiaron de posición");
        else if (madeNew) toast("Se crearon chunks espejados nuevos");
    }

    void floodFill(int cx, int cy) {
        int[] d = view.data(); int w = view.pw(), h = view.ph();
        int target = d[cy * w + cx], nv = paintValue(target);
        if (target == nv) return;
        int[] stack = new int[w * h + 1]; int sp = 0;
        stack[sp++] = cy * w + cx;
        while (sp > 0) {
            int i = stack[--sp];
            if (d[i] != target) continue;
            d[i] = nv;
            int x = i % w, y = i / w;
            if (x > 0) stack[sp++] = i - 1;
            if (x < w - 1) stack[sp++] = i + 1;
            if (y > 0) stack[sp++] = i - w;
            if (y < h - 1) stack[sp++] = i + w;
        }
        dirty[LAYFG] = dirty[LAYBG] = true; view.invalidate();
    }

    // =====================================================================
    // Datos del nivel: posición inicial, límites de cámara y tamaño
    // =====================================================================
    int infoFmt = 0, infoIdx = 0;
    byte[] infoFile, infoOut;
    String infoName;
    int[] infoVals = new int[2];

    void setStart(float x, float y) {
        lv.startX = Math.max(0, (int) x); lv.startY = Math.max(0, (int) y);
        if (infoFmt == 0 && infoVals.length >= 2) { infoVals[0] = lv.startX; infoVals[1] = lv.startY; }
        view.invalidate();
        status.setText("Inicio: X=$" + Integer.toHexString(lv.startX).toUpperCase() + "  Y=$" + Integer.toHexString(lv.startY).toUpperCase());
    }

    void infoLoadRecord() {
        if (infoFile == null) return;
        int len = infoFile.length;
        infoFmt = len == 4 ? 0 : len % 14 == 0 ? 3 : len % 12 == 0 ? 1 : len % 8 == 0 ? 2 : 0;
        infoIdx = 0;
        infoVals = LevelInfo.parse(LevelInfo.FORMATS[infoFmt], infoFile, 0);
    }

    private static String hx(int v) { return Integer.toHexString(v).toUpperCase(); }

    void infoDialog() {
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(24, 8, 24, 0);
        final Spinner sp = new Spinner(this);
        String[] names = new String[LevelInfo.FORMATS.length];
        for (int i = 0; i < names.length; i++) names[i] = LevelInfo.FORMATS[i].name;
        sp.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, names));
        sp.setSelection(infoFmt);
        box.addView(sp);
        final EditText eIdx = new EditText(this);
        eIdx.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        eIdx.setText(String.valueOf(infoIdx));
        TextView ti = new TextView(this); ti.setText("Registro nº (si el archivo tiene varios, p. ej. uno por acto)");
        box.addView(ti); box.addView(eIdx);
        final EditText eRom = new EditText(this);
        eRom.setHint("dirección en la ROM (hex), opcional");
        box.addView(eRom);
        LinearLayout row = new LinearLayout(this);
        row.addView(btn("Abrir archivo", new View.OnClickListener() { public void onClick(View v) { pickFile(REQ_INFO_OPEN); } }), lp());
        final LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        final java.util.ArrayList<EditText> edits = new java.util.ArrayList<EditText>();
        final Runnable build = new Runnable() { public void run() {
            fields.removeAllViews(); edits.clear();
            LevelInfo.Fmt f = LevelInfo.FORMATS[infoFmt];
            if (infoVals == null || infoVals.length != f.sizes.length) infoVals = new int[f.sizes.length];
            for (int i = 0; i < f.sizes.length; i++) {
                TextView t = new TextView(LevelActivity.this); t.setText(f.labels[i] + " (hex)");
                EditText e = new EditText(LevelActivity.this); e.setSingleLine(true); e.setText(hx(infoVals[i]));
                fields.addView(t); fields.addView(e); edits.add(e);
            }
        } };
        row.addView(btn("Leer de la ROM", new View.OnClickListener() { public void onClick(View v) {
            try {
                if (rom == null) { toast("Primero abrí una ROM"); return; }
                int off = Integer.parseInt(eRom.getText().toString().trim().replace("$", "").replace("0x", ""), 16);
                LevelInfo.Fmt f = LevelInfo.FORMATS[infoFmt];
                int idx = Integer.parseInt(eIdx.getText().toString().trim().isEmpty() ? "0" : eIdx.getText().toString().trim());
                int o = off + idx * f.size();
                if (o < 0 || o + f.size() > rom.length) { toast("Fuera de la ROM"); return; }
                infoVals = LevelInfo.parse(f, rom, o);
                build.run();
            } catch (Exception e) { toast("Dirección no válida"); }
        } }), lp());
        box.addView(row);
        box.addView(fields);
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            boolean first = true;
            public void onItemSelected(AdapterView<?> a, View v, int pos, long id) {
                if (first) { first = false; build.run(); return; }
                infoFmt = pos;
                infoVals = infoFile != null ? LevelInfo.parse(LevelInfo.FORMATS[pos], infoFile, 0) : new int[LevelInfo.FORMATS[pos].sizes.length];
                build.run();
            }
            public void onNothingSelected(AdapterView<?> a) {}
        });
        build.run();
        ScrollView sv = new ScrollView(this); sv.addView(box);
        final java.lang.Runnable collect = new Runnable() { public void run() {
            for (int i = 0; i < edits.size(); i++) {
                try { infoVals[i] = Integer.parseInt(edits.get(i).getText().toString().trim().replace("$", ""), 16); } catch (Exception ignore) {}
            }
            try { infoIdx = Math.max(0, Integer.parseInt(eIdx.getText().toString().trim())); } catch (Exception ignore) {}
        } };
        new AlertDialog.Builder(this).setTitle("Datos del nivel" + (infoName != null ? ": " + infoName : "")).setView(sv)
            .setPositiveButton("Aplicar al mapa", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) {
                collect.run(); LevelInfo.apply(infoFmt, infoVals, lv); view.invalidate();
                toast("Aplicado: el rectángulo celeste son los límites y la cruz verde el inicio");
            } })
            .setNeutralButton("Guardar archivo", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) {
                collect.run();
                LevelInfo.Fmt f = LevelInfo.FORMATS[infoFmt];
                int need = (infoIdx + 1) * f.size();
                byte[] out = infoFile != null ? java.util.Arrays.copyOf(infoFile, Math.max(infoFile.length, need)) : new byte[need];
                LevelInfo.write(f, infoVals, out, infoIdx * f.size());
                infoOut = out;
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("application/octet-stream");
                i.putExtra(Intent.EXTRA_TITLE, infoName != null ? infoName : "datos_nivel.bin");
                startActivityForResult(i, REQ_INFO_SAVE);
            } })
            .setNegativeButton("Cerrar", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) { collect.run(); } }).show();
    }

    /** Carga un archivo de paleta del disassembly: 128 bytes = 4 líneas, 96 bytes = líneas 1-3 (paleta de zona de S1/S2); el resto (una línea suelta, cuadros de ciclo…) pregunta el destino. */
    void loadPalFile(final byte[] d, String name) {
        final String ln = name == null ? "" : name.toLowerCase();
        final boolean cyc = ln.contains("cyc") || ln.contains("cycle") || ln.contains("ciclo");
        if (!cyc && d.length == 128) { palPut(d, 0, d.length / 2, 0); return; }
        if (!cyc && d.length == 96) { palPut(d, 0, 48, 16); return; }
        int dest = ln.contains("sonic") || ln.contains("tails") || ln.contains("knuckles") ? 0 : 16;
        int per = d.length / 2;
        if (cyc) {
            per = 4;
            dest = ln.contains("ghz") ? 40 : ln.contains("syz") ? 55 : (ln.contains("lz") || ln.contains("slz")) ? 43 : 40;
            if (ln.contains("slz")) per = 3;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(24, 8, 24, 0);
        final android.widget.EditText ePer = new android.widget.EditText(this), eFr = new android.widget.EditText(this), eDst = new android.widget.EditText(this);
        for (android.widget.EditText e : new android.widget.EditText[] {ePer, eFr, eDst}) e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        ePer.setText(String.valueOf(per)); eFr.setText("1"); eDst.setText(String.valueOf(dest));
        TextView t1 = new TextView(this); t1.setText("Colores por cuadro (" + d.length / 2 + " colores en el archivo)");
        TextView t2 = new TextView(this); t2.setText("Cuadro a usar (1 = el primero)");
        TextView t3 = new TextView(this); t3.setText("Color de destino 0-63 (línea×16 + posición; línea 1 = 16, línea 2 = 32)");
        box.addView(t1); box.addView(ePer); box.addView(t2); box.addView(eFr); box.addView(t3); box.addView(eDst);
        new AlertDialog.Builder(this).setTitle(cyc ? "Paleta de ciclo: " + name : "Paleta: " + name).setView(box)
            .setPositiveButton("Aplicar", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface di, int which) {
                try {
                    int pc = Math.max(1, Integer.parseInt(ePer.getText().toString().trim()));
                    int fr = Math.max(1, Integer.parseInt(eFr.getText().toString().trim()));
                    int ds = Math.max(0, Math.min(63, Integer.parseInt(eDst.getText().toString().trim())));
                    palPut(d, (fr - 1) * pc, pc, ds);
                } catch (Exception e) { toast("Valores no válidos"); }
            } }).setNegativeButton("Cancelar", null).show();
    }

    /** Copia 'count' colores del archivo (desde el color 'from') a la CRAM del editor a partir del color 'dest'. */
    void palPut(byte[] d, int from, int count, int dest) {
        for (int c = 0; c < count && dest + c < 64 && (from + c) * 2 + 1 < d.length; c++) {
            int w = ((d[(from + c) * 2] & 255) << 8) | (d[(from + c) * 2 + 1] & 255);
            rn.pal[(dest + c) / 16][(dest + c) % 16] = LevelRenderer.cram(w);
        }
        view.invalidateAll();
        rebuildStrip();
    }

    /** Aplica una paleta de la ROM en su posición de CRAM sin tocar el resto. */
    void applyPal(RomPalettes.Pal p) {
        byte[] d = RomPalettes.data(rom, p);
        int[][] keep = new int[4][16];
        for (int a2 = 0; a2 < 4; a2++) keep[a2] = rn.pal[a2].clone();
        for (int c = 0; c < d.length / 2 && p.dest + c < 64; c++)
            keep[(p.dest + c) / 16][(p.dest + c) % 16] = LevelRenderer.cram(((d[c * 2] & 255) << 8) | (d[c * 2 + 1] & 255));
        for (int a2 = 0; a2 < 4; a2++) rn.pal[a2] = keep[a2];
        view.invalidateAll();
        rebuildStrip();
    }

    /** Estilo Sonic 1: la cabecera de 16 bytes del nivel trae el ID de paleta en el byte 14; el de Sonic es la paleta de la línea 0. */
    boolean autoPalette(RomLevels.Level l) {
        if (romPals == null) romPals = RomPalettes.find(rom);
        if (romPals.isEmpty() || l.table + 16 > rom.length || l.refs.size() != 3 || rom[l.table + 12] != 0) return false;
        int id = rom[l.table + 14] & 255;
        if (id >= romPals.size()) return false;
        RomPalettes.Pal sonic = null;
        for (RomPalettes.Pal q : romPals) if (q.dest == 0 && q.colors <= 16) { sonic = q; break; }
        if (sonic != null) applyPal(sonic);
        applyPal(romPals.get(id));
        return true;
    }

    /** Lista las paletas de la tabla de la ROM (S1/S2); tocar una la aplica en su línea de la paleta del editor. */
    void paletteList() {
        if (rom == null) { toast("Primero abrí una ROM"); return; }
        if (romPals == null) romPals = RomPalettes.find(rom);
        if (romPals.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Paletas").setMessage("No encontré una tabla de paletas (estilo Sonic 1/2) en esta ROM. Podés cargar una paleta a mano en la ranura «Paleta».").setPositiveButton("OK", null).show();
            return;
        }
        final android.widget.ListView lvw = new android.widget.ListView(this);
        lvw.setAdapter(new android.widget.BaseAdapter() {
            public int getCount() { return romPals.size(); }
            public Object getItem(int i) { return romPals.get(i); }
            public long getItemId(int i) { return i; }
            public View getView(int i, View cv, android.view.ViewGroup parent) {
                RomPalettes.Pal p = romPals.get(i);
                LinearLayout row = new LinearLayout(LevelActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(16, 8, 16, 8);
                TextView t = new TextView(LevelActivity.this);
                t.setText(p.text());
                row.addView(t);
                byte[] d = RomPalettes.data(rom, p);
                int sw = 12, n = d.length / 2;
                android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(Math.max(1, n) * sw, sw, android.graphics.Bitmap.Config.ARGB_8888);
                for (int c = 0; c < n; c++) {
                    int col = 0xFF000000 | LevelRenderer.cram(((d[c * 2] & 255) << 8) | (d[c * 2 + 1] & 255));
                    for (int y = 0; y < sw; y++) for (int x = 0; x < sw; x++) bm.setPixel(c * sw + x, y, col);
                }
                android.widget.ImageView iv = new android.widget.ImageView(LevelActivity.this);
                iv.setImageBitmap(bm);
                iv.setAdjustViewBounds(true);
                row.addView(iv);
                return row;
            }
        });
        final AlertDialog dlg = new AlertDialog.Builder(this).setTitle(romPals.size() + " paletas en la tabla $" + Integer.toHexString(romPals.get(0).table).toUpperCase())
            .setView(lvw).setNegativeButton("Cerrar", null).show();
        lvw.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            public void onItemClick(android.widget.AdapterView<?> a, View v, int i, long id) {
                RomPalettes.Pal p = romPals.get(i);
                applyPal(p);
                toast("Paleta " + p.index + " aplicada");
            }
        });
    }

    /** Detecta (una vez) las tablas de punteros de niveles de la ROM y muestra la lista. */
    void levelList() {
        if (rom == null) { toast("Primero abrí una ROM"); return; }
        if (levels != null) { showLevels(); return; }
        status.setText("Buscando niveles en la ROM…");
        final byte[] r = rom;
        new Thread(new Runnable() { public void run() {
            final java.util.List<RomLevels.Level> l = RomLevels.find(r, null);
            runOnUiThread(new Runnable() { public void run() { if (r != rom) return; levels = l; updateStatus(); showLevels(); } });
        } }).start();
    }

    void showLevels() {
        if (levels.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Niveles").setMessage("No encontré tablas de niveles reconocibles en esta ROM. Podés elegir cada cosa a mano en las ranuras (Desde la ROM: elegir de la lista).").setPositiveButton("OK", null).show();
            return;
        }
        String[] items = new String[levels.size()];
        for (int i = 0; i < items.length; i++) items[i] = "Nivel " + (i + 1) + ": " + levels.get(i).text();
        new AlertDialog.Builder(this).setTitle(levels.size() + " niveles detectados").setItems(items, new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface d, int w) { loadLevel(levels.get(w)); } }).setNegativeButton("Cancelar", null).show();
    }

    private void loadRef(int slot, RomLevels.Ref r) {
        if (r == null) return;
        byte[] slice = java.util.Arrays.copyOfRange(rom, r.off, Math.min(rom.length, r.off + r.comp + 16));
        fmtSp[slot].setSelection(r.fmt);
        nextRom = new int[] {r.off, r.comp};
        try { load(slot, null, slice, String.format("rom_%06X%s", r.off, GfxCodec.extFor(r.fmt))); }
        catch (Exception e) { toast("Error: " + e.getMessage()); }
    }

    void loadLevel(RomLevels.Level l) {
        loadRef(TILES, l.tiles);
        loadRef(BLOCKS, l.blocks);
        loadRef(CHUNKS, l.chunks);
        boolean pal = autoPalette(l);
        autoObjZone(l);
        toast("Nivel cargado" + (pal ? " con su paleta" : " (la paleta no se detectó: probá el botón «Paletas»)") + ". Falta el layout: tocá «Layout» y elegí «detectar layouts».");
    }

    java.util.List<RomLevels.LayoutHit> layoutHits;

    void layoutList(final int s) {
        if (layoutHits == null) layoutHits = RomLevels.findLayouts(rom, hits);
        if (layoutHits.isEmpty()) { toast("No encontré layouts reconocibles; probá por posición"); return; }
        final java.util.List<RomLevels.LayoutHit> l = layoutHits;
        String[] items = new String[l.size()];
        for (int i = 0; i < items.length; i++) { RomLevels.LayoutHit h = l.get(i); items[i] = String.format("$%06X  %s  %d×%d%s", h.off, h.kind, h.w, h.h, h.compressed ? "  (Kosinski)" : ""); }
        new AlertDialog.Builder(this).setTitle(l.size() + " layouts posibles").setItems(items, new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface d, int w) {
                RomLevels.LayoutHit h = l.get(w);
                try {
                    int len = h.compressed ? h.comp + 16 : h.kind.equals("S3K") ? 0x4000 : 2 + h.w * h.h;
                    byte[] slice = java.util.Arrays.copyOfRange(rom, h.off, Math.min(rom.length, h.off + len));
                    fmtSp[s].setSelection(h.compressed ? h.fmt : GfxCodec.RAW);
                    nextRom = new int[] {h.off, slice.length};
                    load(s, null, slice, String.format("rom_%06X", h.off));
                } catch (Exception e) { toast("Error: " + e.getMessage()); }
            } }).setNegativeButton("Cancelar", null).show();
    }

    /** Si hay ROM abierta pregunta de dónde cargar; si no, abre el selector de archivos como siempre. */
    void chooseSource(final int s, final boolean add) {
        if (rom == null) { pickFile((add ? REQ_ADD : REQ_OPEN) + s); return; }
        if (s == LAYFG || s == LAYBG) {
            new AlertDialog.Builder(this).setTitle(SLOT[s]).setItems(new String[] {"Desde la ROM: detectar layouts", "Desde la ROM: por posición (hex)", "Desde un archivo"}, new android.content.DialogInterface.OnClickListener() {
                public void onClick(android.content.DialogInterface d, int w) {
                    if (w == 0) layoutList(s); else if (w == 1) romOffset(s, add); else pickFile((add ? REQ_ADD : REQ_OPEN) + s);
                } }).show();
            return;
        }
        boolean packed = isSeg(s);
        String[] opts = packed
            ? new String[] {"Desde la ROM: elegir de la lista", "Desde la ROM: por posición (hex)", "Desde un archivo"}
            : new String[] {"Desde la ROM: por posición (hex)", "Desde un archivo"};
        final boolean pk = packed;
        new AlertDialog.Builder(this).setTitle(SLOT[s] + (add ? " (añadir)" : "")).setItems(opts, new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface d, int w) {
                int k = pk ? w : w + 1;
                if (k == 0) romList(s, add, true); else if (k == 1) romOffset(s, add); else pickFile((add ? REQ_ADD : REQ_OPEN) + s);
            } }).show();
    }

    private boolean fits(int s, RomScan.Hit h) {
        if (s == TILES) return h.size % 32 == 0;
        if (s == BLOCKS) return h.size % 8 == 0;
        return h.size % (lv.chunkWords() * 2) == 0;
    }

    void romList(final int s, final boolean add, final boolean filter) {
        final java.util.List<RomScan.Hit> l = new java.util.ArrayList<RomScan.Hit>();
        for (RomScan.Hit h : hits) if (!filter || fits(s, h)) l.add(h);
        if (l.isEmpty()) { toast("No hay bloques que encajen; probá «mostrar todos»"); }
        String[] items = new String[l.size() + 1];
        items[0] = filter ? "— mostrar todos (" + hits.size() + ") —" : "— solo los que encajan —";
        for (int i = 0; i < l.size(); i++) {
            RomScan.Hit h = l.get(i);
            items[i + 1] = String.format("$%06X  %s  %d→%d B  %s", h.off, GfxCodec.NAMES[h.fmt], h.comp, h.size, h.hint());
        }
        new AlertDialog.Builder(this).setTitle(SLOT[s] + ": bloques de la ROM").setItems(items, new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface d, int w) {
                if (w == 0) { romList(s, add, !filter); return; }
                romPreview(s, add, l.get(w - 1));
            } }).setNegativeButton("Cancelar", null).show();
    }

    /** Vista previa como hoja de baldosas para reconocer el gráfico antes de usarlo. */
    void romPreview(final int s, final boolean add, final RomScan.Hit h) {
        byte[] slice = java.util.Arrays.copyOfRange(rom, h.off, Math.min(rom.length, h.off + h.comp + 16));
        GfxCodec.R r = GfxCodec.open(slice, null, h.fmt);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(16, 8, 16, 8);
        TextView t = new TextView(this);
        t.setText(String.format("$%06X · %s · %d bytes descomprimidos\n%s", h.off, GfxCodec.NAMES[h.fmt], h.size, h.hint()));
        box.addView(t);
        LevelRenderer pr = new LevelRenderer(lv);
        pr.tiles = r.data;
        for (int l = 0; l < 4; l++) System.arraycopy(rn.pal[l], 0, pr.pal[l], 0, 16);
        int nt = Math.min(r.data.length / 32, 1024), cols = 16, rows = Math.max(1, (nt + cols - 1) / cols), w = cols * 8;
        int[] px = new int[w * rows * 8];
        for (int i = 0; i < px.length; i++) px[i] = 0xFF202020;
        for (int i = 0; i < nt; i++) pr.drawTile(i, px, w, (i % cols) * 8, (i / cols) * 8, false, false);
        PickGrid g = new PickGrid(this);
        g.set(px, 8, cols, nt);
        box.addView(g);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        new AlertDialog.Builder(this).setTitle("Vista previa").setView(sv)
            .setPositiveButton("Usar aquí", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int x) { useHit(s, add, h); } })
            .setNegativeButton("Volver", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int x) { romList(s, add, true); } }).show();
    }

    void useHit(int s, boolean add, RomScan.Hit h) {
        byte[] slice = java.util.Arrays.copyOfRange(rom, h.off, Math.min(rom.length, h.off + h.comp + 16));
        String name = String.format("rom_%06X%s", h.off, GfxCodec.extFor(h.fmt));
        fmtSp[s].setSelection(h.fmt);
        nextRom = new int[] {h.off, h.comp};
        try {
            if (add) askOffset(s, null, slice, name); else load(s, null, slice, name);
        } catch (Exception e) { toast("Error: " + e.getMessage()); }
    }

    /** Carga por posición: para datos sin comprimir (layout, objetos, anillos, paleta) o bloques que el escáner no vio. */
    void romOffset(final int s, final boolean add) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(24, 8, 24, 8);
        TextView t1 = new TextView(this); t1.setText("Posición en la ROM (hex)"); box.addView(t1);
        final android.widget.EditText eo = new android.widget.EditText(this); eo.setSingleLine(true); eo.setHint("por ejemplo 0A3C00"); box.addView(eo);
        TextView t2 = new TextView(this); t2.setText(isSeg(s) ? "Bytes a leer (hex; en comprimidos puede ser de sobra)" : "Bytes a leer (hex)"); box.addView(t2);
        final android.widget.EditText el = new android.widget.EditText(this); el.setSingleLine(true);
        el.setText(isSeg(s) ? "10000" : s == PAL ? "80" : s == LAYFG || s == LAYBG ? "2000" : "1000");
        box.addView(el);
        new AlertDialog.Builder(this).setTitle(SLOT[s] + " desde la ROM").setView(box)
            .setPositiveButton("Cargar", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) {
                try {
                    int off = Integer.parseInt(eo.getText().toString().trim().replace("$", "").replace("0x", ""), 16);
                    int len = Integer.parseInt(el.getText().toString().trim(), 16);
                    if (off < 0 || off >= rom.length) throw new Exception("posición fuera de la ROM");
                    byte[] slice = java.util.Arrays.copyOfRange(rom, off, Math.min(rom.length, off + len));
                    String name = String.format("rom_%06X", off);
                    nextRom = new int[] {off, slice.length};
                    if (add) askOffset(s, null, slice, name); else load(s, null, slice, name);
                } catch (Exception e) { toast("Error: " + e.getMessage()); }
            } }).setNegativeButton("Cancelar", null).show();
    }

    LevelData.Game saveTarget;

    /** Pregunta en qué formato de juego guardar todo; si es otro distinto del abierto, se convierte. */
    void chooseSaveFormat() {
        LevelData.chunkLimit = getSharedPreferences("lvl", MODE_PRIVATE).getInt("chunkLimit", LevelData.chunkLimit);
        final LevelData.Game[] all = LevelData.Game.values();
        final int cur = lv.game.ordinal();
        String[] items = new String[GAMES.length];
        for (int i = 0; i < items.length; i++) items[i] = GAMES[i] + (i == cur ? "  (el abierto, sin convertir)" : "");
        new AlertDialog.Builder(this).setTitle("Guardar todo en el formato de…")
            .setSingleChoiceItems(items, cur, null)
            .setPositiveButton("Elegir carpeta", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) {
                int pos = ((AlertDialog) d).getListView().getCheckedItemPosition();
                saveTarget = all[pos < 0 ? cur : pos];
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_TREE);
            } })
            .setNeutralButton("Límite de chunks…", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) { askChunkLimit(); } })
            .setNegativeButton("Cancelar", null).show();
    }

    /** Tope de chunks de 256 px para convertir a Sonic 1 / CD (se recuerda entre sesiones). */
    void askChunkLimit() {
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        et.setText(String.valueOf(LevelData.chunkLimit));
        new AlertDialog.Builder(this).setTitle("Máximo de chunks de 256 px")
            .setMessage("Al convertir de un juego de chunks de 128 px a Sonic 1 / CD, el nivel se ajusta a este tope (son los chunks que quedan en el archivo; el chunk vacío no cuenta). 0 = el máximo del juego (127). Si tu hack tiene menos RAM para chunks, poné el número que entre.")
            .setView(et)
            .setPositiveButton("OK", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) {
                int v = 0;
                try { v = Math.max(0, Math.min(128, Integer.parseInt(et.getText().toString().trim()))); } catch (Exception e) { }
                LevelData.chunkLimit = v;
                getSharedPreferences("lvl", MODE_PRIVATE).edit().putInt("chunkLimit", v).apply();
                chooseSaveFormat();
            } })
            .setNegativeButton("Cancelar", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) { chooseSaveFormat(); } }).show();
    }

    /** Guarda en otro formato de juego: convierte una copia del nivel y escribe un archivo por ranura, con las compresiones de ese juego. */
    void saveConvertedToTree(Uri tree, LevelData.Game t) throws Exception {
        String rootId = android.provider.DocumentsContract.getTreeDocumentId(tree);
        Uri parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, rootId);
        StringBuilder log = new StringBuilder();
        boolean haveChunks = loaded[CHUNKS], haveLay = lv.fg.length > 0;
        if (haveChunks && !haveLay && lv.s1() != LevelData.isS1(t)) {
            haveChunks = false;
            log.append("Los chunks no se guardaron: cambian de tamaño entre estos juegos y hace falta abrir el layout para saber cuáles se usan.\n");
        }
        LevelData c = lv.convertTo(t, log);
        int[] fm = defaults(t);
        StringBuilder rep = new StringBuilder("Archivos del editor de levels, convertidos de " + GAMES[lv.game.ordinal()] + " a " + GAMES[t.ordinal()]);
        if (!romName.isEmpty()) rep.append(" (ROM: ").append(romName).append(')');
        rep.append("\n\n");
        int count = 0;
        for (int s = 0; s < NSLOT; s++) {
            if (s == PAL) continue;
            boolean has = s == TILES || s == BLOCKS ? loaded[s] : s == CHUNKS ? haveChunks : s == LAYFG ? haveLay
                : s == LAYBG ? haveLay && c.sepLayout() && c.bg.length > 0 : s == OBJS ? loaded[OBJS] : s == RINGS && loaded[RINGS] && !c.noRingFile();
            if (!has) continue;
            try {
                byte[] out = serializeOf(c, s, fm[s]);
                String base = (names[s] == null || isSeg(s) ? SLOT[s].toLowerCase().replace(' ', '_').replace("×", "x") : names[s]).replaceAll("\\.[A-Za-z0-9]{1,4}$", "");
                String fn = base + (s <= CHUNKS || s == LAYFG && (t == LevelData.Game.S2 || t == LevelData.Game.S3K || t == LevelData.Game.KC) || s == LAYBG && t == LevelData.Game.KC ? GfxCodec.extFor(fm[s]) : ".bin");
                writeInTree(parent, fn, out);
                rep.append(fn).append("  [").append(SLOT[s]).append(s == LAYFG && !c.sepLayout() ? " + BG" : "").append("]  ").append(GfxCodec.NAMES[fm[s]]).append(", ").append(out.length).append(" bytes\n");
                count++;
            } catch (Exception e) { rep.append("Error en ").append(SLOT[s]).append(": ").append(e.getMessage()).append('\n'); }
        }
        // colisión
        try { ColConvert.setAllowed(getSharedPreferences("lvl", MODE_PRIVATE).getString("allowedTiles", "")); } catch (Exception e) { ColConvert.allowed = null; }
        if (t != lv.game) {
            java.util.LinkedHashMap<String, byte[]> cf = null;
            if (lv.game == LevelData.Game.KC && CollisionData.kcTypes.length > 0 && CollisionData.baseH.length >= 4096 && CollisionData.baseA.length >= 256 && CollisionData.heights.length >= 4096) cf = ColConvert.fromKcToBase(CollisionData.kcTypes, c.numBlocks(), t, log, CollisionData.heights, CollisionData.kcRot, CollisionData.angles, CollisionData.baseH, CollisionData.baseR, CollisionData.baseA);
            else if (lv.game == LevelData.Game.KC && CollisionData.kcTypes.length > 0) cf = ColConvert.fromKc(CollisionData.kcTypes, c.numBlocks(), t, log, CollisionData.heights, CollisionData.kcRot, CollisionData.angles);
            else if (lv.game != LevelData.Game.KC && t == LevelData.Game.KC && CollisionData.hasIndex()) {
                cf = new java.util.LinkedHashMap<String, byte[]>();
                cf.put("Collision types.bin", ColConvert.toKc(CollisionData.index, c.numBlocks(), log));
            } else if (lv.game != LevelData.Game.KC && t != LevelData.Game.KC && CollisionData.hasIndex())
                cf = ColConvert.copy(CollisionData.heights, CollisionData.angles, CollisionData.index, c.numBlocks(), t, log);
            else if (lv.game == LevelData.Game.KC || t == LevelData.Game.KC || CollisionData.hasIndex()) log.append("Colisión: no hay colisión cargada para convertir (Colisión ▸ → abrir los archivos del juego de origen).\n");
            if (cf != null && lv.game == LevelData.Game.KC && t != LevelData.Game.KC) {   // guarda el resultado para retocarlo en el editor de colisión
                byte[] ch = cf.get("Collision array 1.bin"), ca = cf.get("Collision angles.bin");
                byte[] ci = cf.get("Collision index.bin"); if (ci == null) ci = cf.get("Collision index 1.bin");
                if (ch == null && CollisionData.baseH.length >= 4096) ch = CollisionData.baseH;
                if (ca == null && CollisionData.baseA.length >= 256) ca = CollisionData.baseA;
                if (ch != null && ca != null && ci != null) { CollisionData.convH = java.util.Arrays.copyOf(ch, 4096); CollisionData.convA = java.util.Arrays.copyOf(ca, 256); CollisionData.convI = ci.clone(); }
            }
            if (cf != null) for (java.util.Map.Entry<String, byte[]> e : cf.entrySet()) {
                writeInTree(parent, e.getKey(), e.getValue());
                rep.append(e.getKey()).append("  [Colisión]  ").append(e.getValue().length).append(" bytes\n");
                count++;
            }
        }
        if (loaded[PAL]) rep.append("\nLa paleta no se convierte ni se guarda aquí.\n");
        rep.append("\nAvisos de la conversión:\n").append(log.length() == 0 ? "ninguno\n" : log.toString());
        writeInTree(parent, "LEEME.txt", rep.toString().getBytes("UTF-8"));
        new AlertDialog.Builder(this).setTitle("Guardado como " + GAMES[t.ordinal()])
            .setMessage(count + " archivos escritos con las compresiones de ese juego.\n\n" + (log.length() == 0 ? "Sin avisos." : log.toString().trim())).setPositiveButton("OK", null).show();
    }

    /** Escribe en la carpeta elegida un archivo por cada cosa cargada (recomprimida) y un LEEME con su origen en la ROM. */
    void saveAllToTree(Uri tree, LevelData.Game target) throws Exception {
        if (target != null && target != lv.game) { saveConvertedToTree(tree, target); return; }
        String rootId = android.provider.DocumentsContract.getTreeDocumentId(tree);
        Uri parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, rootId);
        StringBuilder rep = new StringBuilder("Archivos del editor de levels");
        if (!romName.isEmpty()) rep.append(" (ROM: ").append(romName).append(')');
        rep.append("\n\n");
        int count = 0;
        for (int s = 0; s < NSLOT; s++) {
            if (!loaded[s]) continue;
            try {
                if (isSeg(s)) {
                    java.util.ArrayList<Seg> l = segs.get(s);
                    for (int i = 0; i < l.size(); i++) {
                        Seg g = l.get(i);
                        byte[] out = segBytes(s, i);
                        String base = (g.name == null ? SLOT[s] : g.name).replaceAll("\\.[A-Za-z0-9]{1,4}$", "");
                        String fn = base + GfxCodec.extFor(fmtSp[s].getSelectedItemPosition());
                        writeInTree(parent, fn, out);
                        rep.append(fn).append("  [").append(SLOT[s]).append("]  ").append(out.length).append(" bytes");
                        if (g.romOff >= 0) rep.append("  — origen en la ROM: $").append(String.format("%06X", g.romOff)).append(", ocupaba ").append(g.romComp).append(" bytes");
                        rep.append('\n'); count++;
                    }
                } else if (s != PAL) {
                    byte[] out = serialize(s);
                    String base = (names[s] == null ? SLOT[s].toLowerCase().replace(' ', '_') : names[s]).replaceAll("\\.[A-Za-z0-9]{1,4}$", "");
                    String fn = base + ".bin";
                    writeInTree(parent, fn, out);
                    rep.append(fn).append("  [").append(SLOT[s]).append("]  ").append(out.length).append(" bytes");
                    if (romOffSlot[s] >= 0) rep.append("  — origen en la ROM: $").append(String.format("%06X", romOffSlot[s])).append(", ocupaba ").append(romLenSlot[s]).append(" bytes");
                    rep.append('\n'); count++;
                }
            } catch (Exception e) { rep.append("Error en ").append(SLOT[s]).append(": ").append(e.getMessage()).append('\n'); }
        }
        rep.append("\nSi un archivo comprimido ocupa más que el original, no cabe en su lugar: hay que reubicarlo en la ROM y cambiar su puntero.\n");
        writeInTree(parent, "LEEME.txt", rep.toString().getBytes("UTF-8"));
        new AlertDialog.Builder(this).setTitle("Guardado en la carpeta").setMessage(count + " archivos escritos, con un LEEME.txt que indica de dónde salió cada uno en la ROM.").setPositiveButton("OK", null).show();
    }

    private void writeInTree(Uri parent, String name, byte[] data) throws Exception {
        Uri f = android.provider.DocumentsContract.createDocument(getContentResolver(), parent, "application/octet-stream", name);
        if (f == null) throw new Exception("no se pudo crear " + name);
        OutputStream os = getContentResolver().openOutputStream(f);
        try { os.write(data); } finally { os.close(); }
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

    byte[] segBytes(int s, int i) throws Exception {
        Seg g = segs.get(s).get(i);
        byte[] w = whole(s);
        int ub = unitBytes(s), total = w.length / ub;
        int end = lastSeg(s, i) ? total : Math.min(total, g.off + g.len);
        int from = Math.min(g.off, end);
        byte[] part = java.util.Arrays.copyOfRange(w, from * ub, end * ub);
        byte[] out = GfxCodec.encode(fmtSp[s].getSelectedItemPosition(), part);
        if (out == null) throw new Exception("no se pudo comprimir");
        return out;
    }

    void writeSeg(int s, int i) throws Exception {
        Seg g = segs.get(s).get(i);
        byte[] w = whole(s);
        int ub = unitBytes(s), total = w.length / ub;
        int end = lastSeg(s, i) ? total : Math.min(total, g.off + g.len);
        byte[] out = segBytes(s, i);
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
        boolean s1 = lv.s1();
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
        int[] d = view.data();
        int w = view.pw(), i = cy * w + cx;
        if (tool == LevelView.LOOP) {
            if (!lv.s1()) { toast("El flag de loop solo existe en Sonic 1"); return; }
            d[i] = d[i] ^ 0x80; dirty[LAYFG] = dirty[LAYBG] = true; view.invalidate();
        } else if (tool == LevelView.ERASE) {
            if (d[i] != 0) { d[i] = 0; dirty[LAYFG] = dirty[LAYBG] = true; view.invalidate(); }
        } else if (tool == LevelView.PAINT) {
            int nv = paintValue(d[i]);
            if (d[i] != nv) { d[i] = nv; dirty[LAYFG] = dirty[LAYBG] = true; view.invalidate(); }
        } else if (tool == LevelView.PICK) {
            pickCell(d[i]);
        } else if (tool == LevelView.FILL) {
            floodFill(cx, cy);
        } else if (tool == LevelView.PASTE) {
            pasteAt(cx, cy);
        }
        updateStatus();
    }

    void pickCell(int v) {
        if (lv.spin()) {
            selFlip = lv.cellFlags(v);
            flipHBtn.setText("Flip H: " + ((selFlip & LevelData.SPIN_FLIPH) != 0 ? "sí" : "no"));
            flipVBtn.setText("Flip V: " + ((selFlip & LevelData.SPIN_FLIPV) != 0 ? "sí" : "no"));
            select(lv.cellChunk(v));
        } else select(lv.s1() ? v & 0x7F : v & 0xFF);
    }

    void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); }

    /** Los editores avisan aquí cuando cambian los datos de una ranura. */
    void edited(int slot) {
        dirty[slot] = true;
        if (lv.spin() && slot == CHUNKS) dirty[BLOCKS] = true;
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
        boolean s1 = lv.s1();
        for (int[] pl : new int[][] { lv.fg, lv.bg })
            for (int i = 0; i < pl.length; i++) {
                int ci = lv.cellChunk(pl[i]);
                if (ci == c) ci = s1 ? -1 : 0; else if (ci > c) ci--;
                pl[i] = lv.cellOf(ci, pl[i]);
            }
        dirty[LAYFG] = dirty[LAYBG] = true;
        int max = lv.numChunks() - 1 + (s1 ? 1 : 0);
        selValue = Math.max(0, Math.min(selValue, max));
        edited(CHUNKS);
        toast("Chunk " + c + " borrado");
    }

    /** Reordenar chunks: sube, baja, mueve a una posición o intercambia; el layout se renumera para que el nivel se vea igual. */
    void reorderChunks() {
        final int c = view.chunkOf(selValue);
        if (c < 0 || c >= lv.numChunks()) { toast("Elegí un chunk (paleta de chunks o gotero)"); return; }
        final int n = lv.numChunks();
        new AlertDialog.Builder(this).setTitle("Reordenar chunk " + c + " (de " + n + ")")
            .setItems(new String[] {"Subir una posición (−1)", "Bajar una posición (+1)", "Mover a la posición…", "Intercambiar con otro chunk…", "Ordenar por uso en el nivel"},
                new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) {
                    if (w == 0) moveChunk(c, c - 1);
                    else if (w == 1) moveChunk(c, c + 1);
                    else if (w == 4) sortChunksByUse();
                    else askChunkTarget(c, w == 3);
                } }).setNegativeButton("Cancelar", null).show();
    }

    void askChunkTarget(final int c, final boolean swap) {
        final android.widget.EditText e = new android.widget.EditText(this);
        e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); e.setHint("0 – " + (lv.numChunks() - 1));
        new AlertDialog.Builder(this).setTitle(swap ? "Intercambiar chunk " + c + " con…" : "Mover chunk " + c + " a la posición…").setView(e)
            .setPositiveButton("Aceptar", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) {
                try {
                    int t = Integer.parseInt(e.getText().toString().trim());
                    if (swap) swapChunks(c, t); else moveChunk(c, t);
                } catch (NumberFormatException x) { toast("Número no válido"); }
            } }).setNegativeButton("Cancelar", null).show();
    }

    void moveChunk(int from, int to) {
        int n = lv.numChunks();
        if (to < 0 || to >= n) { toast("Esa posición no existe"); return; }
        if (from == to) return;
        int[] order = new int[n];                      // order[nueva posición] = chunk viejo
        java.util.ArrayList<Integer> l = new java.util.ArrayList<Integer>();
        for (int i = 0; i < n; i++) l.add(i);
        l.remove(Integer.valueOf(from)); l.add(to, from);
        for (int i = 0; i < n; i++) order[i] = l.get(i);
        applyChunkOrder(order, from);
    }

    void swapChunks(int a, int b) {
        int n = lv.numChunks();
        if (b < 0 || b >= n) { toast("Esa posición no existe"); return; }
        if (a == b) return;
        int[] order = new int[n];
        for (int i = 0; i < n; i++) order[i] = i;
        order[a] = b; order[b] = a;
        applyChunkOrder(order, a);
    }

    void sortChunksByUse() {
        final int n = lv.numChunks();
        final int[] use = new int[n];
        boolean s1 = lv.s1();
        for (int[] pl : new int[][] { lv.fg, lv.bg })
            for (int i = 0; i < pl.length; i++) { int ci = view.chunkOf(pl[i]); if (ci >= 0 && ci < n) use[ci]++; }
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        java.util.Arrays.sort(idx, new java.util.Comparator<Integer>() {
            public int compare(Integer x, Integer y) { return use[y] != use[x] ? use[y] - use[x] : x - y; }
        });
        int[] order = new int[n];
        for (int i = 0; i < n; i++) order[i] = idx[i];
        applyChunkOrder(order, view.chunkOf(selValue));
    }

    /** order[nueva posición] = chunk viejo. Permuta los datos y renumera el layout. */
    void applyChunkOrder(int[] order, int follow) {
        int n = lv.numChunks(), w = lv.chunkWords();
        int[] remap = new int[n];
        for (int i = 0; i < n; i++) remap[order[i]] = i;
        int[] nc = new int[lv.chunks.length];
        for (int i = 0; i < n; i++) System.arraycopy(lv.chunks, order[i] * w, nc, i * w, w);
        lv.chunks = nc;
        boolean s1 = lv.s1();
        undoS.clear(); redoS.clear();      // el historial del layout ya no coincide con los chunks
        for (int[] pl : new int[][] { lv.fg, lv.bg })
            for (int i = 0; i < pl.length; i++) {
                int ci = lv.cellChunk(pl[i]);
                if (ci >= 0 && ci < n) pl[i] = lv.cellOf(remap[ci], pl[i]);
            }
        dirty[LAYFG] = dirty[LAYBG] = true;
        edited(CHUNKS);
        view.invalidateAll();
        select(remap[Math.max(0, Math.min(n - 1, follow))] + (s1 ? 1 : 0));
        toast("Chunks reordenados; el layout se renumeró");
    }

    void dupChunk() {
        int n = lv.chunkWords();
        int c = view.chunkOf(selValue);
        if (c < 0 || c >= lv.numChunks()) { toast("Elegí un chunk"); return; }
        int maxc = lv.maxChunks();
        if (lv.numChunks() >= maxc) { toast("Ya hay el máximo de chunks (" + maxc + ")"); return; }
        int[] nc = java.util.Arrays.copyOf(lv.chunks, lv.chunks.length + n);
        System.arraycopy(lv.chunks, c * n, nc, lv.chunks.length, n);
        lv.chunks = nc;
        edited(CHUNKS);
        select(lv.numChunks() - 1 + (lv.s1() ? 1 : 0));
        toast("Chunk duplicado: " + (lv.numChunks() - 1));
    }

    // ---------- entidades ----------
    int newId = 1, newSub = 0;
    String objZone = null;

    /** En Sonic 1 la zona sale del orden de la tabla de niveles (GHZ, LZ, MZ, SLZ, SYZ, SBZ). */
    void autoObjZone(RomLevels.Level l) {
        if (lv.game != LevelData.Game.S1 || levels == null) return;
        int i = levels.indexOf(l);
        String[] z = {"GHZ", "LZ", "MZ", "SLZ", "SYZ", "SBZ"};
        if (i >= 0 && i < z.length) objZone = z[i];
    }

    void entDown(float x, float y) {
        int tool = view.tool;
        if (tool == LevelView.START) { setStart(x, y); return; }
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
        if (view.tool == LevelView.START) { setStart(x, y); return; }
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
        final android.widget.EditText ei = isObj ? field(box, "ID (hex)" + (ObjectNames.name(lv.game, objZone, o.id) != null ? " – " + ObjectNames.name(lv.game, objZone, o.id) : ""), Integer.toHexString(o.id)) : null;
        if (isObj && ObjectNames.has(lv.game)) {
            Button pk = new Button(this); pk.setText("Elegir del catálogo"); pk.setAllCaps(false);
            final android.widget.EditText eiF = ei;
            pk.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                final java.util.List<Object[]> cat = ObjectNames.catalog(lv.game, objZone);
                String[] rows = new String[cat.size()];
                for (int i = 0; i < rows.length; i++) rows[i] = String.format("%02X", (Integer) cat.get(i)[0]) + "  " + cat.get(i)[1];
                new AlertDialog.Builder(LevelActivity.this).setTitle("Objeto").setItems(rows, new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) { eiF.setText(Integer.toHexString((Integer) cat.get(w)[0])); }
                }).show();
            } });
            box.addView(pk);
        }
        final android.widget.EditText es = isObj ? field(box, "Subtipo (hex)", Integer.toHexString(o.sub)) : null;
        final android.widget.CheckBox cx = new android.widget.CheckBox(this), cy = new android.widget.CheckBox(this), cr = new android.widget.CheckBox(this);
        final android.widget.EditText es2 = isObj && lv.obj8() ? field(box, "Subtipo 2 (hex)", Integer.toHexString(o.sub2)) : null;
        final android.widget.CheckBox tp = new android.widget.CheckBox(this), tpa = new android.widget.CheckBox(this), tf = new android.widget.CheckBox(this);
        if (isObj) {
            cx.setText("Flip X"); cy.setText("Flip Y"); cr.setText(lv.game == LevelData.Game.KC ? "Ignorar Y al cargar" : "Recordar (respawn)");
            cx.setChecked(o.xflip); cy.setChecked(o.yflip); cr.setChecked(o.respawn);
            box.addView(cx); box.addView(cy); box.addView(cr);
            if (lv.game == LevelData.Game.SCD) {
                tp.setText("Aparece en Presente"); tpa.setText("Aparece en Pasado"); tf.setText("Aparece en Futuro");
                tp.setChecked(o.present); tpa.setChecked(o.past); tf.setChecked(o.future);
                box.addView(tp); box.addView(tpa); box.addView(tf);
            }
        }
        new AlertDialog.Builder(this).setTitle(isObj ? "Objeto" : "Anillo").setView(box)
            .setPositiveButton("Aceptar", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) {
                try {
                    int x = Integer.parseInt(ex.getText().toString().trim()), y = Integer.parseInt(ey.getText().toString().trim());
                    if (isObj) {
                        o.x = x & 0xFFFF; o.y = lv.game == LevelData.Game.KC ? y & 0xFFFF : y & 0xFFF;
                        o.id = Integer.parseInt(ei.getText().toString().trim(), 16) & 0xFF;
                        o.sub = Integer.parseInt(es.getText().toString().trim(), 16) & 0xFF;
                        o.xflip = cx.isChecked(); o.yflip = cy.isChecked(); o.respawn = cr.isChecked();
                        if (es2 != null) o.sub2 = Integer.parseInt(es2.getText().toString().trim(), 16) & 0xFF;
                        if (lv.game == LevelData.Game.SCD) { o.present = tp.isChecked(); o.past = tpa.isChecked(); o.future = tf.isChecked(); }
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
        String[] tn = {"mover", "pintar", "gotero", "entidad", "añadir objeto", "añadir anillo", "loop", "goma", "selección", "balde", "pegar", "inicio", "colisión (pincel)", "colisión (gotero)", "colisión (editar bloque)", "colisión (bloque → baldosa de destino)"};
        status.setText(lv.numBlocks() + " bloques · " + lv.numChunks() + " chunks · " + rn.numTiles() + " baldosas · chunk activo " + selValue + (rom != null ? " · ROM " + hits.size() + " bloques" : "") + " · " + lv.objs.size() + " obj · " + lv.rings.size() + " anillos · modo " + tn[view.tool]);
    }
}
