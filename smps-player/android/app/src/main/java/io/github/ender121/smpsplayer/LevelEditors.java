package io.github.ender121.smpsplayer;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.Arrays;

/** Diálogos de edición de baldosas, bloques 16×16 y chunks del editor de levels. */
final class LevelEditors {
    interface Word { void word(int w); }

    private final LevelActivity A;
    LevelEditors(LevelActivity a) { A = a; }

    private float dp() { return A.getResources().getDisplayMetrics().density; }

    private LinearLayout col() {
        LinearLayout l = new LinearLayout(A);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(16, 8, 16, 8);
        return l;
    }

    private ScrollView scroll(View v) { ScrollView s = new ScrollView(A); s.addView(v); return s; }

    private Spinner spinner(String[] items, int sel) {
        Spinner s = new Spinner(A);
        s.setAdapter(new ArrayAdapter<String>(A, android.R.layout.simple_spinner_dropdown_item, items));
        s.setSelection(sel);
        return s;
    }

    // ---------- hojas de miniaturas ----------
    private int[] tileSheet(int line) { return tileSheet(line, false, false); }
    private int[] tileSheet(int line, boolean fx, boolean fy) {
        LevelRenderer rn = A.rn;
        int n = rn.numTiles(), cols = 16, rows = Math.max(1, (n + cols - 1) / cols), w = cols * 8;
        int[] px = new int[w * rows * 8];
        for (int t = 0; t < n; t++) rn.drawTile((line << 13) | t, px, w, (t % cols) * 8, (t / cols) * 8, fx, fy);
        for (int i = 0; i < px.length; i++) if (px[i] == 0) px[i] = (((i % w) / 8 + (i / w) / 8) & 1) == 0 ? 0xFF303030 : 0xFF3A3A3A;
        return px;
    }

    private int[] blockSheet(int cols) { return blockSheet(cols, false, false); }
    private int[] blockSheet(int cols, boolean fx, boolean fy) {
        LevelRenderer rn = A.rn;
        int n = A.lv.numBlocks(), rows = Math.max(1, (n + cols - 1) / cols), w = cols * 16;
        int[] px = new int[w * rows * 16];
        Arrays.fill(px, 0xFF202020);
        for (int b = 0; b < n; b++) rn.drawBlock(b, px, w, (b % cols) * 16, (b / cols) * 16, fx, fy);
        return px;
    }

    // ---------- baldosa: elegir / editar píxeles ----------
    /** Elige la palabra de nombre (baldosa, paleta, flips) de un cuarto de bloque. */
    void tilePicker(int word, final Word cb) {
        if (A.rn.numTiles() == 0) { A.toast("Primero abrí las baldosas"); return; }
        final int[] st = {word};
        LinearLayout box = col();
        LinearLayout opts = new LinearLayout(A);
        final Spinner line = spinner(new String[] {"Paleta 0", "Paleta 1", "Paleta 2", "Paleta 3"}, (word >> 13) & 3);
        final CheckBox fx = new CheckBox(A), fy = new CheckBox(A), pr = new CheckBox(A);
        fx.setText("X"); fy.setText("Y"); pr.setText("Prior.");
        fx.setChecked((word & 0x800) != 0); fy.setChecked((word & 0x1000) != 0); pr.setChecked((word & 0x8000) != 0);
        opts.addView(line, new LinearLayout.LayoutParams(0, -2, 2f));
        opts.addView(fx); opts.addView(fy); opts.addView(pr);
        box.addView(opts);
        final PickGrid g = new PickGrid(A);
        g.sel = word & 0x7FF;
        g.set(tileSheet((word >> 13) & 3, fx.isChecked(), fy.isChecked()), 8, 16, A.rn.numTiles());
        g.listener = new PickGrid.Pick() { public void pick(int i) { if (i >= 0) st[0] = (st[0] & ~0x7FF) | i; } };
        final Runnable reTile = new Runnable() { public void run() { g.set(tileSheet(line.getSelectedItemPosition(), fx.isChecked(), fy.isChecked()), 8, 16, A.rn.numTiles()); } };
        CompoundButton.OnCheckedChangeListener cl = new CompoundButton.OnCheckedChangeListener() { public void onCheckedChanged(CompoundButton b, boolean c) { reTile.run(); } };
        fx.setOnCheckedChangeListener(cl); fy.setOnCheckedChangeListener(cl);
        line.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> a, View v, int pos, long id) { reTile.run(); }
            public void onNothingSelected(AdapterView<?> a) {}
        });
        Button px = new Button(A);
        px.setText("Editar píxeles de la baldosa elegida"); px.setAllCaps(false);
        px.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            pixelEditor(g.sel >= 0 ? g.sel : st[0] & 0x7FF, line.getSelectedItemPosition(), new Runnable() { public void run() {
                reTile.run();
            } });
        } });
        box.addView(px);
        box.addView(g);
        new AlertDialog.Builder(A).setTitle("Baldosa").setView(scroll(box))
            .setPositiveButton("Aceptar", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                int r = (st[0] & 0x7FF) | (line.getSelectedItemPosition() << 13) | (fx.isChecked() ? 0x800 : 0) | (fy.isChecked() ? 0x1000 : 0) | (pr.isChecked() ? 0x8000 : 0);
                cb.word(r);
            } }).setNegativeButton("Cancelar", null).show();
    }

    /** Editor de píxeles de una baldosa 8×8 con la paleta indicada. */
    void pixelEditor(final int tile, int line, final Runnable done) {
        LevelRenderer rn = A.rn;
        if (tile >= rn.numTiles()) { A.toast("Esa baldosa no existe en el archivo cargado"); return; }
        final PixelEditor ed = new PixelEditor(A, 8, 8);
        PixelEditor.tileToPixels(Arrays.copyOfRange(rn.tiles, tile * 32, tile * 32 + 32), ed.idx, 8, 0, 0);
        System.arraycopy(rn.pal[line], 0, ed.pal, 0, 16);
        ed.cellPx = Math.max(8, (int) Math.min(A.getResources().getDisplayMetrics().widthPixels - 120, 320 * dp()) / 8);
        LinearLayout box = col();
        final TextView sel = new TextView(A);
        sel.setText("Color 1 seleccionado (0 = transparente)");
        box.addView(sel);
        LinearLayout[] rows = {new LinearLayout(A), new LinearLayout(A)};
        for (int i = 0; i < 16; i++) {
            final int ci = i;
            Button c = new Button(A);
            c.setText(Integer.toHexString(i).toUpperCase());
            c.setMinWidth(0); c.setMinimumWidth(0); c.setPadding(0, 0, 0, 0);
            c.setBackgroundColor(i == 0 ? 0xFF404040 : ed.pal[i] | 0xFF000000);
            int lum = ((ed.pal[i] >> 16 & 255) * 3 + (ed.pal[i] >> 8 & 255) * 6 + (ed.pal[i] & 255)) / 10;
            c.setTextColor(i != 0 && lum > 128 ? 0xFF000000 : 0xFFFFFFFF);
            c.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { ed.sel = ci; sel.setText("Color " + Integer.toHexString(ci).toUpperCase() + " seleccionado"); } });
            rows[i / 8].addView(c, new LinearLayout.LayoutParams(0, (int) (40 * dp()), 1f));
        }
        box.addView(rows[0]); box.addView(rows[1]);
        HorizontalScrollView hs = new HorizontalScrollView(A);
        hs.addView(ed, new HorizontalScrollView.LayoutParams(-2, -2));
        box.addView(hs);
        new AlertDialog.Builder(A).setTitle("Baldosa " + tile).setView(scroll(box))
            .setPositiveButton("Aplicar", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                byte[] nt = new byte[32];
                PixelEditor.pixelsToTile(ed.idx, 8, 0, 0, nt);
                System.arraycopy(nt, 0, A.rn.tiles, tile * 32, 32);
                A.edited(LevelActivity.TILES);
                if (done != null) done.run();
            } }).setNegativeButton("Cancelar", null).show();
    }

    // ---------- bloque 16×16 ----------
    void blockEditor(final int block, final Runnable done) {
        final LevelData lv = A.lv;
        if (block < 0 || block >= lv.numBlocks()) { A.toast("Ese bloque no existe"); return; }
        LinearLayout box = col();
        TextView t = new TextView(A);
        t.setText("Tocá un cuarto para cambiar su baldosa (bloque " + block + ")");
        box.addView(t);
        final PickGrid g = new PickGrid(A);
        g.listener = new PickGrid.Pick() { public void pick(final int q) {
            tilePicker(lv.blocks[block * 4 + q], new Word() { public void word(int w) {
                lv.blocks[block * 4 + q] = w;
                refreshBlock(g, block);
                A.edited(LevelActivity.BLOCKS);
                if (done != null) done.run();
            } });
        } };
        refreshBlock(g, block);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (240 * dp()), -2);
        box.addView(g, lp);
        new AlertDialog.Builder(A).setTitle("Bloque " + block).setView(scroll(box)).setPositiveButton("Cerrar", null).show();
    }

    private void refreshBlock(PickGrid g, int block) {
        int[] px = new int[16 * 16];
        A.rn.drawBlock(block, px, 16, 0, 0, false, false);
        // 4 cuartos de 8×8 en una cuadrícula 2×2: reordenar de 16×16 a hoja de 4 celdas
        int[] sheet = new int[16 * 16];
        System.arraycopy(px, 0, sheet, 0, px.length);
        g.set(sheet, 8, 2, 4);
    }

    // ---------- selector de bloque con flips y solidez ----------
    /** Elige palabra de chunk: bloque, flips y solidez. */
    void blockPicker(int word, final Word cb) {
        final LevelData lv = A.lv;
        if (lv.numBlocks() == 0) { A.toast("Primero abrí los bloques"); return; }
        final int[] st = {word};
        LinearLayout box = col();
        LinearLayout o1 = new LinearLayout(A);
        final CheckBox fx = new CheckBox(A), fy = new CheckBox(A);
        fx.setText("Flip X"); fy.setText("Flip Y");
        fx.setChecked((word & lv.chunkFlipXMask()) != 0); fy.setChecked((word & lv.chunkFlipYMask()) != 0);
        o1.addView(fx); o1.addView(fy);
        box.addView(o1);
        String[] sol = {"nada", "arriba", "lados/abajo", "todo"};
        final boolean s1 = lv.s1(), sp = lv.spin();
        LinearLayout o2 = new LinearLayout(A);
        final Spinner top = spinner(sol, s1 ? (word >> 13) & 3 : (word >> 12) & 3), lrb = spinner(sol, (word >> 14) & 3);
        o2.addView(top, new LinearLayout.LayoutParams(0, -2, 1f));
        if (!s1) o2.addView(lrb, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView tv = new TextView(A);
        tv.setText(s1 ? "Solidez" : "Solidez (plano 1 · plano 2)");
        if (!sp) { box.addView(tv); box.addView(o2); }
        final PickGrid g = new PickGrid(A);
        g.set(blockSheet(16, fx.isChecked(), fy.isChecked()), 16, 16, lv.numBlocks());
        final int bm = lv.blockMask();
        g.sel = word & bm;
        g.listener = new PickGrid.Pick() { public void pick(int i) { if (i >= 0) st[0] = (st[0] & ~bm) | i; } };
        CompoundButton.OnCheckedChangeListener cl2 = new CompoundButton.OnCheckedChangeListener() { public void onCheckedChanged(CompoundButton b, boolean c) { g.set(blockSheet(16, fx.isChecked(), fy.isChecked()), 16, 16, lv.numBlocks()); } };
        fx.setOnCheckedChangeListener(cl2); fy.setOnCheckedChangeListener(cl2);
        Button eb = new Button(A);
        eb.setText("Editar el bloque elegido"); eb.setAllCaps(false);
        eb.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            blockEditor(g.sel >= 0 ? g.sel : st[0] & bm, new Runnable() { public void run() { g.set(blockSheet(16, fx.isChecked(), fy.isChecked()), 16, 16, lv.numBlocks()); } });
        } });
        box.addView(eb);
        box.addView(g);
        new AlertDialog.Builder(A).setTitle("Bloque").setView(scroll(box))
            .setPositiveButton("Aceptar", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
                int r = (st[0] & bm) | (fx.isChecked() ? lv.chunkFlipXMask() : 0) | (fy.isChecked() ? lv.chunkFlipYMask() : 0);
                if (sp) { /* Spinball: sin bits de solidez */ }
                else if (s1) r |= top.getSelectedItemPosition() << 13;
                else r |= (top.getSelectedItemPosition() << 12) | (lrb.getSelectedItemPosition() << 14);
                cb.word(r);
            } }).setNegativeButton("Cancelar", null).show();
    }

    // ---------- chunk ----------
    void chunkEditor(final int chunk, final Runnable done) {
        final LevelData lv = A.lv;
        if (chunk < 0 || chunk >= lv.numChunks()) { A.toast("Ese chunk no existe"); return; }
        final int side = lv.chunkSide();
        LinearLayout box = col();
        TextView t = new TextView(A);
        t.setText("Tocá un bloque del chunk para cambiarlo");
        box.addView(t);
        final PickGrid g = new PickGrid(A);
        refreshChunk(g, chunk);
        g.listener = new PickGrid.Pick() { public void pick(final int cell) {
            final int idx = chunk * side * side + cell;
            blockPicker(lv.chunks[idx], new Word() { public void word(int w) {
                lv.chunks[idx] = w;
                refreshChunk(g, chunk);
                A.edited(LevelActivity.CHUNKS);
                if (done != null) done.run();
            } });
        } };
        box.addView(g);
        new AlertDialog.Builder(A).setTitle("Chunk " + chunk).setView(scroll(box)).setPositiveButton("Cerrar", null).show();
    }

    private void refreshChunk(PickGrid g, int chunk) {
        int side = A.lv.chunkSide();
        g.set(A.rn.drawChunk(chunk), 16, side, side * side);
    }
}
