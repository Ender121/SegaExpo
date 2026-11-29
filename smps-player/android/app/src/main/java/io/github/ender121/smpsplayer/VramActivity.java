package io.github.ender121.smpsplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.OutputStream;

/**
 * Visor de VRAM y editor de sprites: toca un sprite o una baldosa para editar sus píxeles. Las ediciones se mantienen
 * toda la sesión (se reescriben en la VRAM tras cada cuadro) y «Guardar ROM modificada» las vuelca en la ROM.
 */
public class VramActivity extends Activity {
    private static final int REQ_SAVE = 1;
    private final int[] sprPix = new int[320 * 256], sprInfo = new int[80 * 6], tilePix = new int[512 * 256];
    private ImageView spr, tiles;
    private TextView info;
    private int pal, nSprites;
    private float zoom = 1f;
    private LinearLayout zbox;
    private SpriteSession.Result pending;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(16, 8, 16, 8);

        LinearLayout bar = new LinearLayout(this);
        Button refresh = new Button(this);
        refresh.setText("Actualizar");
        refresh.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { refresh(); } });
        final Button palBtn = new Button(this);
        palBtn.setText("Paleta 0");
        palBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pal = (pal + 1) & 3; palBtn.setText("Paleta " + pal); refresh(); }
        });
        bar.addView(refresh, new LinearLayout.LayoutParams(0, -2, 1f));
        bar.addView(palBtn, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(bar);
        Button save = new Button(this);
        save.setText("Guardar ROM modificada");
        save.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { saveRom(); } });
        root.addView(save);
        LinearLayout zb = new LinearLayout(this);
        Button zm = new Button(this);
        zm.setText("Zoom −");
        zm.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { setZoom(zoom / 1.5f); } });
        Button zp = new Button(this);
        zp.setText("Zoom +");
        zp.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { setZoom(zoom * 1.5f); } });
        zb.addView(zm, new LinearLayout.LayoutParams(0, -2, 1f));
        zb.addView(zp, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(zb);

        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        info = new TextView(this);
        body.addView(info);
        spr = image(body);
        spr.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_UP && v.getWidth() > 0 && v.getHeight() > 0) {
                    int cx = (int) (e.getX() * 10 / v.getWidth()), cy = (int) (e.getY() * 8 / v.getHeight());
                    int n = cy * 10 + cx;
                    if (n >= 0 && n < nSprites) editSprite(n);
                }
                return true;
            }
        });
        TextView t = new TextView(this);
        t.setText("Baldosas de la VRAM (2048, 64 por fila). Toca una para editarla.");
        body.addView(t);
        tiles = image(body);
        tiles.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_UP && v.getWidth() > 0 && v.getHeight() > 0) {
                    int tx = (int) (e.getX() * 64 / v.getWidth()), ty = (int) (e.getY() * 32 / v.getHeight());
                    if (tx >= 0 && tx < 64 && ty >= 0 && ty < 32) editTiles(ty * 64 + tx, 1, 1, pal);
                }
                return true;
            }
        });
        zbox = body;
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.addView(body, new HorizontalScrollView.LayoutParams(-2, -2));
        sv.addView(hs, new ScrollView.LayoutParams(-2, -2));
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
        refresh();
    }

    private ImageView image(LinearLayout parent) {
        ImageView v = new ImageView(this);
        v.setAdjustViewBounds(true);
        v.setScaleType(ImageView.ScaleType.FIT_XY);
        v.setBackgroundColor(0xFF202020);
        parent.addView(v, new LinearLayout.LayoutParams(baseWidth(), -2));
        return v;
    }

    private int baseWidth() { return (int) ((getResources().getDisplayMetrics().widthPixels - 32) * zoom); }

    /** Zoom del visor: las imágenes se amplían y se desplazan con scroll en ambos ejes. */
    private void setZoom(float z) {
        zoom = Math.max(1f, Math.min(8f, z));
        for (ImageView v : new ImageView[] {spr, tiles}) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
            lp.width = baseWidth();
            v.setLayoutParams(lp);
        }
    }

    private void show(ImageView v, int[] px, int w, int h) {
        Bitmap bm = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        BitmapDrawable d = new BitmapDrawable(getResources(), bm);
        d.setFilterBitmap(false);                  // píxeles nítidos al ampliar
        v.setImageDrawable(d);
    }

    private void refresh() {
        int n = Native.picoSprites(sprPix, sprInfo);
        if (n < 0) { info.setText("No hay ROM en ejecución."); nSprites = 0; return; }
        nSprites = n;
        StringBuilder sb = new StringBuilder("Sprites cargados: " + n + " (toca uno para editarlo). Baldosas editadas en esta sesión: "
                + SpriteSession.cur.size() + "\n");
        for (int i = 0; i < n; i++)
            sb.append(String.format("#%d  pos %d,%d  %dx%d baldosas  tile %03X  pal %d\n", i, sprInfo[i * 6], sprInfo[i * 6 + 1],
                    sprInfo[i * 6 + 2], sprInfo[i * 6 + 3], sprInfo[i * 6 + 4], sprInfo[i * 6 + 5]));
        info.setText(sb);
        show(spr, sprPix, 320, 256);
        if (Native.picoTiles(tilePix, pal) == 0) show(tiles, tilePix, 512, 256);
    }

    private void editSprite(int n) {
        editTiles(sprInfo[n * 6 + 4], sprInfo[n * 6 + 2], sprInfo[n * 6 + 3], sprInfo[n * 6 + 5]);
    }

    /** Editor de píxeles para hs x vs baldosas a partir de 'tile' (los sprites van por columnas). Se edita el dibujo tal cual está en la VRAM. */
    private void editTiles(final int tile, final int hs, final int vs, int palette) {
        final int[] cram = new int[64];
        if (Native.picoCram(cram) != 0) return;
        final int w = hs * 8, h = vs * 8;
        final PixelEditor ed = new PixelEditor(this, w, h);
        for (int i = 0; i < 16; i++) ed.pal[i] = cram[(palette & 3) * 16 + i] | 0xFF000000;
        final byte[][] now = new byte[hs * vs][32];
        for (int cx = 0; cx < hs; cx++)
            for (int cy = 0; cy < vs; cy++) {
                int k = cx * vs + cy;
                Native.picoTileGet((tile + k) & 0x7FF, now[k]);
                PixelEditor.tileToPixels(now[k], ed.idx, w, cx * 8, cy * 8);
            }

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
        final int base = Math.max(8, (getResources().getDisplayMetrics().widthPixels - 120) / w);
        ed.cellPx = base;
        LinearLayout zr = new LinearLayout(this);
        Button zm = new Button(this);
        zm.setText("Zoom −");
        zm.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { ed.cellPx = Math.max(4, ed.cellPx * 2 / 3); ed.requestLayout(); ed.invalidate(); }
        });
        Button zp = new Button(this);
        zp.setText("Zoom +");
        zp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { ed.cellPx = Math.min(160, ed.cellPx * 3 / 2 + 1); ed.requestLayout(); ed.invalidate(); }
        });
        final Button mv = new Button(this);
        mv.setText("Pintar");
        mv.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { ed.pan = !ed.pan; mv.setText(ed.pan ? "Mover" : "Pintar"); }
        });
        zr.addView(zm, new LinearLayout.LayoutParams(0, -2, 1f));
        zr.addView(zp, new LinearLayout.LayoutParams(0, -2, 1f));
        zr.addView(mv, new LinearLayout.LayoutParams(0, -2, 1f));
        box.addView(zr);
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.addView(ed, new HorizontalScrollView.LayoutParams(-2, -2));
        box.addView(hsv);
        ScrollView dsv = new ScrollView(this);
        dsv.addView(box);

        new AlertDialog.Builder(this)
                .setTitle(hs * vs == 1 ? "Baldosa " + Integer.toHexString(tile).toUpperCase() : "Sprite (baldosa " + Integer.toHexString(tile).toUpperCase() + ", " + hs + "x" + vs + ")")
                .setView(dsv)
                .setPositiveButton("Aplicar", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        for (int cx = 0; cx < hs; cx++)
                            for (int cy = 0; cy < vs; cy++) {
                                int k = cx * vs + cy;
                                byte[] nt = new byte[32];
                                PixelEditor.pixelsToTile(ed.idx, w, cx * 8, cy * 8, nt);
                                if (!SpriteSession.same(nt, now[k])) SpriteSession.edit((tile + k) & 0x7FF, now[k], nt);
                            }
                        refresh();
                    }
                })
                .setNeutralButton("Revertir", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        for (int k = 0; k < hs * vs; k++) SpriteSession.revert((tile + k) & 0x7FF);
                        refresh();
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void saveRom() {
        if (SpriteSession.rom == null) { Toast.makeText(this, "No hay ROM cargada.", Toast.LENGTH_SHORT).show(); return; }
        if (SpriteSession.cur.isEmpty()) { Toast.makeText(this, "Todavía no editaste ninguna baldosa.", Toast.LENGTH_SHORT).show(); return; }
        final android.app.ProgressDialog pd = android.app.ProgressDialog.show(this, "Guardar ROM modificada", "Buscando los gráficos en la ROM…", true, false);
        new Thread(new Runnable() {
            public void run() {
                final SpriteSession.Result res = SpriteSession.patchRom();
                runOnUiThread(new Runnable() {
                    public void run() { pd.dismiss(); pending = res; askSave(); }
                });
            }
        }, "patch-rom").start();
    }

    private void askSave() {
        if (pending.patched + pending.nemTiles == 0) {
            new AlertDialog.Builder(this).setTitle("No se puede guardar")
                    .setMessage("No pude llevar las baldosas editadas a la ROM (sin coincidencia: " + pending.notFound
                            + ", ambiguas: " + pending.ambiguous + ", sin sitio o sin referencias: " + pending.noFit
                            + "). Puede ser arte con otra compresión (Kosinski, Enigma…) o que el dibujo en pantalla no sea el de la ROM (efectos, paleta).")
                    .setPositiveButton("OK", null).show();
            return;
        }
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, "rom_modificada.bin");
        startActivityForResult(i, REQ_SAVE);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_SAVE || res != RESULT_OK || data == null || data.getData() == null || pending == null) return;
        try {
            Uri uri = data.getData();
            OutputStream os = getContentResolver().openOutputStream(uri);
            if (os == null) throw new Exception("no se pudo escribir");
            try { os.write(pending.rom); } finally { os.close(); }
            new AlertDialog.Builder(this).setTitle("ROM guardada")
                    .setMessage("Baldosas parcheadas (arte sin comprimir): " + pending.patched
                            + "\nBaldosas en arte Nemesis recomprimido: " + pending.nemTiles + " (bloques: " + pending.nemBlocks + ", reubicados al final de la ROM: " + pending.moved + ")"
                            + "\nSin coincidencia: " + pending.notFound + "\nAmbiguas (omitidas): " + pending.ambiguous + "\nSin sitio / sin referencias: " + pending.noFit)
                    .setPositiveButton("OK", null).show();
        } catch (Exception e) {
            Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
}
