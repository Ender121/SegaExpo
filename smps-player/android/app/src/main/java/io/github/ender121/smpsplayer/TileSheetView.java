package io.github.ender121.smpsplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;

/** Hoja de baldosas 8x8 de 4 bits: se toca una para editarla. */
final class TileSheetView extends View {
    interface OnTile { void tile(int index); }

    byte[] data = new byte[0];
    int tiles;
    int cols = 16;
    final int[] pal = new int[16];
    int sel = -1, selW = 1, selH = 1;
    OnTile listener;
    private Bitmap bmp;
    private final Paint p = new Paint();
    private final Rect src = new Rect(), dst = new Rect();

    TileSheetView(Context c) { super(c); }

    void setData(byte[] d, int n) { data = d; tiles = n; rebuild(); requestLayout(); }

    int rows() { return Math.max(1, (tiles + cols - 1) / cols); }

    void rebuild() {
        int w = cols * 8, h = rows() * 8;
        int[] px = new int[w * h];
        for (int t = 0; t < tiles; t++) {
            int ox = (t % cols) * 8, oy = (t / cols) * 8;
            for (int y = 0; y < 8; y++)
                for (int x = 0; x < 8; x++) {
                    int b = data[t * 32 + y * 4 + x / 2] & 255;
                    int i = (x & 1) == 0 ? b >> 4 : b & 15;
                    px[(oy + y) * w + ox + x] = i == 0 ? (((x + y + (t % cols) + t / cols) & 1) == 0 ? 0xFF303030 : 0xFF3A3A3A) : pal[i] | 0xFF000000;
                }
        }
        bmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        invalidate();
    }

    private float cell() { return getWidth() / (float) cols; }

    @Override protected void onMeasure(int wm, int hm) {
        int w = MeasureSpec.getSize(wm);
        setMeasuredDimension(w, (int) Math.ceil(w / (float) cols * rows()));
    }

    @Override protected void onDraw(Canvas cv) {
        if (bmp == null) return;
        src.set(0, 0, bmp.getWidth(), bmp.getHeight());
        float c = cell();
        dst.set(0, 0, getWidth(), (int) Math.ceil(c * rows()));
        p.setFilterBitmap(false);
        cv.drawBitmap(bmp, src, dst, p);
        p.setColor(0x33FFFFFF);
        for (int x = 0; x <= cols; x++) cv.drawLine(x * c, 0, x * c, dst.bottom, p);
        for (int y = 0; y <= rows(); y++) cv.drawLine(0, y * c, getWidth(), y * c, p);
        if (sel >= 0) {
            p.setColor(0xFFFFEB3B);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(3);
            float x0 = (sel % cols) * c, y0 = (sel / cols) * c;
            cv.drawRect(x0, y0, x0 + selW * c, y0 + selH * c, p);
            p.setStyle(Paint.Style.FILL);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP) {
            float c = cell();
            int x = (int) (e.getX() / c), y = (int) (e.getY() / c);
            int t = y * cols + x;
            if (x >= 0 && x < cols && t >= 0 && t < tiles && listener != null) listener.tile(t);
        }
        return true;
    }
}
