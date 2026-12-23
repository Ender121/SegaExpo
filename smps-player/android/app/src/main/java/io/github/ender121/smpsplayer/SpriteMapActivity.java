package io.github.ender121.smpsplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.provider.OpenableColumns;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Mapeos de sprites (piezas), DPLC y animación: ver, editar piezas, reproducir secuencias y guardar el binario. */
public class SpriteMapActivity extends Activity {
    /** Arte y paleta que deja la pantalla de baldosas (4bpp, 32 bytes por baldosa; 4 líneas de 16 colores 0xRRGGBB). */
    static byte[] sharedTiles;
    static int[][] sharedPal;
    /** Arte editado (píxeles pintados sobre los mapeos); la pantalla de baldosas lo recoge al volver. */
    static byte[] sharedResult;

    private static final int REQ_ART = 61, REQ_MAP = 62, REQ_DPLC = 63, REQ_ANIM = 64, REQ_PAL = 65, REQ_SAVE = 66;
    private static final String[] FMT = {"Sonic 1 (5 bytes/pieza)", "Sonic 2 (8 bytes/pieza)", "Sonic 3&K / CD (6 bytes/pieza)"};

    static final class Piece {
        int x, y, w = 1, h = 1, tile, pal; boolean fx, fy, pr;
        Piece copy() { Piece p = new Piece(); p.x = x; p.y = y; p.w = w; p.h = h; p.tile = tile; p.pal = pal; p.fx = fx; p.fy = fy; p.pr = pr; return p; }
    }

    private byte[] art = new byte[0];
    private final int[][] pal = new int[4][16];
    private int mapFmt;
    private int firstTile;
    private final List<List<Piece>> frames = new ArrayList<List<Piece>>();
    private List<int[][]> dplc;           // por cuadro: pares {inicio, cantidad}
    private int cur, selPiece = -1;
    private boolean dirty;
    private List<int[]> anims = new ArrayList<int[]>();   // [velocidad, cuadros...]
    private boolean saveAsm;
    private boolean paintMode, artDirty;
    private int brush = 1;
    private final List<byte[]> undo = new ArrayList<byte[]>();
    private Button paintBtn;
    private final List<TextView> swatches = new ArrayList<TextView>();
    private int[] seq = new int[0];
    private int seqSpeed = 7;

    private TextView status;
    private Canvas2 canvas;
    private Button frameBtn, playBtn;
    private final Handler handler = new Handler();
    private boolean playing; private int playPos;
    private String mapName = "mapeos";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        float d = getResources().getDisplayMetrics().density;
        for (int l = 0; l < 4; l++) for (int i = 0; i < 16; i++) { int g = i * 17; pal[l][i] = (g << 16) | (g << 8) | g; }
        if (sharedTiles != null) art = sharedTiles.clone();
        if (sharedPal != null) for (int l = 0; l < 4; l++) System.arraycopy(sharedPal[l], 0, pal[l], 0, 16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding((int) (8 * d), (int) (8 * d), (int) (8 * d), (int) (8 * d));

        LinearLayout r1 = row();
        r1.addView(btn("Abrir arte", new View.OnClickListener() { public void onClick(View v) { pick(REQ_ART); } }), lp());
        r1.addView(btn("Cargar paleta", new View.OnClickListener() { public void onClick(View v) { pick(REQ_PAL); } }), lp());
        r1.addView(btn("Abrir mapeos", new View.OnClickListener() { public void onClick(View v) { pick(REQ_MAP); } }), lp());
        root.addView(r1);
        LinearLayout r2 = row();
        final Spinner sf = new Spinner(this);
        sf.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, FMT));
        sf.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) { mapFmt = pos; }
            public void onNothingSelected(android.widget.AdapterView<?> p) {}
        });
        r2.addView(sf, new LinearLayout.LayoutParams(0, -2, 2f));
        r2.addView(btn("Cargar DPLC", new View.OnClickListener() { public void onClick(View v) { pick(REQ_DPLC); } }), lp());
        r2.addView(btn("Baldosa 1ª…", new View.OnClickListener() { public void onClick(View v) { askFirst(); } }), lp());
        root.addView(r2);
        LinearLayout r3 = row();
        r3.addView(btn("◀", new View.OnClickListener() { public void onClick(View v) { go(cur - 1); } }), lp());
        frameBtn = btn("Cuadro —", new View.OnClickListener() { public void onClick(View v) { gotoDialog(); } });
        r3.addView(frameBtn, new LinearLayout.LayoutParams(0, -2, 2f));
        r3.addView(btn("▶", new View.OnClickListener() { public void onClick(View v) { go(cur + 1); } }), lp());
        r3.addView(btn("+ cuadro", new View.OnClickListener() { public void onClick(View v) { addFrame(); } }), lp());
        r3.addView(btn("− cuadro", new View.OnClickListener() { public void onClick(View v) { delFrame(); } }), lp());
        root.addView(r3);
        LinearLayout r4 = row();
        r4.addView(btn("+ pieza", new View.OnClickListener() { public void onClick(View v) { addPiece(); } }), lp());
        r4.addView(btn("Editar pieza", new View.OnClickListener() { public void onClick(View v) { editPiece(); } }), lp());
        r4.addView(btn("Duplicar", new View.OnClickListener() { public void onClick(View v) { dupPiece(); } }), lp());
        r4.addView(btn("− pieza", new View.OnClickListener() { public void onClick(View v) { delPiece(); } }), lp());
        root.addView(r4);
        LinearLayout rz = row();
        rz.addView(btn("Zoom −", new View.OnClickListener() { public void onClick(View v) { canvas.zoomAround(0.7f); } }), lp());
        rz.addView(btn("Zoom +", new View.OnClickListener() { public void onClick(View v) { canvas.zoomAround(1.4f); } }), lp());
        rz.addView(btn("Ajustar", new View.OnClickListener() { public void onClick(View v) { canvas.fit(); } }), lp());
        root.addView(rz);
        LinearLayout rp = row();
        paintBtn = btn("Pintar: no", new View.OnClickListener() { public void onClick(View v) { paintMode = !paintMode; paintBtn.setText(paintMode ? "Pintar: sí" : "Pintar: no"); canvas.invalidate(); } });
        rp.addView(paintBtn, lp());
        rp.addView(btn("Deshacer", new View.OnClickListener() { public void onClick(View v) { undoPaint(); } }), lp());
        root.addView(rp);
        LinearLayout rs = row();
        for (int i = 0; i < 16; i++) {
            final int ci = i;
            TextView sw = new TextView(this); sw.setGravity(android.view.Gravity.CENTER); sw.setTextSize(9); sw.setText(Integer.toHexString(i).toUpperCase());
            sw.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { brush = ci; updateSwatches(); } });
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(0, (int) (30 * d), 1f); sl.setMargins(1, 1, 1, 1);
            rs.addView(sw, sl); swatches.add(sw);
        }
        root.addView(rs);
        updateSwatches();
        LinearLayout r5 = row();
        playBtn = btn("▶ Animar", new View.OnClickListener() { public void onClick(View v) { togglePlay(); } });
        r5.addView(playBtn, lp());
        r5.addView(btn("Secuencia…", new View.OnClickListener() { public void onClick(View v) { seqDialog(); } }), lp());
        r5.addView(btn("Cargar animaciones", new View.OnClickListener() { public void onClick(View v) { pick(REQ_ANIM); } }), lp());
        r5.addView(btn("Guardar mapeos", new View.OnClickListener() { public void onClick(View v) { save(); } }), lp());
        root.addView(r5);
        status = new TextView(this);
        status.setText("Abrí el arte (o venite desde «Baldosas») y un archivo de mapeos. Tocá y arrastrá una pieza para moverla.");
        root.addView(status);
        canvas = new Canvas2(this);
        root.addView(canvas, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
        refresh();
    }

    @Override protected void onPause() { if (artDirty) sharedResult = art.clone(); super.onPause(); }

    private int paintLine() {
        List<Piece> l = pcs();
        return l != null && selPiece >= 0 && selPiece < l.size() ? l.get(selPiece).pal & 3 : 0;
    }

    private void updateSwatches() {
        int line = paintLine();
        for (int i = 0; i < swatches.size(); i++) {
            int c = pal[line][i] | 0xFF000000;
            TextView t = swatches.get(i);
            t.setBackgroundColor(c);
            int lum = (((c >> 16) & 255) * 3 + ((c >> 8) & 255) * 6 + (c & 255)) / 10;
            t.setTextColor(lum > 128 ? 0xFF000000 : 0xFFFFFFFF);
            t.setText((i == brush ? "●" : "") + Integer.toHexString(i).toUpperCase());
        }
    }

    private void undoPaint() {
        if (undo.isEmpty()) { toast("No hay nada que deshacer"); return; }
        art = undo.remove(undo.size() - 1); artDirty = true; refresh();
    }

    /** Pinta el píxel del sprite en (lx, ly) (coordenadas relativas al origen) con el color elegido; true si cambió algo. */
    private boolean paintAt(float lx, float ly) {
        List<Piece> ps = pcs(); if (ps == null) return false;
        int ix = (int) Math.floor(lx), iy = (int) Math.floor(ly);
        for (int i = 0; i < ps.size(); i++) {                    // la primera pieza queda por encima
            Piece p = ps.get(i);
            int rx = ix - p.x, ry = iy - p.y;
            if (rx < 0 || ry < 0 || rx >= p.w * 8 || ry >= p.h * 8) continue;
            int cx = rx / 8, cy = ry / 8, px = rx % 8, py = ry % 8;
            if (p.fx) { cx = p.w - 1 - cx; px = 7 - px; }
            if (p.fy) { cy = p.h - 1 - cy; py = 7 - py; }
            int v = (p.tile - (dplc != null ? 0 : firstTile)) + cx * p.h + cy;       // baldosa en la VRAM virtual
            int t = v;
            if (dplc != null) {                                    // de la VRAM virtual al arte, según el DPLC
                t = -1; int pos = 0;
                for (int[] e : dplc.get(cur)) { if (v >= pos && v < pos + e[1]) { t = e[0] + (v - pos); break; } pos += e[1]; }
            }
            if (t < 0 || (t + 1) * 32 > art.length) return false;
            int o = t * 32 + py * 4 + px / 2;
            int old = art[o] & 255;
            int nv = (px & 1) == 0 ? (old & 0x0F) | (brush << 4) : (old & 0xF0) | brush;
            if (nv == old) return true;
            art[o] = (byte) nv; artDirty = true;
            return true;
        }
        return false;
    }

    @Override protected void onDestroy() { playing = false; handler.removeCallbacksAndMessages(null); super.onDestroy(); }

    private LinearLayout row() {
        return new LinearLayout(this);
    }
    private LinearLayout.LayoutParams lp() { return new LinearLayout.LayoutParams(0, -2, 1f); }
    private Button btn(String t, View.OnClickListener l) {
        Button b = new Button(this); b.setText(t); b.setAllCaps(false); b.setTextSize(12); b.setMinWidth(0); b.setMinimumWidth(0);
        b.setPadding(4, 0, 4, 0); b.setOnClickListener(l); return b;
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    // ---------- archivos ----------
    private void pick(int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("*/*");
        startActivityForResult(i, req);
    }

    private byte[] readAll(Uri u) throws Exception {
        InputStream in = getContentResolver().openInputStream(u);
        if (in == null) throw new Exception("no se pudo abrir el archivo");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try { byte[] buf = new byte[65536]; int n; while ((n = in.read(buf)) > 0) bo.write(buf, 0, n); } finally { in.close(); }
        return bo.toByteArray();
    }

    private String displayName(Uri u) {
        Cursor c = getContentResolver().query(u, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null);
        try { if (c != null && c.moveToFirst()) return c.getString(0); } finally { if (c != null) c.close(); }
        return "archivo";
    }

    @Override protected void onActivityResult(int req, int res, Intent d0) {
        if (res != RESULT_OK || d0 == null || d0.getData() == null) return;
        Uri u = d0.getData();
        try {
            if (req == REQ_ART) {
                byte[] f = readAll(u);
                art = GfxCodec.open(f, displayName(u), -1).data;
                toast("Arte: " + art.length / 32 + " baldosas");
            } else if (req == REQ_PAL) {
                byte[] f = readAll(u);
                int lines = Math.max(1, Math.min(4, f.length / 32));
                for (int l = 0; l < lines; l++) for (int i = 0; i < 16; i++) {
                    int o = l * 32 + i * 2; int w = ((f[o] & 255) << 8) | (f[o + 1] & 255);
                    pal[l][i] = (cv((w >> 1) & 7) << 16) | (cv((w >> 5) & 7) << 8) | cv((w >> 9) & 7);
                }
                if (lines == 1) for (int l = 1; l < 4; l++) System.arraycopy(pal[0], 0, pal[l], 0, 16);
            } else if (req == REQ_MAP) {
                byte[] f = readAll(u);
                mapName = displayName(u);
                if (AsmSprites.looksAsm(f, mapName)) { asmMaps(new String(f, "ISO-8859-1")); return; }
                if (!parseMap(f)) throw new Exception("no parece un archivo de mapeos de ese formato");
                cur = 0; selPiece = -1; dirty = false;
                toast(frames.size() + " cuadros");
            } else if (req == REQ_DPLC) {
                byte[] fd = readAll(u);
                if (AsmSprites.looksAsm(fd, displayName(u))) {
                    List<int[][]> dd = AsmSprites.parseDplc(new String(fd, "ISO-8859-1"));
                    if (dd == null || dd.isEmpty()) throw new Exception("no encontré una tabla DPLC en ese .asm");
                    dplc = dd;
                } else if (!parseDplc(fd)) throw new Exception("DPLC no válido");
                toast("DPLC cargado (" + dplc.size() + " cuadros)");
            } else if (req == REQ_ANIM) {
                byte[] f = readAll(u);
                if (AsmSprites.looksAsm(f, displayName(u))) {
                    List<int[]> an = AsmSprites.parseAnims(new String(f, "ISO-8859-1"));
                    if (an == null || an.isEmpty()) throw new Exception("no encontré una tabla de animaciones en ese .asm");
                    anims = an;
                } else if (!parseAnims(f)) throw new Exception("archivo de animaciones no válido");
                animPicker();
            } else if (req == REQ_SAVE) {
                byte[] out = saveAsm ? AsmSprites.buildMapsAsm(frames, "Map_" + mapName.replaceFirst("\\.[^.]*$", "").replaceAll("[^A-Za-z0-9_]", "_")).getBytes("ISO-8859-1") : buildMap();
                OutputStream os = getContentResolver().openOutputStream(u, "wt");
                if (os == null) throw new Exception("no se pudo escribir");
                try { os.write(out); } finally { os.close(); }
                dirty = false;
                toast("Guardado (" + out.length + " bytes)");
            }
        } catch (Exception e) { toast("Error: " + e.getMessage()); }
        refresh();
    }

    private void asmMaps(final String text) {
        final List<String> names = AsmSprites.tableNames(text);
        if (names.isEmpty()) { toast("No encontré una tabla de mapeos (mappingsTable) en ese .asm"); return; }
        if (names.size() == 1) { applyAsmMaps(text, 0); return; }
        new AlertDialog.Builder(this).setTitle("Elegir tabla de mapeos").setItems(names.toArray(new String[0]), new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) { applyAsmMaps(text, w); } }).show();
    }

    private void applyAsmMaps(String text, int idx) {
        List<List<Piece>> m = AsmSprites.parseMaps(text, idx);
        if (m == null || m.isEmpty()) { toast("No pude leer los mapeos de ese .asm"); return; }
        frames.clear(); frames.addAll(m);
        cur = 0; selPiece = -1; dirty = false; dplc = null;
        toast(frames.size() + " cuadros (ASM). Las baldosas se cuentan desde la primera del arte: ajustá «Baldosa 1ª…» si hace falta.");
        refresh();
    }

    private static int cv(int c) { return new int[] {0, 52, 87, 116, 144, 172, 206, 255}[c & 7]; }

    private void askFirst() {
        final EditText e = new EditText(this); e.setText(Integer.toHexString(firstTile).toUpperCase());
        new AlertDialog.Builder(this).setTitle("Primera baldosa del arte en VRAM (hex)")
            .setMessage("Las piezas usan el número de baldosa de VRAM; se resta este valor para buscarlo en el arte (sin DPLC).").setView(e)
            .setPositiveButton("Aceptar", new DialogInterface.OnClickListener() { public void onClick(DialogInterface dd, int w) {
                try { firstTile = Integer.parseInt(e.getText().toString().trim(), 16); refresh(); } catch (NumberFormatException x) { toast("Número no válido"); }
            } }).setNegativeButton("Cancelar", null).show();
    }

    // ---------- formatos ----------
    private static int u16(byte[] r, int o) { return o >= 0 && o + 1 < r.length ? ((r[o] & 255) << 8) | (r[o + 1] & 255) : 0; }

    private boolean parseMap(byte[] f) {
        if (f.length < 2) return false;
        int n = u16(f, 0) / 2;
        if (n <= 0 || n > 1024 || n * 2 > f.length) return false;
        int sz = mapFmt == 0 ? 5 : mapFmt == 1 ? 8 : 6;
        List<List<Piece>> out = new ArrayList<List<Piece>>();
        for (int i = 0; i < n; i++) {
            int o = u16(f, i * 2), cnt, pos;
            if (o >= f.length) return false;
            if (mapFmt == 0) { cnt = f[o] & 255; pos = o + 1; } else { cnt = u16(f, o); pos = o + 2; }
            if (cnt > 255 || pos + cnt * sz > f.length) return false;
            List<Piece> ps = new ArrayList<Piece>();
            for (int k = 0; k < cnt; k++) {
                int q = pos + k * sz; Piece p = new Piece();
                p.y = f[q]; int size = f[q + 1] & 255; p.w = ((size >> 2) & 3) + 1; p.h = (size & 3) + 1;
                int tw = u16(f, q + 2); p.tile = tw & 0x7FF; p.fx = (tw & 0x800) != 0; p.fy = (tw & 0x1000) != 0; p.pal = (tw >> 13) & 3; p.pr = (tw & 0x8000) != 0;
                p.x = mapFmt == 0 ? f[q + 4] : (short) u16(f, mapFmt == 1 ? q + 6 : q + 4);
                ps.add(p);
            }
            out.add(ps);
        }
        frames.clear(); frames.addAll(out);
        return true;
    }

    private byte[] buildMap() {
        int n = frames.size();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        int[] off = new int[n]; int pos = n * 2;
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (int i = 0; i < n; i++) {
            off[i] = pos + body.size();
            List<Piece> ps = frames.get(i);
            if (mapFmt == 0) body.write(ps.size()); else { body.write(ps.size() >> 8); body.write(ps.size()); }
            for (Piece p : ps) {
                int tw = (p.tile & 0x7FF) | (p.fx ? 0x800 : 0) | (p.fy ? 0x1000 : 0) | ((p.pal & 3) << 13) | (p.pr ? 0x8000 : 0);
                body.write(p.y); body.write(((p.w - 1) << 2) | (p.h - 1)); body.write(tw >> 8); body.write(tw);
                if (mapFmt == 0) body.write(p.x);
                else {
                    if (mapFmt == 1) { int t2 = (tw & 0xF800) | ((tw & 0x7FF) >> 1); body.write(t2 >> 8); body.write(t2); }
                    body.write(p.x >> 8); body.write(p.x);
                }
            }
        }
        for (int i = 0; i < n; i++) { bo.write(off[i] >> 8); bo.write(off[i]); }
        byte[] bb = body.toByteArray(); bo.write(bb, 0, bb.length);
        return bo.toByteArray();
    }

    private boolean parseDplc(byte[] f) {
        if (f.length < 2) return false;
        int n = u16(f, 0) / 2;
        if (n <= 0 || n > 1024 || n * 2 > f.length) return false;
        List<int[][]> out = new ArrayList<int[][]>();
        for (int i = 0; i < n; i++) {
            int o = u16(f, i * 2), cnt, pos, step = 2;
            if (o >= f.length) return false;
            if (mapFmt == 0) { cnt = f[o] & 255; pos = o + 1; } else { cnt = u16(f, o); pos = o + 2; }
            if (cnt > 64 || pos + cnt * step > f.length) return false;
            int[][] e = new int[cnt][];
            for (int k = 0; k < cnt; k++) { int w = u16(f, pos + k * 2); e[k] = new int[] {w & 0xFFF, ((w >> 12) & 15) + 1}; }
            out.add(e);
        }
        dplc = out;
        return true;
    }

    private boolean parseAnims(byte[] f) {
        if (f.length < 2) return false;
        int n = u16(f, 0) / 2;
        if (n <= 0 || n > 256 || n * 2 > f.length) return false;
        List<int[]> out = new ArrayList<int[]>();
        for (int i = 0; i < n; i++) {
            int o = u16(f, i * 2);
            if (o >= f.length) return false;
            List<Integer> l = new ArrayList<Integer>();
            l.add(f[o] & 255);
            for (int q = o + 1; q < f.length && (f[q] & 255) < 0xFA && l.size() < 200; q++) l.add(f[q] & 255);
            int[] a = new int[l.size()]; for (int k = 0; k < a.length; k++) a[k] = l.get(k);
            out.add(a);
        }
        anims = out;
        return true;
    }

    // ---------- dibujo ----------
    /** Memoria de vídeo virtual para un cuadro (con DPLC se arma con sus entradas, si no es el arte tal cual). */
    private byte[] vramFor(int frame) {
        if (dplc == null || frame >= dplc.size()) return null;
        int[][] e = dplc.get(frame);
        int total = 0; for (int[] x : e) total += x[1];
        byte[] v = new byte[total * 32]; int pos = 0;
        for (int[] x : e) {
            for (int k = 0; k < x[1]; k++) {
                int s = (x[0] + k) * 32;
                if (s + 32 <= art.length) System.arraycopy(art, s, v, (pos + k) * 32, 32);
            }
            pos += x[1];
        }
        return v;
    }

    private int bx0, by0;
    private Bitmap renderFrame(int fr) {
        if (fr < 0 || fr >= frames.size()) return null;
        List<Piece> ps = frames.get(fr);
        byte[] src = dplc != null ? vramFor(fr) : art; int base = dplc != null ? 0 : firstTile;
        if (src == null) src = new byte[0];
        int S = 256, c = S / 2;
        int[] px = new int[S * S];
        for (int i = ps.size() - 1; i >= 0; i--) {
            Piece p = ps.get(i);
            for (int cx = 0; cx < p.w; cx++) for (int cy = 0; cy < p.h; cy++) {
                int t = (p.tile - base) + cx * p.h + cy;
                int dx = c + p.x + (p.fx ? p.w - 1 - cx : cx) * 8, dy = c + p.y + (p.fy ? p.h - 1 - cy : cy) * 8;
                if (t < 0 || (t + 1) * 32 > src.length) {
                    for (int yy = 0; yy < 8; yy++) for (int xx = 0; xx < 8; xx++) put(px, S, dx + xx, dy + yy, ((xx ^ yy) & 1) == 0 ? 0xFFFF00FF : 0xFF400040);
                    continue;
                }
                for (int yy = 0; yy < 8; yy++) for (int xx = 0; xx < 8; xx++) {
                    int sx = p.fx ? 7 - xx : xx, sy = p.fy ? 7 - yy : yy;
                    int bb = src[t * 32 + sy * 4 + sx / 2] & 255, ci = (sx & 1) == 0 ? bb >> 4 : bb & 15;
                    if (ci != 0) put(px, S, dx + xx, dy + yy, pal[p.pal & 3][ci] | 0xFF000000);
                }
            }
        }
        return Bitmap.createBitmap(px, S, S, Bitmap.Config.ARGB_8888);
    }

    private static void put(int[] px, int S, int x, int y, int c) { if (x >= 0 && y >= 0 && x < S && y < S) px[y * S + x] = c; }

    private int shown = -1;
    private void go(int f) {
        if (frames.isEmpty()) return;
        cur = (f + frames.size()) % frames.size(); selPiece = -1; shown = -1; refresh();
    }

    private void refresh() {
        frameBtn.setText(frames.isEmpty() ? "Cuadro —" : "Cuadro " + shown() + "/" + (frames.size() - 1));
        updateSwatches();
        canvas.bmp = renderFrame(shown());
        canvas.invalidate();
        if (!frames.isEmpty() && !playing) status.setText(frames.get(cur).size() + " piezas" + (dplc != null ? " · con DPLC" : "") + (dirty ? " · sin guardar" : "") + " · arte " + art.length / 32 + " baldosas");
    }
    private int shown() { return playing && shown >= 0 ? shown : cur; }

    // ---------- piezas ----------
    private List<Piece> pcs() { return frames.isEmpty() ? null : frames.get(cur); }

    private void addFrame() {
        frames.add(cur + 1 > frames.size() ? frames.size() : cur + 1, new ArrayList<Piece>());
        if (dplc != null) dplc = null;
        cur = Math.min(cur + 1, frames.size() - 1); dirty = true; refresh();
    }

    private void delFrame() {
        if (frames.size() <= 1) return;
        new AlertDialog.Builder(this).setTitle("¿Quitar el cuadro " + cur + "?").setPositiveButton("Quitar", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
            frames.remove(cur); if (cur >= frames.size()) cur = frames.size() - 1; selPiece = -1; dplc = null; dirty = true; refresh();
        } }).setNegativeButton("Cancelar", null).show();
    }

    private void addPiece() {
        if (frames.isEmpty()) { frames.add(new ArrayList<Piece>()); cur = 0; }
        Piece p = new Piece(); p.x = -8; p.y = -8; p.tile = firstTile;
        pcs().add(p); selPiece = pcs().size() - 1; dirty = true; refresh(); editPiece();
    }

    private void dupPiece() {
        List<Piece> l = pcs(); if (l == null || selPiece < 0) { toast("Tocá una pieza primero"); return; }
        Piece p = l.get(selPiece).copy(); p.x += 8; l.add(p); selPiece = l.size() - 1; dirty = true; refresh();
    }

    private void delPiece() {
        List<Piece> l = pcs(); if (l == null || selPiece < 0) { toast("Tocá una pieza primero"); return; }
        l.remove(selPiece); selPiece = -1; dirty = true; refresh();
    }

    private void editPiece() {
        final List<Piece> l = pcs(); if (l == null || selPiece < 0 || selPiece >= l.size()) { toast("Tocá una pieza primero"); return; }
        final Piece p = l.get(selPiece);
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(24, 8, 24, 8);
        final EditText ex = fld(box, "X", String.valueOf(p.x)), ey = fld(box, "Y", String.valueOf(p.y));
        final EditText ew = fld(box, "Ancho en baldosas (1-4)", String.valueOf(p.w)), eh = fld(box, "Alto en baldosas (1-4)", String.valueOf(p.h));
        final EditText et = fld(box, "Baldosa (hex)", Integer.toHexString(p.tile).toUpperCase()), ep = fld(box, "Paleta (0-3)", String.valueOf(p.pal));
        final CheckBox fx = new CheckBox(this), fy = new CheckBox(this), pr = new CheckBox(this);
        fx.setText("Flip horizontal"); fy.setText("Flip vertical"); pr.setText("Prioridad alta");
        fx.setChecked(p.fx); fy.setChecked(p.fy); pr.setChecked(p.pr);
        box.addView(fx); box.addView(fy); box.addView(pr);
        ScrollView sv = new ScrollView(this); sv.addView(box);
        new AlertDialog.Builder(this).setTitle("Pieza " + selPiece).setView(sv).setPositiveButton("Aplicar", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
            try {
                p.x = Integer.parseInt(ex.getText().toString().trim()); p.y = Integer.parseInt(ey.getText().toString().trim());
                p.w = Math.max(1, Math.min(4, Integer.parseInt(ew.getText().toString().trim()))); p.h = Math.max(1, Math.min(4, Integer.parseInt(eh.getText().toString().trim())));
                p.tile = Integer.parseInt(et.getText().toString().trim(), 16) & 0x7FF; p.pal = Integer.parseInt(ep.getText().toString().trim()) & 3;
                p.fx = fx.isChecked(); p.fy = fy.isChecked(); p.pr = pr.isChecked();
                dirty = true; refresh();
            } catch (NumberFormatException e) { toast("Hay un número mal escrito"); }
        } }).setNegativeButton("Cancelar", null).show();
    }

    private EditText fld(LinearLayout box, String label, String v) {
        TextView t = new TextView(this); t.setText(label); box.addView(t);
        EditText e = new EditText(this); e.setSingleLine(true); e.setText(v); box.addView(e); return e;
    }

    private void gotoDialog() {
        if (frames.isEmpty()) return;
        String[] it = new String[frames.size()];
        for (int i = 0; i < it.length; i++) it[i] = "Cuadro " + i + " (" + frames.get(i).size() + " piezas)";
        new AlertDialog.Builder(this).setTitle("Ir al cuadro").setItems(it, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { go(w); } }).show();
    }

    private void save() {
        if (frames.isEmpty()) { toast("No hay mapeos"); return; }
        if (dplc != null && dirty) toast("Ojo: el DPLC no se modifica; si cambiaste baldosas ajustalo aparte");
        new AlertDialog.Builder(this).setTitle("Guardar mapeos como").setItems(new String[] {"Binario (.bin)", "ASM (.asm, macros de Sonic 1)"}, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
            saveAsm = w == 1;
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("application/octet-stream");
            i.putExtra(Intent.EXTRA_TITLE, mapName.replaceFirst("\\.[^.]*$", "") + (saveAsm ? ".asm" : ".bin"));
            startActivityForResult(i, REQ_SAVE);
        } }).show();
    }

    // ---------- animación ----------
    private void animPicker() {
        String[] it = new String[anims.size()];
        for (int i = 0; i < it.length; i++) { int[] a = anims.get(i); it[i] = "Animación " + i + " (vel. " + a[0] + ", " + (a.length - 1) + " cuadros)"; }
        new AlertDialog.Builder(this).setTitle("Elegir animación").setItems(it, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
            int[] a = anims.get(w); seqSpeed = a[0]; seq = Arrays.copyOfRange(a, 1, a.length); startPlay();
        } }).show();
    }

    private void seqDialog() {
        final EditText e = new EditText(this);
        StringBuilder sb = new StringBuilder(); for (int i = 0; i < seq.length; i++) sb.append(i > 0 ? "," : "").append(seq[i]);
        e.setText(sb.length() == 0 ? "0,1,2,3" : sb.toString());
        final EditText sp = new EditText(this); sp.setText(String.valueOf(seqSpeed));
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(24, 8, 24, 8);
        TextView t = new TextView(this); t.setText("Cuadros separados por comas"); box.addView(t); box.addView(e);
        TextView t2 = new TextView(this); t2.setText("Velocidad (ticks de 1/60 s − 1 por cuadro, como en el juego)"); box.addView(t2); box.addView(sp);
        new AlertDialog.Builder(this).setTitle("Secuencia de animación").setView(box).setPositiveButton("Reproducir", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
            try {
                String[] p = e.getText().toString().trim().split("[,\\s]+"); int[] s = new int[p.length];
                for (int i = 0; i < p.length; i++) s[i] = Integer.parseInt(p[i]);
                seq = s; seqSpeed = Math.max(0, Integer.parseInt(sp.getText().toString().trim())); startPlay();
            } catch (NumberFormatException x) { toast("Secuencia no válida"); }
        } }).setNegativeButton("Cancelar", null).show();
    }

    private void togglePlay() {
        if (playing) { playing = false; handler.removeCallbacksAndMessages(null); playBtn.setText("▶ Animar"); shown = -1; canvas.flipX = canvas.flipY = false; refresh(); }
        else if (seq.length == 0) seqDialog(); else startPlay();
    }

    private void startPlay() {
        if (frames.isEmpty() || seq.length == 0) return;
        playing = true; playPos = 0; playBtn.setText("■ Parar");
        handler.removeCallbacksAndMessages(null);
        handler.post(new Runnable() { public void run() {
            if (!playing) return;
            int f0 = seq[playPos % seq.length]; playPos++;
            int f = f0 & 0xFF; canvas.flipX = (f0 & AsmSprites.XFLIP) != 0; canvas.flipY = (f0 & AsmSprites.YFLIP) != 0;
            if (f >= 0 && f < frames.size()) { shown = f; canvas.bmp = renderFrame(f); canvas.invalidate(); status.setText("Animando: cuadro " + f + " (vel. " + seqSpeed + ")"); }
            handler.postDelayed(this, Math.max(16, (seqSpeed + 1) * 1000L / 60));
        } });
    }

    // ---------- vista ----------
    final class Canvas2 extends View {
        Bitmap bmp; boolean flipX, flipY;
        private final Paint p = new Paint();
        private final Rect dst = new Rect();
        float zoom = 1, panX, panY;
        private float lastX, lastY; private boolean dragging, scaling;
        private final android.view.ScaleGestureDetector sg;
        private float pl0x, pl0y;

        Canvas2(android.content.Context c) {
            super(c);
            sg = new android.view.ScaleGestureDetector(c, new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(android.view.ScaleGestureDetector d) {
                    float old = base() * zoom;
                    float nz = Math.max(0.5f, Math.min(24f, zoom * d.getScaleFactor()));
                    float ns = base() * nz;
                    // mantener fijo el punto bajo los dedos
                    float fx = d.getFocusX(), fy = d.getFocusY();
                    float cx = (getWidth() - 256 * old) / 2 + panX, cy = (getHeight() - 256 * old) / 2 + panY;
                    float ux = (fx - cx) / old, uy = (fy - cy) / old;
                    zoom = nz;
                    panX = fx - ux * ns - (getWidth() - 256 * ns) / 2; panY = fy - uy * ns - (getHeight() - 256 * ns) / 2;
                    invalidate();
                    return true;
                }
            });
        }

        float base() { return Math.max(0.1f, Math.min(getWidth(), getHeight()) / 256f); }

        void setZoom(float z) { zoom = Math.max(0.5f, Math.min(24f, z)); invalidate(); }
        void fit() { zoom = 1; panX = panY = 0; invalidate(); }

        /** Centra el zoom en el origen del sprite (la cruz verde). */
        void zoomAround(float f) {
            float old = base() * zoom; zoom = Math.max(0.5f, Math.min(24f, zoom * f)); float ns = base() * zoom;
            // el centro de la vista queda quieto
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float ox = (getWidth() - 256 * old) / 2 + panX, oy = (getHeight() - 256 * old) / 2 + panY;
            float ux = (cx - ox) / old, uy = (cy - oy) / old;
            panX = cx - ux * ns - (getWidth() - 256 * ns) / 2; panY = cy - uy * ns - (getHeight() - 256 * ns) / 2;
            invalidate();
        }

        @Override protected void onDraw(Canvas cv) {
            cv.drawColor(0xFF1E1E1E);
            float s = base() * zoom;
            float ox = (getWidth() - 256 * s) / 2 + panX, oy = (getHeight() - 256 * s) / 2 + panY;
            p.setStyle(Paint.Style.FILL); p.setColor(0xFF2A2A2A);
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) if (((x + y) & 1) == 0) cv.drawRect(ox + x * 16 * s, oy + y * 16 * s, ox + (x + 1) * 16 * s, oy + (y + 1) * 16 * s, p);
            if (bmp != null) {
                p.setFilterBitmap(false); dst.set((int) ox, (int) oy, (int) (ox + 256 * s), (int) (oy + 256 * s));
                cv.save(); cv.scale(flipX ? -1 : 1, flipY ? -1 : 1, ox + 128 * s, oy + 128 * s); cv.drawBitmap(bmp, null, dst, p); cv.restore();
            }
            if (s >= 5) {            // cuadrícula de baldosas (8×8) y, muy de cerca, de píxeles
                p.setStrokeWidth(1);
                if (s >= 14) { p.setColor(0x22FFFFFF); for (int i = 0; i <= 256; i++) { if (i % 8 == 0) continue; cv.drawLine(ox + i * s, oy, ox + i * s, oy + 256 * s, p); cv.drawLine(ox, oy + i * s, ox + 256 * s, oy + i * s, p); } }
                p.setColor(0x44FFFFFF);
                for (int i = 0; i <= 256; i += 8) { cv.drawLine(ox + i * s, oy, ox + i * s, oy + 256 * s, p); cv.drawLine(ox, oy + i * s, ox + 256 * s, oy + i * s, p); }
            }
            p.setColor(0x9900FF40); p.setStrokeWidth(2);
            cv.drawLine(ox, oy + 128 * s, ox + 256 * s, oy + 128 * s, p); cv.drawLine(ox + 128 * s, oy, ox + 128 * s, oy + 256 * s, p);
            List<Piece> l = pcs();
            if (l != null && paintMode && !playing) {            // los mapeos encima: contorno de cada pieza
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2);
                for (int i = 0; i < l.size(); i++) {
                    Piece q = l.get(i);
                    p.setColor(i == selPiece ? 0xFFFFEB3B : 0xAA00E5FF);
                    cv.drawRect(ox + (128 + q.x) * s, oy + (128 + q.y) * s, ox + (128 + q.x + q.w * 8) * s, oy + (128 + q.y + q.h * 8) * s, p);
                }
                p.setStyle(Paint.Style.FILL);
            }
            if (l != null && !playing && !paintMode && selPiece >= 0 && selPiece < l.size()) {
                Piece q = l.get(selPiece);
                p.setStyle(Paint.Style.STROKE); p.setColor(0xFFFFEB3B); p.setStrokeWidth(3);
                cv.drawRect(ox + (128 + q.x) * s, oy + (128 + q.y) * s, ox + (128 + q.x + q.w * 8) * s, oy + (128 + q.y + q.h * 8) * s, p);
                p.setStyle(Paint.Style.FILL);
            }
            p.setColor(0xCCFFFFFF); p.setTextSize(24);
            cv.drawText(String.format("×%.1f", zoom), 12, 28, p);
        }

        private float lastPx = Float.NaN, lastPy;

        /** Pinta una línea entre el punto anterior y el actual para no dejar huecos al arrastrar. */
        private void paintLine2(float x, float y) {
            float x0 = Float.isNaN(lastPx) ? x : lastPx, y0 = Float.isNaN(lastPx) ? y : lastPy;
            int n = (int) Math.max(1, Math.ceil(Math.max(Math.abs(x - x0), Math.abs(y - y0))));
            boolean any = false;
            for (int i = 0; i <= n; i++) any |= paintAt(x0 + (x - x0) * i / n, y0 + (y - y0) * i / n);
            lastPx = x; lastPy = y;
            if (any) { bmp = renderFrame(cur); invalidate(); }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            sg.onTouchEvent(e);
            int a = e.getActionMasked();
            if (e.getPointerCount() > 1 || sg.isInProgress()) {
                // dos dedos: pellizco para el zoom y arrastre para mover la vista
                float mx = (e.getX(0) + e.getX(1 < e.getPointerCount() ? 1 : 0)) / 2, my = (e.getY(0) + e.getY(1 < e.getPointerCount() ? 1 : 0)) / 2;
                if (!scaling) { scaling = true; dragging = false; pl0x = mx; pl0y = my; }
                else if (a == MotionEvent.ACTION_MOVE) { panX += mx - pl0x; panY += my - pl0y; pl0x = mx; pl0y = my; invalidate(); }
                return true;
            }
            if (scaling) { if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) scaling = false; if (a == MotionEvent.ACTION_UP) return true; lastX = e.getX(); lastY = e.getY(); scaling = false; return true; }
            float s = base() * zoom, ox = (getWidth() - 256 * s) / 2 + panX, oy = (getHeight() - 256 * s) / 2 + panY;
            float lx = (e.getX() - ox) / s - 128, ly = (e.getY() - oy) / s - 128;
            List<Piece> l = pcs();
            if (playing || l == null) {                     // sin edición: un dedo mueve la vista
                if (a == MotionEvent.ACTION_DOWN) { lastX = e.getX(); lastY = e.getY(); }
                else if (a == MotionEvent.ACTION_MOVE) { panX += e.getX() - lastX; panY += e.getY() - lastY; lastX = e.getX(); lastY = e.getY(); invalidate(); }
                return true;
            }
            if (paintMode) {
                if (a == MotionEvent.ACTION_DOWN) {
                    undo.add(art.clone()); if (undo.size() > 40) undo.remove(0);
                    lastPx = Float.NaN;
                }
                if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) {
                    paintLine2(lx, ly);
                } else if (a == MotionEvent.ACTION_UP) { refresh(); }
                return true;
            }
            switch (a) {
                case MotionEvent.ACTION_DOWN:
                    int hit = -1;
                    for (int i = 0; i < l.size(); i++) { Piece q = l.get(i); if (lx >= q.x && lx < q.x + q.w * 8 && ly >= q.y && ly < q.y + q.h * 8) { hit = i; break; } }
                    selPiece = hit; dragging = hit >= 0; lastX = lx; lastY = ly; updateSwatches();
                    if (hit < 0) { pl0x = e.getX(); pl0y = e.getY(); }
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (dragging && selPiece >= 0) {
                        int dx = Math.round(lx - lastX), dy = Math.round(ly - lastY);
                        if (dx != 0 || dy != 0) { Piece q = l.get(selPiece); q.x += dx; q.y += dy; lastX += dx; lastY += dy; dirty = true; bmp = renderFrame(cur); invalidate(); }
                    } else if (!dragging) {                     // un dedo sobre el vacío mueve la vista
                        panX += e.getX() - pl0x; panY += e.getY() - pl0y; pl0x = e.getX(); pl0y = e.getY(); invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP: dragging = false; refresh(); return true;
            }
            return true;
        }
    }
}
