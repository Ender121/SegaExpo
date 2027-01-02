package io.github.ender121.smpsplayer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/** Cuadrícula de píxeles (índices de paleta 0..15) que se pinta con el dedo. */
final class PixelEditor extends View {
    interface OnPick { void picked(int index); }

    final int w, h;
    final int[] idx;
    final int[] pal = new int[16];
    int sel = 1;
    int cellPx = 0;            // tamaño de celda fijo (0 = ajustar al ancho)
    boolean pan;               // true: los toques desplazan en vez de pintar
    int tool;                  // 0 lápiz, 1 cuentagotas, 2 relleno
    OnPick onPick;
    // Paleta distinta por celda de 8x8 (mapas): lineMap[(y/8)*(w/8)+x/8] elige pals[línea]; null = solo 'pal'.
    byte[] lineMap;
    int[][] pals;
    private final Paint p = new Paint();
    private android.graphics.Bitmap bm;
    private boolean dirtyAll = true;
    private final android.graphics.Rect src = new android.graphics.Rect(), dst = new android.graphics.Rect();

    PixelEditor(Context c, int w, int h) {
        super(c);
        this.w = w; this.h = h;
        idx = new int[w * h];
    }

    /** Hay que llamarlo si se cambia idx/pal desde fuera después de mostrarlo. */
    void refresh() { dirtyAll = true; invalidate(); }

    private int color(int x, int y) {
        int i = idx[y * w + x];
        if (i == 0) return (x + y) % 2 == 0 ? 0xFF303030 : 0xFF3C3C3C;
        int[] pl = pal;
        if (lineMap != null && pals != null) pl = pals[lineMap[(y / 8) * (w / 8) + x / 8] & 3];
        return pl[i] | 0xFF000000;
    }

    @Override
    protected void onMeasure(int wm, int hm) {
        int width = cellPx > 0 ? cellPx * w : MeasureSpec.getSize(wm);
        setMeasuredDimension(width, width * h / w);
    }

    @Override
    protected void onDraw(Canvas cv) {
        if (bm == null) bm = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
        if (dirtyAll) {
            int[] px = new int[w * h];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) px[y * w + x] = color(x, y);
            bm.setPixels(px, 0, w, 0, 0, w, h);
            dirtyAll = false;
        }
        src.set(0, 0, w, h);
        dst.set(0, 0, getWidth(), getHeight());
        p.setFilterBitmap(false);
        cv.drawBitmap(bm, src, dst, p);
        float cw = getWidth() / (float) w, ch = getHeight() / (float) h;
        if (cw >= 3) {                                // la cuadrícula de baldosas solo si hay zoom suficiente
            p.setColor(0x55FFFFFF);
            android.graphics.Rect clip = cv.getClipBounds();
            for (int x = 0; x <= w; x += 8) cv.drawLine(x * cw, clip.top, x * cw, clip.bottom, p);
            for (int y = 0; y <= h; y += 8) cv.drawLine(clip.left, y * ch, clip.right, y * ch, p);
        }
    }

    private void setPx(int x, int y, int v) {
        idx[y * w + x] = v;
        if (bm != null && !dirtyAll) bm.setPixel(x, y, color(x, y));
    }

    private void fill(int x, int y, int v) {
        int from = idx[y * w + x];
        if (from == v) return;
        java.util.ArrayDeque<Integer> q = new java.util.ArrayDeque<Integer>();
        q.add(y * w + x);
        while (!q.isEmpty()) {
            int k = q.poll(), cx = k % w, cy = k / w;
            if (idx[k] != from) continue;
            idx[k] = v;
            if (cx > 0) q.add(k - 1);
            if (cx < w - 1) q.add(k + 1);
            if (cy > 0) q.add(k - w);
            if (cy < h - 1) q.add(k + w);
        }
        dirtyAll = true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (pan) return false;                       // modo mover: lo gestionan los scroll
        if (a == MotionEvent.ACTION_DOWN) getParent().requestDisallowInterceptTouchEvent(true);
        if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) {
            int x = (int) (e.getX() * w / getWidth()), y = (int) (e.getY() * h / getHeight());
            if (x >= 0 && y >= 0 && x < w && y < h) {
                if (tool == 1) { if (a == MotionEvent.ACTION_DOWN) { sel = idx[y * w + x]; if (onPick != null) onPick.picked(sel); } }
                else if (tool == 2) { if (a == MotionEvent.ACTION_DOWN) { fill(x, y, sel); invalidate(); } }
                else if (idx[y * w + x] != sel) { setPx(x, y, sel); invalidate(); }
            }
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
