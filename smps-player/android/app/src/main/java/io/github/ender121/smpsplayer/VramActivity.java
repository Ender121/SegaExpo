package io.github.ender121.smpsplayer;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Visor de VRAM: sprites cargados en ese momento (tabla de atributos) y hoja de baldosas con la paleta elegida. */
public class VramActivity extends Activity {
    private final int[] sprPix = new int[320 * 256], sprInfo = new int[80 * 6], tilePix = new int[512 * 256];
    private ImageView spr, tiles;
    private TextView info;
    private int pal;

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

        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        info = new TextView(this);
        body.addView(info);
        spr = image(body);
        TextView t = new TextView(this);
        t.setText("Baldosas de la VRAM (2048, 64 por fila)");
        body.addView(t);
        tiles = image(body);
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
        refresh();
    }

    private ImageView image(LinearLayout parent) {
        ImageView v = new ImageView(this);
        v.setAdjustViewBounds(true);
        v.setBackgroundColor(0xFF202020);
        parent.addView(v, new LinearLayout.LayoutParams(-1, -2));
        return v;
    }

    private void show(ImageView v, int[] px, int w, int h) {
        Bitmap bm = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        BitmapDrawable d = new BitmapDrawable(getResources(), bm);
        d.setFilterBitmap(false);                  // píxeles nítidos al ampliar
        v.setImageDrawable(d);
    }

    private void refresh() {
        int n = Native.picoSprites(sprPix, sprInfo);
        if (n < 0) { info.setText("No hay ROM en ejecución."); return; }
        StringBuilder sb = new StringBuilder("Sprites cargados: " + n + "  (rejilla de 32x32, de izquierda a derecha)\n");
        for (int i = 0; i < n; i++)
            sb.append(String.format("#%d  pos %d,%d  %dx%d baldosas  tile %03X  pal %d\n", i, sprInfo[i * 6], sprInfo[i * 6 + 1],
                    sprInfo[i * 6 + 2], sprInfo[i * 6 + 3], sprInfo[i * 6 + 4], sprInfo[i * 6 + 5]));
        info.setText(sb);
        show(spr, sprPix, 320, 256);
        if (Native.picoTiles(tilePix, pal) == 0) show(tiles, tilePix, 512, 256);
    }
}
