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
    static final int PAN = 0, PAINT = 1, PICK = 2, ENT_SEL = 3, ENT_OBJ = 4, ENT_RING = 5, LOOP = 6, ERASE = 7, SELECT = 8, FILL = 9, PASTE = 10, START = 11;
    interface EntListener { void down(float lx, float ly); void drag(float lx, float ly); void up(); }
    EntListener ent;
    int selKind, selIdx = -1;          // 0 nada, 1 objeto, 2 anillo
    interface Listener { void cell(int cx, int cy, int tool); }

    LevelData lv;
    LevelRenderer rn;
    boolean bgPlane;
    boolean grid = true;
    int tool = PAN;
    Listener listener;
    Runnable onStroke, onStrokeEnd;
    int sx0 = -1, sy0, sx1, sy1;      // selección rectangular en celdas (sx0 < 0 = ninguna)
    private int ancX, ancY;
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
    int chunkOf(int v) { return lv.s1() ? (v & 0x7F) - 1 : v & 0xFF; }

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
                int cv0 = d[y * w + x] & 255;
                int ch = chunkOf(cv0);
                Bitmap b = bmp(ch);
                src.set(0, 0, cp, cp);
                dst.set(Math.round(ox + x * cs), Math.round(oy + y * cs), Math.round(ox + (x + 1) * cs), Math.round(oy + (y + 1) * cs));
                cv.drawBitmap(b, src, dst, p);
                if (lv.s1() && (cv0 & 0x80) != 0 && cs > 12) {
                    line.setColor(0xFFFFD000);
                    cv.drawRect(dst.left + 2, dst.top + 2, dst.left + 2 + Math.max(6, cs / 8), dst.top + 2 + Math.max(6, cs / 8), line);
                    line.setColor(0x55FFFFFF);
                }
            }
        if (grid && cs > 12) {
            for (int x = x0; x <= x1 + 1; x++) cv.drawLine(ox + x * cs, oy + y0 * cs, ox + x * cs, oy + (y1 + 1) * cs, line);
            for (int y = y0; y <= y1 + 1; y++) cv.drawLine(ox + x0 * cs, oy + y * cs, ox + (x1 + 1) * cs, oy + y * cs, line);
        }
        drawOverlay(cv);
        drawEntities(cv);
    }

    void drawOverlay(Canvas cv) {
        if (lv == null) return;
        Paint q = new Paint();
        q.setStyle(Paint.Style.STROKE);
        if (lv.bounds != null) {
            q.setColor(0xFF00E5FF); q.setStrokeWidth(3);
            cv.drawRect(ox + lv.bounds[0] * scale, oy + lv.bounds[2] * scale, ox + lv.bounds[1] * scale, oy + lv.bounds[3] * scale, q);
        }
        if (lv.startX >= 0 && lv.startY >= 0) {
            float x = ox + lv.startX * scale, y = oy + lv.startY * scale, r = Math.max(8, 12 * scale);
            q.setColor(0xFF00FF40); q.setStrokeWidth(4);
            cv.drawLine(x - r, y, x + r, y, q); cv.drawLine(x, y - r, x, y + r, q);
            cv.drawCircle(x, y, r * 0.6f, q);
        }
        if (sx0 >= 0) {
            float cs = lv.chunkPx() * scale;
            int a = Math.min(sx0, sx1), b = Math.max(sx0, sx1), c = Math.min(sy0, sy1), d = Math.max(sy0, sy1);
            q.setStyle(Paint.Style.FILL); q.setColor(0x4400AAFF);
            cv.drawRect(ox + a * cs, oy + c * cs, ox + (b + 1) * cs, oy + (d + 1) * cs, q);
            q.setStyle(Paint.Style.STROKE); q.setColor(0xFF00AAFF); q.setStrokeWidth(3);
            cv.drawRect(ox + a * cs, oy + c * cs, ox + (b + 1) * cs, oy + (d + 1) * cs, q);
        }
    }

    private void drawEntities(Canvas cv) {
        if (lv == null) return;
        Paint q = new Paint();
        q.setTextSize(Math.max(10, 9 * scale * 2));
        for (int i = 0; i < lv.rings.size(); i++) {
            LevelData.Ring r = lv.rings.get(i);
            float x = ox + r.x * scale, y = oy + r.y * scale;
            q.setStyle(Paint.Style.FILL); q.setColor(0xCCFFD000);
            cv.drawCircle(x, y, Math.max(3, 6 * scale), q);
            if (selKind == 2 && selIdx == i) { q.setStyle(Paint.Style.STROKE); q.setStrokeWidth(3); q.setColor(0xFFFFFFFF); cv.drawCircle(x, y, Math.max(5, 9 * scale), q); }
        }
        for (int i = 0; i < lv.objs.size(); i++) {
            LevelData.Obj o = lv.objs.get(i);
            float x = ox + o.x * scale, y = oy + o.y * scale, h = Math.max(4, 8 * scale);
            q.setStyle(Paint.Style.FILL); q.setColor(0xAAFF5A00);
            cv.drawRect(x - h, y - h, x + h, y + h, q);
            q.setStyle(Paint.Style.STROKE); q.setStrokeWidth(selKind == 1 && selIdx == i ? 4 : 1.5f);
            q.setColor(selKind == 1 && selIdx == i ? 0xFFFFFFFF : 0xFF000000);
            cv.drawRect(x - h, y - h, x + h, y + h, q);
            if (scale > 0.35f) { q.setStyle(Paint.Style.FILL); q.setColor(0xFFFFFFFF); cv.drawText(Integer.toHexString(o.id).toUpperCase(), x - h + 2, y + 4, q); }
        }
    }

    float toLevelX(float sx) { return (sx - ox) / scale; }
    float toLevelY(float sy) { return (sy - oy) / scale; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        sg.onTouchEvent(e);
        if (sg.isInProgress() || e.getPointerCount() > 1) { scaling = true; return true; }
        if ((tool >= ENT_SEL && tool <= ENT_RING || tool == START) && ent != null) {
            int a = e.getActionMasked();
            if (scaling) { if (a == MotionEvent.ACTION_UP) scaling = false; return true; }
            if (a == MotionEvent.ACTION_DOWN) ent.down(toLevelX(e.getX()), toLevelY(e.getY()));
            else if (a == MotionEvent.ACTION_MOVE) ent.drag(toLevelX(e.getX()), toLevelY(e.getY()));
            else if (a == MotionEvent.ACTION_UP) ent.up();
            return true;
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lx = e.getX(); ly = e.getY(); moved = false; scaling = false; lastCx = lastCy = -1;
                if (tool == PAINT || tool == LOOP || tool == ERASE || tool == FILL || tool == PASTE) { if (onStroke != null) onStroke.run(); }
                if (tool == SELECT) {
                    int[] c0 = cellAt(e.getX(), e.getY());
                    ancX = c0[0]; ancY = c0[1]; sx0 = sx1 = ancX; sy0 = sy1 = ancY; invalidate();
                } else if (tool == PAINT || tool == PICK || tool == LOOP || tool == ERASE || tool == FILL || tool == PASTE) hit(e.getX(), e.getY());
                return true;
            case MotionEvent.ACTION_MOVE:
                if (scaling) { lx = e.getX(); ly = e.getY(); return true; }
                if (tool == PAN) { ox += e.getX() - lx; oy += e.getY() - ly; lx = e.getX(); ly = e.getY(); invalidate(); }
                else if (tool == PAINT || tool == LOOP || tool == ERASE) hit(e.getX(), e.getY());
                else if (tool == SELECT) { int[] c1 = cellAt(e.getX(), e.getY()); sx0 = ancX; sy0 = ancY; sx1 = c1[0]; sy1 = c1[1]; invalidate(); }
                return true;
            case MotionEvent.ACTION_UP:
                if (scaling) { scaling = false; return true; }
                if (onStrokeEnd != null && (tool == PAINT || tool == LOOP || tool == ERASE || tool == FILL || tool == PASTE)) onStrokeEnd.run();
                if (tool == PAN && Math.abs(e.getX() - lx) < 6 && Math.abs(e.getY() - ly) < 6) hit(e.getX(), e.getY());
                return true;
        }
        return true;
    }

    private int[] cellAt(float sx, float sy) {
        int cp = lv.chunkPx();
        int cx = (int) Math.floor(toLevelX(sx) / cp), cy = (int) Math.floor(toLevelY(sy) / cp);
        return new int[] {Math.max(0, Math.min(pw() - 1, cx)), Math.max(0, Math.min(ph() - 1, cy))};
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
