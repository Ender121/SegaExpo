package io.github.ender121.smpsplayer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/** Cuadrícula de píxeles (índices de paleta 0..15) que se pinta con el dedo. */
final class PixelEditor extends View {
    final int w, h;
    final int[] idx;
    final int[] pal = new int[16];
    int sel = 1;
    int cellPx = 0;            // tamaño de celda fijo (0 = ajustar al ancho)
    boolean pan;               // true: los toques desplazan en vez de pintar
    private final Paint p = new Paint();

    PixelEditor(Context c, int w, int h) {
        super(c);
        this.w = w; this.h = h;
        idx = new int[w * h];
    }

    @Override
    protected void onMeasure(int wm, int hm) {
        int width = cellPx > 0 ? cellPx * w : MeasureSpec.getSize(wm);
        setMeasuredDimension(width, width * h / w);
    }

    @Override
    protected void onDraw(Canvas cv) {
        float cw = getWidth() / (float) w, ch = getHeight() / (float) h;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int i = idx[y * w + x];
                p.setColor(i == 0 ? ((x + y) % 2 == 0 ? 0xFF303030 : 0xFF3C3C3C) : pal[i]);
                cv.drawRect(x * cw, y * ch, (x + 1) * cw, (y + 1) * ch, p);
            }
        p.setColor(0x55FFFFFF);
        for (int x = 0; x <= w; x++) if (x % 8 == 0) cv.drawLine(x * cw, 0, x * cw, getHeight(), p);
        for (int y = 0; y <= h; y++) if (y % 8 == 0) cv.drawLine(0, y * ch, getWidth(), y * ch, p);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (pan) return false;                       // modo mover: lo gestionan los scroll
        if (a == MotionEvent.ACTION_DOWN) getParent().requestDisallowInterceptTouchEvent(true);
        if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) {
            int x = (int) (e.getX() * w / getWidth()), y = (int) (e.getY() * h / getHeight());
            if (x >= 0 && y >= 0 && x < w && y < h && idx[y * w + x] != sel) { idx[y * w + x] = sel; invalidate(); }
        }
        return true;
    }

    /** Lee las baldosas (hs x vs, columna a columna como los sprites) en la cuadrícula. */
    static void tileToPixels(byte[] t, int[] idx, int w, int ox, int oy) {
        for (int y = 0; y < 8; y++)
            for (int x = 0; x < 8; x++) {
                int b = t[y * 4 + x / 2] & 255;
                idx[(oy + y) * w + ox + x] = (x & 1) == 0 ? b >> 4 : b & 15;
            }
    }

    static void pixelsToTile(int[] idx, int w, int ox, int oy, byte[] t) {
        for (int y = 0; y < 8; y++)
            for (int x = 0; x < 8; x += 2)
                t[y * 4 + x / 2] = (byte) ((idx[(oy + y) * w + ox + x] << 4) | idx[(oy + y) * w + ox + x + 1]);
    }
}
