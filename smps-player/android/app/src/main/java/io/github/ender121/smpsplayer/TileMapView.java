package io.github.ender121.smpsplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;

/** Mapa de baldosas (entradas de 16 bits estilo plano de Mega Drive) dibujado con una hoja de baldosas. */
final class TileMapView extends View {
    interface OnCell { void cell(int x, int y, int word); }

    int[] words = new int[0];
    int cols = 40;
    byte[] tiles = new byte[0];
    final int[][] pal = new int[4][16];
    OnCell listener;
    private Bitmap bmp;
    private final Paint p = new Paint();
    private final Rect src = new Rect(), dst = new Rect();

    TileMapView(Context c) { super(c); }

    int rows() { return Math.max(1, (words.length + cols - 1) / cols); }

    void rebuild() {
        int w = cols * 8, h = rows() * 8;
        int[] px = new int[w * h];
        int nt = tiles.length / 32;
        for (int k = 0; k < words.length; k++) {
            int e = words[k], t = e & 0x7FF, line = (e >> 13) & 3;
            boolean fx = (e & 0x800) != 0, fy = (e & 0x1000) != 0;
            int ox = (k % cols) * 8, oy = (k / cols) * 8;
            for (int y = 0; y < 8; y++)
                for (int x = 0; x < 8; x++) {
                    int c;
                    if (t >= nt) c = ((x ^ y) & 1) == 0 ? 0xFFFF00FF : 0xFF400040;     // baldosa que no está en la hoja cargada
                    else {
                        int sx = fx ? 7 - x : x, sy = fy ? 7 - y : y;
                        int b = tiles[t * 32 + sy * 4 + sx / 2] & 255;
                        int i = (sx & 1) == 0 ? b >> 4 : b & 15;
                        c = i == 0 ? 0xFF202020 : pal[line][i] | 0xFF000000;
                    }
                    px[(oy + y) * w + ox + x] = c;
                }
        }
        bmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        requestLayout();
        invalidate();
    }

    @Override protected void onMeasure(int wm, int hm) {
        int w = MeasureSpec.getSize(wm);
        setMeasuredDimension(w, (int) Math.ceil(w / (float) cols * rows()));
    }

    @Override protected void onDraw(Canvas cv) {
        if (bmp == null) return;
        src.set(0, 0, bmp.getWidth(), bmp.getHeight());
        dst.set(0, 0, getWidth(), getHeight());
        p.setFilterBitmap(false);
        cv.drawBitmap(bmp, src, dst, p);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP && listener != null) {
            float c = getWidth() / (float) cols;
            int x = (int) (e.getX() / c), y = (int) (e.getY() / c), k = y * cols + x;
            if (x >= 0 && x < cols && k >= 0 && k < words.length) listener.cell(x, y, words[k]);
        }
        return true;
    }
}
