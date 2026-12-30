package io.github.ender121.smpsplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Diálogo de «Importar imagen» (PNG, GIF, etc.): opciones de conversión con vista previa del resultado. */
final class PngImport {
    interface Done { void done(PngTiles.Result r, boolean append); }

    private PngImport() {}

    private static final int MAX_PIXELS = 4 << 20;

    /**
     * @param existing baldosas ya abiertas (para poder añadir al final)
     * @param palFile  paleta MD cargada por el usuario, o null
     * @param palLine  línea de esa paleta que se está viendo
     * @param shown    16 colores con los que se ve ahora la hoja
     */
    static void show(Activity a, byte[] file, final byte[] existing, byte[] palFile, int palLine, int[] shown, final Done done) throws Exception {
        final boolean gif = Gif.isGif(file);
        final int[] argb;
        final int w, h, frames, frameH;      // frameH: alto de cada frame ya redondeado a baldosas
        final int[] first;                   // solo el primer frame, por si no se quieren todos
        final int oneH;
        final PngTiles.Indexed ix;
        if (gif) {
            Gif.Anim an = Gif.decode(file, MAX_PIXELS);
            w = an.w; oneH = an.h; frames = an.frames.size();
            frameH = (an.h + 7) / 8 * 8;
            h = frames > 1 ? frameH * frames : an.h;
            if ((long) w * h > MAX_PIXELS) throw new Exception("el GIF es demasiado grande (" + frames + " frames de " + w + "×" + an.h + ")");
            argb = new int[w * h];
            for (int k = 0; k < frames; k++) System.arraycopy(an.frames.get(k), 0, argb, k * frameH * w, w * an.h);
            first = an.frames.get(0);
            ix = null;
        } else {
            BitmapFactory.Options bo = new BitmapFactory.Options();
            bo.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(file, 0, file.length, bo);
            if (bo.outWidth <= 0 || bo.outHeight <= 0) throw new Exception("no es una imagen que se pueda leer");
            if ((long) bo.outWidth * bo.outHeight > MAX_PIXELS) throw new Exception("la imagen es demasiado grande (" + bo.outWidth + "×" + bo.outHeight + ")");
            bo.inJustDecodeBounds = false;
            bo.inScaled = false;
            bo.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap src = BitmapFactory.decodeByteArray(file, 0, file.length, bo);
            if (src == null) throw new Exception("no se pudo decodificar la imagen");
            w = src.getWidth(); h = src.getHeight(); oneH = h; frameH = h; frames = 1;
            argb = new int[w * h];
            src.getPixels(argb, 0, w, 0, 0, w, h);
            src.recycle();
            first = argb;
            ix = PngTiles.readIndexed(file);
        }

        // Paletas contra las que se puede ajustar: la línea visible y, con archivo de varias líneas, todas.
        final int fileLines = palFile == null ? 0 : Math.min(4, palFile.length / 32);
        final int[][] all = new int[Math.max(1, fileLines)][16];
        for (int l = 0; l < fileLines; l++)
            for (int i = 0; i < 16; i++) {
                int m = (palFile[l * 32 + i * 2] & 255) << 8 | (palFile[l * 32 + i * 2 + 1] & 255);
                all[l][i] = PngTiles.rgbOfLevels(m >> 1 & 7, m >> 5 & 7, m >> 9 & 7);
            }
        final int[] current = shown.clone();
        final int curLine = fileLines > 0 ? Math.min(palLine, fileLines - 1) : 0;

        final List<String> names = new ArrayList<String>();
        final List<int[]> modes = new ArrayList<int[]>();      // {modo, 1 = probar todas las líneas}
        if (ix != null) { names.add("Conservar los índices del PNG (indexado, " + ix.plte.length + " colores)"); modes.add(new int[] {PngTiles.KEEP_INDEX, 0}); }
        names.add("Crear una paleta nueva con los colores del PNG"); modes.add(new int[] {PngTiles.NEW_PALETTE, 0});
        names.add("Ajustar a la paleta actual" + (fileLines > 0 ? " (línea " + curLine + ")" : "")); modes.add(new int[] {PngTiles.MATCH, 0});
        if (fileLines > 1) { names.add("Ajustar a la mejor línea por baldosa (con mapa)"); modes.add(new int[] {PngTiles.MATCH, 1}); }

        float d = a.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * d);
        box.setPadding(pad, pad / 2, pad, pad / 2);
        final ImageView img = new ImageView(a);
        img.setBackgroundColor(0xFF303030);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        box.addView(img, new LinearLayout.LayoutParams(-1, (int) (220 * d)));
        final TextView info = new TextView(a);
        box.addView(info);
        TextView t1 = new TextView(a); t1.setText("Colores"); box.addView(t1);
        final Spinner mode = new Spinner(a);
        mode.setAdapter(new ArrayAdapter<String>(a, android.R.layout.simple_spinner_dropdown_item, names));
        box.addView(mode);
        TextView t2 = new TextView(a); t2.setText("Orden de las baldosas"); box.addView(t2);
        final Spinner order = new Spinner(a);
        order.setAdapter(new ArrayAdapter<String>(a, android.R.layout.simple_spinner_dropdown_item,
            new String[] {"Por filas (hoja)", "Por columnas (sprites)"}));
        box.addView(order);
        final CheckBox allFrames = new CheckBox(a);
        allFrames.setText("Importar los " + frames + " frames del GIF (uno debajo del otro, en orden)");
        allFrames.setChecked(true);
        if (frames > 1) box.addView(allFrames);
        final CheckBox dedupe = new CheckBox(a);
        dedupe.setText("Quitar baldosas repetidas y espejadas (fondos, pantallas de título). El mapa Enigma se crea siempre");
        box.addView(dedupe);
        final CheckBox corner = new CheckBox(a);
        corner.setText("El color de la esquina de arriba a la izquierda es transparente");
        corner.setChecked(false);
        box.addView(corner);
        final CheckBox append = new CheckBox(a);
        append.setText("Añadir después de las " + existing.length / 32 + " baldosas abiertas (si no, se reemplazan)");
        if (existing.length > 0) box.addView(append);
        ScrollView sv = new ScrollView(a);
        sv.addView(box);

        final PngTiles.Result[] res = new PngTiles.Result[1];
        final AlertDialog dlg = new AlertDialog.Builder(a)
            .setTitle(gif ? "Importar GIF (" + w + "×" + oneH + ", " + frames + (frames == 1 ? " frame)" : " frames)") : "Importar imagen (" + w + "×" + h + ")")
            .setView(sv)
            .setPositiveButton("Importar", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface di, int which) { if (res[0] != null) done.done(res[0], append.isChecked()); }
            })
            .setNegativeButton("Cancelar", null)
            .create();

        final Runnable update = new Runnable() { public void run() {
            int[] m = modes.get(Math.max(0, mode.getSelectedItemPosition()));
            PngTiles.Opt o = new PngTiles.Opt();
            o.mode = m[0];
            if (m[1] == 1) {
                o.lines = all; o.lineIds = new int[all.length];
                for (int i = 0; i < all.length; i++) o.lineIds[i] = i;
            } else {
                o.lines = new int[][] {current}; o.lineIds = new int[] {curLine};
            }
            o.dedupe = dedupe.isChecked();
            o.columns = order.getSelectedItemPosition() == 1;
            o.cornerTransparent = corner.isChecked();
            if (append.isChecked()) o.existing = existing;
            boolean all2 = frames > 1 && allFrames.isChecked();
            if (all2) o.frameRows = frameH / 8;
            order.setEnabled(!o.dedupe);
            corner.setEnabled(o.mode != PngTiles.KEEP_INDEX);
            String s;
            try {
                int useH = all2 ? h : oneH;
                res[0] = PngTiles.convert(all2 ? argb : first, w, useH, ix, o);
                BitmapDrawable bd = new BitmapDrawable(a.getResources(),
                    Bitmap.createBitmap(res[0].preview, res[0].cols * 8, res[0].rows * 8, Bitmap.Config.ARGB_8888));
                bd.setFilterBitmap(false);
                img.setImageDrawable(bd);
                s = res[0].cols + "×" + res[0].rows + " = " + res[0].cols * res[0].rows + " celdas → " + res[0].added + " baldosas nuevas";
                if (all2) s += "\n" + frames + " frames de " + res[0].cols + "×" + frameH / 8 + " celdas cada uno"
                        + (o.dedupe ? "" : " (" + res[0].cols * (frameH / 8) + " baldosas por frame)");
                if (w % 8 != 0 || oneH % 8 != 0) s += "\nEl tamaño no es múltiplo de 8: se rellena con transparente.";
            } catch (Exception e) {
                res[0] = null;
                img.setImageDrawable(null);
                s = "No se puede importar así: " + e.getMessage();
            }
            info.setText(s);
            android.widget.Button ok = dlg.getButton(DialogInterface.BUTTON_POSITIVE);
            if (ok != null) ok.setEnabled(res[0] != null);
        } };
        AdapterView.OnItemSelectedListener sel = new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { update.run(); }
            public void onNothingSelected(AdapterView<?> p) { }
        };
        mode.setOnItemSelectedListener(sel);
        order.setOnItemSelectedListener(sel);
        CompoundButton.OnCheckedChangeListener chk = new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean c) { update.run(); }
        };
        dedupe.setOnCheckedChangeListener(chk);
        corner.setOnCheckedChangeListener(chk);
        append.setOnCheckedChangeListener(chk);
        allFrames.setOnCheckedChangeListener(chk);
        dlg.show();
        update.run();
    }
}
