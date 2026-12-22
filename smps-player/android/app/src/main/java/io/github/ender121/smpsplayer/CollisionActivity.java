package io.github.ender121.smpsplayer;

import android.app.Activity;
import android.app.AlertDialog;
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
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;

/**
 * Editor de colisión de Sonic 1 / 2 / 3&K / CD: 256 baldosas de altura de 16 columnas (array 1), ángulos (256 bytes),
 * el índice bloque → baldosa de colisión y el array rotado (array 2, que se genera solo al guardar).
 */
public class CollisionActivity extends Activity {
    static final int REQ_H = 1, REQ_A = 2, REQ_I = 3, REQ_SH = 11, REQ_SR = 12, REQ_SA = 13, REQ_SI = 14, REQ_TILES = 4, REQ_BLOCKS = 5, REQ_PAL = 6;

    byte[] heights = new byte[4096];       // 256 baldosas × 16 columnas, con signo
    byte[] angles = new byte[256];
    byte[] index = new byte[0x300];        // un byte por bloque 16×16
    byte[] outBytes;
    boolean tapAssign;                     // tocar una baldosa de la grilla la asigna al bloque actual
    boolean showArt = true;                // dibujo del bloque detrás de la baldosa
    boolean conv;                          // editando el resultado de la última conversión (CollisionData.conv*)
    boolean kc;                            // modo Chaotix: el índice es el «tipo» por bloque (0 nada, 1 sólido, 2+ pendientes de la tabla)
    int sel = 1, blockNo = 0;
    int mode = 0;                          // 0 suelo (desde abajo), 1 techo (desde arriba), 2 borrar columna
    byte[] clipH; int clipA;
    final ArrayList<byte[]> undo = new ArrayList<byte[]>();   // [4096 + 256] por instantánea

    Pair pair; Grid grid; Edit edit; TextView info; EditText eAngle, eBlock, eIdxVal;
    TextView idxInfo;

    // ---------------------------------------------------------------- UI
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        kc = getIntent().getBooleanExtra("kc", false);
        conv = getIntent().getBooleanExtra("conv", false);
        if (conv) {
            kc = false; heights = CollisionData.convH.clone(); angles = CollisionData.convA.clone(); index = CollisionData.convI.clone();
            if (heights.length < 4096) heights = new byte[4096];
            if (angles.length < 256) angles = new byte[256];
            sel = CollisionData.sel; blockNo = getIntent().getIntExtra("blk", 0);
            setTitle("Resultado de la conversión");
        } else {
        heights = CollisionData.heights; angles = CollisionData.angles; index = kc ? CollisionData.kcTypes : CollisionData.index; sel = CollisionData.sel; blockNo = CollisionData.block;
        if (kc) {   // las tablas de Chaotix traen la entrada 0 = lleno y 1 = vacío; acá se ven como el índice: 0 = sin colisión, 1 = sólido
            heights = swapH(heights); angles = swapA(angles);
            setTitle("Colisión de Chaotix");
        }
        }
        if (index.length == 0) index = new byte[kc ? 0x800 : 0x300];
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        HorizontalScrollView r1 = new HorizontalScrollView(this);
        LinearLayout l1 = new LinearLayout(this);
        l1.addView(btn("Abrir alturas", new View.OnClickListener() { public void onClick(View v) { pick(REQ_H); } }));
        l1.addView(btn("Abrir ángulos", new View.OnClickListener() { public void onClick(View v) { pick(REQ_A); } }));
        l1.addView(btn("Abrir índice", new View.OnClickListener() { public void onClick(View v) { pick(REQ_I); } }));
        l1.addView(btn("Guardar alturas", new View.OnClickListener() { public void onClick(View v) { save(REQ_SH, kc ? "HMaps.bin" : "collision_array_1.bin"); } }));
        l1.addView(btn("Guardar rotado", new View.OnClickListener() { public void onClick(View v) { save(REQ_SR, kc ? "HMapsR.bin" : "collision_array_2.bin"); } }));
        l1.addView(btn("Guardar ángulos", new View.OnClickListener() { public void onClick(View v) { save(REQ_SA, kc ? "Angles.bin" : "angles.bin"); } }));
        l1.addView(btn("Guardar índice", new View.OnClickListener() { public void onClick(View v) { save(REQ_SI, kc ? "Collision.bin" : "collision_index.bin"); } }));
        r1.addView(l1);
        root.addView(r1);
        HorizontalScrollView r0 = new HorizontalScrollView(this);
        LinearLayout l0 = new LinearLayout(this);
        l0.addView(btn("Abrir baldosas (.nem)", new View.OnClickListener() { public void onClick(View v) { pick(REQ_TILES); } }));
        l0.addView(btn("Abrir bloques (.eni)", new View.OnClickListener() { public void onClick(View v) { pick(REQ_BLOCKS); } }));
        l0.addView(btn("Abrir paleta", new View.OnClickListener() { public void onClick(View v) { pick(REQ_PAL); } }));
        r0.addView(l0);
        root.addView(r0, 0);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        pair = new Pair(this);
        body.addView(pair, new LinearLayout.LayoutParams(-1, 0));
        grid = new Grid(this);
        body.addView(grid, new LinearLayout.LayoutParams(-1, 0));
        info = new TextView(this); info.setTextSize(13);
        body.addView(info);
        edit = new Edit(this);
        body.addView(edit, new LinearLayout.LayoutParams(-1, 0));

        LinearLayout m = new LinearLayout(this);
        m.addView(btn("Suelo ↑", new View.OnClickListener() { public void onClick(View v) { mode = 0; } }));
        m.addView(btn("Techo ↓", new View.OnClickListener() { public void onClick(View v) { mode = 1; } }));
        m.addView(btn("Tocar=asignar", new View.OnClickListener() { public void onClick(View v) { tapAssign = !tapAssign; toast(tapAssign ? "Tocar una baldosa la asigna al bloque " + blockNo : "Tocar solo elige la baldosa"); } }));
        m.addView(btn("Arte ◐", new View.OnClickListener() { public void onClick(View v) { showArt = !showArt; edit.invalidate(); } }));
        m.addView(btn("Borrar col.", new View.OnClickListener() { public void onClick(View v) { mode = 2; } }));
        m.addView(btn("Vaciar", new View.OnClickListener() { public void onClick(View v) { if (locked()) return; push(); Arrays.fill(heights, sel * 16, sel * 16 + 16, (byte) 0); refresh(); } }));
        m.addView(btn("Lleno", new View.OnClickListener() { public void onClick(View v) { if (locked()) return; push(); Arrays.fill(heights, sel * 16, sel * 16 + 16, (byte) 16); refresh(); } }));
        body.addView(m);
        LinearLayout m2 = new LinearLayout(this);
        m2.addView(btn("Voltear ↔", new View.OnClickListener() { public void onClick(View v) { flip(true); } }));
        m2.addView(btn("Voltear ↕", new View.OnClickListener() { public void onClick(View v) { flip(false); } }));
        m2.addView(btn("Copiar", new View.OnClickListener() { public void onClick(View v) { clipH = Arrays.copyOfRange(heights, sel * 16, sel * 16 + 16); clipA = angles[sel] & 255; toast("Copiada la baldosa " + sel); } }));
        m2.addView(btn("Pegar", new View.OnClickListener() { public void onClick(View v) { if (clipH == null) return; if (locked()) return; push(); System.arraycopy(clipH, 0, heights, sel * 16, 16); angles[sel] = (byte) clipA; refresh(); } }));
        m2.addView(btn("↶", new View.OnClickListener() { public void onClick(View v) { undo(); } }));
        body.addView(m2);

        LinearLayout a = new LinearLayout(this);
        TextView ta = new TextView(this); ta.setText("Ángulo (hex): ");
        eAngle = new EditText(this); eAngle.setSingleLine(true); eAngle.setMinEms(3);
        a.addView(ta); a.addView(eAngle);
        a.addView(btn("Poner", new View.OnClickListener() { public void onClick(View v) {
            try { if (locked()) return; push(); angles[sel] = (byte) Integer.parseInt(eAngle.getText().toString().trim().replace("$", ""), 16); refresh(); } catch (Exception e) { toast("Valor no válido"); } } }));
        a.addView(btn("Ángulo auto", new View.OnClickListener() { public void onClick(View v) { if (locked()) return; push(); angles[sel] = (byte) autoAngle(sel); refresh(); } }));
        body.addView(a);

        LinearLayout ix = new LinearLayout(this);
        idxInfo = new TextView(this); idxInfo.setTextSize(13);
        TextView tb = new TextView(this); tb.setText("Bloque: ");
        eBlock = new EditText(this); eBlock.setSingleLine(true); eBlock.setText("0"); eBlock.setMinEms(3);
        eIdxVal = new EditText(this); eIdxVal.setSingleLine(true); eIdxVal.setMinEms(3);
        ix.addView(tb); ix.addView(eBlock);
        ix.addView(btn("Ir", new View.OnClickListener() { public void onClick(View v) { try { blockNo = Math.max(0, Integer.parseInt(eBlock.getText().toString().trim())); refresh(); } catch (Exception e) { toast("Número no válido"); } } }));
        ix.addView(btn("◀", new View.OnClickListener() { public void onClick(View v) { blockNo = Math.max(0, blockNo - 1); refresh(); } }));
        ix.addView(btn("▶", new View.OnClickListener() { public void onClick(View v) { blockNo++; refresh(); } }));
        body.addView(ix);
        LinearLayout ix2 = new LinearLayout(this);
        TextView tv = new TextView(this); tv.setText("Colisión (hex): ");
        ix2.addView(tv); ix2.addView(eIdxVal);
        ix2.addView(btn("Asignar", new View.OnClickListener() { public void onClick(View v) {
            try {
                int val = Integer.parseInt(eIdxVal.getText().toString().trim().replace("$", ""), 16) & 255;
                if (blockNo >= index.length) index = Arrays.copyOf(index, blockNo + 1);
                index[blockNo] = (byte) val; sel = val; refresh();
            } catch (Exception e) { toast("Valor no válido"); } } }));
        ix2.addView(btn("Usar la elegida", new View.OnClickListener() { public void onClick(View v) {
            if (blockNo >= index.length) index = Arrays.copyOf(index, blockNo + 1);
            index[blockNo] = (byte) sel; refresh(); } }));
        body.addView(ix2);
        body.addView(idxInfo);

        ScrollView sv = new ScrollView(this);
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
        root.post(new Runnable() { public void run() {
            int w = grid.getWidth();
            grid.getLayoutParams().height = w; edit.getLayoutParams().height = w; pair.getLayoutParams().height = w / 2;
            grid.requestLayout(); edit.requestLayout(); pair.requestLayout();
        } });
        refresh();
        int ao = getIntent().getIntExtra("open", 0);
        if (ao != 0) pick(ao);
    }

    private Button btn(String t, View.OnClickListener l) {
        Button x = new Button(this);
        x.setText(t); x.setTextSize(12); x.setAllCaps(false); x.setOnClickListener(l);
        return x;
    }

    void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); }

    /** Entradas 0 y 1 intercambiadas (tablas de Chaotix ↔ vista por tipo). */
    static byte[] swapH(byte[] h) {
        byte[] o = Arrays.copyOf(h, 4096);
        for (int i = 0; i < 16; i++) { o[i] = h[16 + i]; o[16 + i] = h[i]; }
        return o;
    }
    static byte[] swapA(byte[] a) {
        byte[] o = Arrays.copyOf(a, 256);
        o[0] = a[1]; o[1] = a[0];
        return o;
    }
    boolean locked() {
        if (kc && sel < 2) { toast("En Chaotix las baldosas 0 (sin colisión) y 1 (sólida) son fijas"); return true; }
        return false;
    }

    void refresh() {
        if (conv) { CollisionData.convH = heights; CollisionData.convA = angles; CollisionData.convI = index; }
        else {
        CollisionData.heights = kc ? swapH(heights) : heights; CollisionData.angles = kc ? swapA(angles) : angles;
        if (kc) CollisionData.kcTypes = index; else CollisionData.index = index; CollisionData.sel = sel; CollisionData.block = blockNo;
        }
        info.setText((kc && sel == 0 ? "[sin colisión] " : kc && sel == 1 ? "[bloque sólido] " : "") + "Baldosa " + sel + " ($" + Integer.toHexString(sel).toUpperCase() + ")  ·  ángulo $" + Integer.toHexString(angles[sel] & 255).toUpperCase()
            + "  ·  alturas: " + heightsText(sel));
        eAngle.setText(Integer.toHexString(angles[sel] & 255).toUpperCase());
        eBlock.setText(String.valueOf(blockNo));
        int v = blockNo < index.length ? index[blockNo] & 255 : 0;
        eIdxVal.setText(Integer.toHexString(v).toUpperCase());
        idxInfo.setText("Bloque " + blockNo + " → baldosa de colisión " + v + (blockNo >= index.length ? " (fuera del archivo)" : "") + ". Índice con " + index.length + " bloques.");
        grid.invalidate(); edit.invalidate(); pair.invalidate();
    }

    String heightsText(int t) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 16; i++) s.append(heights[t * 16 + i]).append(i < 15 ? " " : "");
        return s.toString();
    }

    // ---------------------------------------------------------------- deshacer / edición
    void push() {
        byte[] s = new byte[4096 + 256];
        System.arraycopy(heights, 0, s, 0, 4096); System.arraycopy(angles, 0, s, 4096, 256);
        undo.add(s);
        if (undo.size() > 200) undo.remove(0);
    }

    void undo() {
        if (undo.isEmpty()) { toast("No hay nada que deshacer"); return; }
        byte[] s = undo.remove(undo.size() - 1);
        System.arraycopy(s, 0, heights, 0, 4096); System.arraycopy(s, 4096, angles, 0, 256);
        refresh();
    }

    void flip(boolean horizontal) {
        if (locked()) return;
        push();
        byte[] t = Arrays.copyOfRange(heights, sel * 16, sel * 16 + 16);
        if (horizontal) { for (int x = 0; x < 16; x++) heights[sel * 16 + x] = t[15 - x]; angles[sel] = (byte) (-(angles[sel] & 255)); }
        else {
            // espejo vertical: suelo ↔ techo (la altura h pasa a -h)
            for (int x = 0; x < 16; x++) heights[sel * 16 + x] = (byte) -t[x];
            angles[sel] = (byte) (0x80 - (angles[sel] & 255) + 0x100);
        }
        refresh();
    }

    /** Ángulo según la inclinación entre la primera y la última columna con colisión (para suelos). */
    int autoAngle(int t) {
        int a = -1, b = -1;
        for (int x = 0; x < 16; x++) if (heights[t * 16 + x] != 0) { if (a < 0) a = x; b = x; }
        if (a < 0 || a == b) return 0;
        double dh = heights[t * 16 + a] - heights[t * 16 + b];       // baja hacia la derecha → ángulo positivo
        double ang = Math.atan2(dh, b - a);
        return (int) Math.round(ang * 256.0 / (2 * Math.PI)) & 255;
    }

    // ---------------------------------------------------------------- archivos
    void pick(int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, req);
    }

    void save(int req, String name) {
        if (req == REQ_SH) outBytes = kc ? swapH(heights) : heights.clone();
        else if (req == REQ_SR) outBytes = rotated(kc ? swapH(heights) : heights);
        else if (req == REQ_SA) outBytes = kc ? swapA(angles) : angles.clone();
        else outBytes = index.clone();
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, name);
        startActivityForResult(i, req);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        boolean auto = getIntent().getIntExtra("open", 0) != 0 && req < REQ_SH;
        if (res != RESULT_OK || data == null || data.getData() == null) { if (auto) finish(); return; }
        Uri u = data.getData();
        try {
            if (req >= REQ_SH) {
                OutputStream os = getContentResolver().openOutputStream(u, "wt");
                if (os == null) throw new Exception("no se pudo escribir");
                try { os.write(outBytes); } finally { os.close(); }
                toast("Guardado (" + outBytes.length + " bytes)");
                return;
            }
            byte[] f = readAll(u);
            if (req == REQ_TILES || req == REQ_BLOCKS || req == REQ_PAL) { loadArt(req, f, u); return; }
            if (req == REQ_H) {
                if (f.length < 16) throw new Exception("archivo demasiado pequeño");
                heights = Arrays.copyOf(f, 4096);
                if (kc) heights = swapH(heights);
                toast("Alturas: " + Math.min(256, f.length / 16) + " baldosas" + (f.length > 4096 ? " (se usaron los primeros 4096 bytes)" : ""));
            } else if (req == REQ_A) {
                angles = Arrays.copyOf(f, 256);
                if (kc) angles = swapA(angles);
            } else if (req == REQ_I) {
                index = f.length == 0 ? new byte[1] : f;
                blockNo = 0;
                toast("Índice: " + f.length + " bloques");
            }
            undo.clear();
            refresh();
            if (auto) finish();
        } catch (Exception e) { toast("Error: " + e.getMessage()); }
    }

    /** Carga baldosas Nemesis, bloques Enigma o una paleta para ver el dibujo de cada bloque sin pasar por el editor de niveles. */
    void loadArt(int req, byte[] f, Uri u) throws Exception {
        if (CollisionData.userArt == null) {
            LevelData l = new LevelData(LevelData.Game.S1);
            LevelRenderer base = CollisionData.art;
            LevelRenderer n = new LevelRenderer(l);
            if (base != null) {
                n.tiles = base.tiles.clone();
                for (int i = 0; i < 4; i++) n.pal[i] = base.pal[i].clone();
                l.blocks = base.lv.blocks.clone();
            }
            CollisionData.userArt = n;
        }
        LevelRenderer rn = CollisionData.userArt;
        String name = "";
        try { android.database.Cursor c = getContentResolver().query(u, null, null, null, null);
              if (c != null) { try { if (c.moveToFirst()) { int i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME); if (i >= 0) name = c.getString(i); } } finally { c.close(); } } } catch (Exception ignore) {}
        if (req == REQ_TILES) {
            GfxCodec.R r = GfxCodec.open(f, name, GfxCodec.detect(f, name) == GfxCodec.RAW && name.toLowerCase().endsWith(".nem") ? GfxCodec.NEM : -1);
            rn.tiles = r.data; toast("Baldosas: " + r.data.length / 32 + (r.fmt == GfxCodec.RAW ? " (crudo)" : " (" + GfxCodec.NAMES[r.fmt] + ")"));
        } else if (req == REQ_BLOCKS) {
            GfxCodec.R r = GfxCodec.open(f, name, -1);
            rn.lv.setBlocks(r.data); toast("Bloques: " + rn.lv.numBlocks() + (r.fmt == GfxCodec.RAW ? " (crudo)" : " (" + GfxCodec.NAMES[r.fmt] + ")"));
        } else {
            if (f.length >= 32) rn.loadPalette(f, 0);
            toast("Paleta: " + Math.min(4, f.length / 32) + " líneas");
        }
        edit.invalidate();
    }

    private byte[] readAll(Uri u) throws Exception {
        InputStream in = getContentResolver().openInputStream(u);
        if (in == null) throw new Exception("no se pudo abrir el archivo");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try { byte[] buf = new byte[65536]; int n; while ((n = in.read(buf)) > 0) bo.write(buf, 0, n); } finally { in.close(); }
        return bo.toByteArray();
    }

    // ---------------------------------------------------------------- array rotado (mismo algoritmo que SonLVL)
    static byte[] rotated(byte[] heights) {
        byte[] out = new byte[4096];
        for (int i = 0; i < 256; i++) {
            for (int y = 0; y < 16; y++) {
                int height = 0, misses = 0, st = 16;
                boolean f = false;
                for (int x = 0; x < 16; x++) {
                    int c = heights[i * 16 + 15 - x];
                    if (c > 0) {
                        if (c >= 16 - y) { height = x + 1; misses = 0; if (!f) { f = true; st = x; } } else misses++;
                    } else if (c == 0) misses++;
                    else {
                        if (c <= -y - 1) { height = x + 1; misses = 0; if (!f) { f = true; st = x; } } else misses++;
                    }
                    if (x == 0 && misses == 1) break;
                    if (misses == 3) break;
                }
                int negheight = 0, rst = 16;
                misses = 0; f = false;
                for (int x = 0; x < 16; x++) {
                    int c = heights[i * 16 + x];
                    if (c > 0) {
                        if (c >= 16 - y) { negheight = -x - 1; misses = 0; if (!f) { f = true; rst = x; } } else misses++;
                    } else if (c == 0) misses++;
                    else {
                        if (c <= -y - 1) { negheight = -x - 1; misses = 0; if (!f) { f = true; rst = x; } } else misses++;
                    }
                    if (x == 0 && misses == 1) break;
                    if (misses == 3) break;
                }
                int r = height;
                if (Math.abs(negheight) > height || st > rst) r = negheight;
                if (rst > st) r = height;
                out[i * 16 + y] = (byte) r;
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- vistas
    static boolean solid(byte[] h, int t, int x, int y) {
        int v = h[t * 16 + x];
        return v > 0 ? y >= 16 - v : v < 0 && y < -v;
    }

    /** El bloque actual: a la izquierda solo el dibujo, a la derecha el dibujo con la colisión que tiene asignada (índice[bloque]). */
    final class Pair extends View {
        final Paint p = new Paint();
        Pair(android.content.Context c) { super(c); }
        @Override protected void onDraw(Canvas cv) {
            cv.drawColor(0xFF101018);
            float side = Math.min(getHeight(), getWidth() / 2f) - 8;
            if (side <= 0) return;
            float x0 = (getWidth() / 2f - side) / 2f, x1 = getWidth() / 2f + x0, y0 = (getHeight() - side) / 2f, cs = side / 16f;
            LevelRenderer rn = CollisionData.userArt != null ? CollisionData.userArt : CollisionData.art;
            android.graphics.Bitmap bm = null;
            if (rn != null && rn.lv.numBlocks() > 0) {
                int[] px = new int[256];
                rn.drawBlock(blockNo, px, 16, 0, 0, false, false);
                bm = android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888);
                bm.setPixels(px, 0, 16, 0, 0, 16, 16);
            }
            p.setFilterBitmap(false); p.setStyle(Paint.Style.FILL);
            for (int k = 0; k < 2; k++) {
                float ox = k == 0 ? x0 : x1;
                p.setColor(0xFF303040); cv.drawRect(ox, y0, ox + side, y0 + side, p);
                if (bm != null) cv.drawBitmap(bm, null, new android.graphics.RectF(ox, y0, ox + side, y0 + side), p);
            }
            int t = blockNo < index.length ? index[blockNo] & 255 : 0;
            p.setColor(0xA0FF3030);
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++)
                if (solid(heights, t, x, y)) cv.drawRect(x1 + x * cs, y0 + y * cs, x1 + (x + 1) * cs, y0 + (y + 1) * cs, p);
            p.setColor(0xFFFFFFFF); p.setTextSize(24);
            cv.drawText("Bloque " + blockNo, x0, y0 - 4 < 24 ? 24 : y0 - 4, p);
            cv.drawText("colisión " + t, x1, y0 - 4 < 24 ? 24 : y0 - 4, p);
        }
    }

    /** Las 256 baldosas, 16 por fila. */
    final class Grid extends View {
        final Paint p = new Paint();
        Grid(android.content.Context c) { super(c); }
        @Override protected void onDraw(Canvas cv) {
            cv.drawColor(0xFF101018);
            float cs = getWidth() / 16f;
            for (int t = 0; t < 256; t++) {
                float ox = (t % 16) * cs, oy = (t / 16) * cs, px = cs / 16f;
                p.setColor(0xFFDDDDDD);
                for (int x = 0; x < 16; x++) {
                    int v = heights[t * 16 + x];
                    if (v == 0) continue;
                    float top = v > 0 ? oy + (16 - v) * px : oy, bot = v > 0 ? oy + cs : oy + (-v) * px;
                    cv.drawRect(ox + x * px, top, ox + (x + 1) * px, bot, p);
                }
                if (t == sel) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3); p.setColor(0xFFFFD000); cv.drawRect(ox, oy, ox + cs, oy + cs, p); p.setStyle(Paint.Style.FILL); }
                else { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1); p.setColor(0x33FFFFFF); cv.drawRect(ox, oy, ox + cs, oy + cs, p); p.setStyle(Paint.Style.FILL); }
            }
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() == MotionEvent.ACTION_DOWN || e.getAction() == MotionEvent.ACTION_MOVE) {
                float cs = getWidth() / 16f;
                int x = (int) (e.getX() / cs), y = (int) (e.getY() / cs);
                if (x >= 0 && x < 16 && y >= 0 && y < 16) {
                    sel = y * 16 + x;
                    if (tapAssign && e.getAction() == MotionEvent.ACTION_DOWN) {
                        if (blockNo >= index.length) index = Arrays.copyOf(index, blockNo + 1);
                        index[blockNo] = (byte) sel;
                    }
                    refresh();
                }
            }
            return true;
        }
    }

    /** Editor grande de la baldosa elegida: tocá o arrastrá sobre una columna para fijar su altura. */
    final class Edit extends View {
        final Paint p = new Paint();
        Edit(android.content.Context c) { super(c); }
        @Override protected void onDraw(Canvas cv) {
            cv.drawColor(0xFF181820);
            float cs = getWidth() / 16f;
            boolean art = false;
            LevelRenderer rn = CollisionData.userArt != null ? CollisionData.userArt : CollisionData.art;
            if (showArt && rn != null && rn.lv.numBlocks() > 0) {
                int[] px = new int[256];
                rn.drawBlock(blockNo, px, 16, 0, 0, false, false);
                android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888);
                bm.setPixels(px, 0, 16, 0, 0, 16, 16);
                p.setFilterBitmap(false); p.setStyle(Paint.Style.FILL);
                cv.drawBitmap(bm, null, new android.graphics.RectF(0, 0, getWidth(), getWidth()), p);
                art = true;
            }
            for (int y = 0; y < 16; y++)
                for (int x = 0; x < 16; x++) {
                    boolean so = solid(heights, sel, x, y);
                    if (art && !so) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1); p.setColor(0x33FFFFFF); cv.drawRect(x * cs, y * cs, (x + 1) * cs, (y + 1) * cs, p); continue; }
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(so ? (art ? 0x99E04040 : 0xFFE0E0E0) : 0xFF303040);
                    cv.drawRect(x * cs + 1, y * cs + 1, (x + 1) * cs - 1, (y + 1) * cs - 1, p);
                }
            // línea del ángulo
            double ang = (angles[sel] & 255) * 2 * Math.PI / 256.0;
            float cx = getWidth() / 2f, cy = getWidth() / 2f, r = getWidth() * 0.35f;
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(4); p.setColor(0xFFFF4040);
            cv.drawLine((float) (cx - Math.cos(ang) * r), (float) (cy + Math.sin(ang) * r), (float) (cx + Math.cos(ang) * r), (float) (cy - Math.sin(ang) * r), p);
        }
        boolean first;
        @Override public boolean onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN && locked()) return true;
            if (sel < 2 && kc) return true;
            if (a == MotionEvent.ACTION_DOWN) { push(); first = true; }
            if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) {
                float cs = getWidth() / 16f;
                int x = (int) (e.getX() / cs), y = (int) (e.getY() / cs);
                if (x >= 0 && x < 16 && y >= 0 && y < 16) {
                    heights[sel * 16 + x] = (byte) (mode == 0 ? 16 - y : mode == 1 ? -(y + 1) : 0);
                    refresh();
                }
            }
            return true;
        }
    }
}
