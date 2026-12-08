package io.github.ender121.smpsplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.SparseArray;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

/** Muestra y edita el layout (FG o BG) de un nivel: zoom con pellizco, arrastre y pintado de chunks. */
final class LevelView extends View {
    static final int PAN = 0, PAINT = 1, PICK = 2;
    interface Listener { void cell(int cx, int cy, int tool); }

    LevelData lv;
    LevelRenderer rn;
    boolean bgPlane;
    boolean grid = true;
    int tool = PAN;
    Listener listener;
    float scale = 0.5f, ox = 0, oy = 0;
    private final SparseArray<Bitmap> cache = new SparseArray<Bitmap>();
    private final Paint p = new Paint(), line = new Paint();
    private final Rect src = new Rect(), dst = new Rect();
    private final ScaleGestureDetector sg;
    private float lx, ly;
    private boolean moved, scaling;
    private int lastCx = -1, lastCy = -1;

    LevelView(Context c) {
        super(c);
        p.setFilterBitmap(false);
        line.setColor(0x55FFFFFF);
        sg = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                float ns = Math.max(0.1f, Math.min(8f, scale * d.getScaleFactor()));
                float fx = d.getFocusX(), fy = d.getFocusY();
                ox = fx - (fx - ox) * ns / scale; oy = fy - (fy - oy) * ns / scale;
                scale = ns; invalidate(); return true;
            }
        });
    }

    byte[] data() { return bgPlane ? lv.bg : lv.fg; }
    int pw() { return bgPlane ? lv.bgW : lv.fgW; }
    int ph() { return bgPlane ? lv.bgH : lv.fgH; }

    /** Valor de layout -> índice de chunk (en S1 el 0 es vacío y el resto va desplazado una posición). */
    int chunkOf(int v) { v &= 0x7F; return lv.game == LevelData.Game.S1 ? v - 1 : v; }

    void invalidateAll() { cache.clear(); invalidate(); }
    void invalidateChunk(int chunk) { cache.remove(chunk); invalidate(); }

    private Bitmap bmp(int chunk) {
        Bitmap b = cache.get(chunk + 1);
        if (b == null) {
            int px = lv.chunkPx();
            b = Bitmap.createBitmap(rn.drawChunk(chunk), px, px, Bitmap.Config.ARGB_8888);
            cache.put(chunk + 1, b);
        }
        return b;
    }

    /** Miniatura de un chunk, usada por la tira de selección. */
    Bitmap thumb(int chunk, int size) { return Bitmap.createScaledBitmap(bmp(chunk), size, size, false); }

    @Override protected void onDraw(Canvas cv) {
        cv.drawColor(0xFF101018);
        if (lv == null || rn == null || pw() <= 0 || ph() <= 0) return;
        int cp = lv.chunkPx();
        float cs = cp * scale;
        int w = pw(), h = ph();
        byte[] d = data();
        int x0 = Math.max(0, (int) Math.floor(-ox / cs)), y0 = Math.max(0, (int) Math.floor(-oy / cs));
        int x1 = Math.min(w - 1, (int) Math.floor((getWidth() - ox) / cs)), y1 = Math.min(h - 1, (int) Math.floor((getHeight() - oy) / cs));
        for (int y = y0; y <= y1; y++)
            for (int x = x0; x <= x1; x++) {
                int ch = chunkOf(d[y * w + x] & 255);
                Bitmap b = bmp(ch);
                src.set(0, 0, cp, cp);
                dst.set(Math.round(ox + x * cs), Math.round(oy + y * cs), Math.round(ox + (x + 1) * cs), Math.round(oy + (y + 1) * cs));
                cv.drawBitmap(b, src, dst, p);
            }
        if (grid && cs > 12) {
            for (int x = x0; x <= x1 + 1; x++) cv.drawLine(ox + x * cs, oy + y0 * cs, ox + x * cs, oy + (y1 + 1) * cs, line);
            for (int y = y0; y <= y1 + 1; y++) cv.drawLine(ox + x0 * cs, oy + y * cs, ox + (x1 + 1) * cs, oy + y * cs, line);
        }
        drawOverlay(cv);
    }

    /** Gancho para dibujar encima (entidades). */
    void drawOverlay(Canvas cv) {}

    float toLevelX(float sx) { return (sx - ox) / scale; }
    float toLevelY(float sy) { return (sy - oy) / scale; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        sg.onTouchEvent(e);
        if (sg.isInProgress() || e.getPointerCount() > 1) { scaling = true; return true; }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lx = e.getX(); ly = e.getY(); moved = false; scaling = false; lastCx = lastCy = -1;
                if (tool != PAN) hit(e.getX(), e.getY());
                return true;
            case MotionEvent.ACTION_MOVE:
                if (scaling) { lx = e.getX(); ly = e.getY(); return true; }
                if (tool == PAN) { ox += e.getX() - lx; oy += e.getY() - ly; lx = e.getX(); ly = e.getY(); invalidate(); }
                else if (tool == PAINT) hit(e.getX(), e.getY());
                return true;
            case MotionEvent.ACTION_UP:
                if (scaling) { scaling = false; return true; }
                if (tool == PAN && Math.abs(e.getX() - lx) < 6 && Math.abs(e.getY() - ly) < 6) hit(e.getX(), e.getY());
                return true;
        }
        return true;
    }

    private void hit(float sx, float sy) {
        if (lv == null) return;
        int cp = lv.chunkPx();
        int cx = (int) Math.floor(toLevelX(sx) / cp), cy = (int) Math.floor(toLevelY(sy) / cp);
        if (cx < 0 || cy < 0 || cx >= pw() || cy >= ph()) return;
        if (cx == lastCx && cy == lastCy) return;
        lastCx = cx; lastCy = cy;
        if (listener != null) listener.cell(cx, cy, tool);
    }

    /** Centra el layout en pantalla ajustando el zoom. */
    void fit() {
        if (lv == null || pw() <= 0 || getWidth() == 0) return;
        float s = Math.min(getWidth() / (float) (pw() * lv.chunkPx()), getHeight() / (float) (ph() * lv.chunkPx()));
        scale = Math.max(0.1f, Math.min(4f, s));
        ox = 0; oy = 0;
        invalidate();
    }
}
