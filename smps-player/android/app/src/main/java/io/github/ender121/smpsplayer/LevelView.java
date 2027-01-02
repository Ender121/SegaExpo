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
    static final int PAN = 0, PAINT = 1, PICK = 2, ENT_SEL = 3, ENT_OBJ = 4, ENT_RING = 5, LOOP = 6, ERASE = 7, SELECT = 8, FILL = 9, PASTE = 10, START = 11, COLSET = 12, COLPICK = 13, COLEDIT = 14, COLCONV = 15;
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
    boolean showCol, showNames;
    interface Names { String name(int id); }
    Names names;
    ObjSprites sprites; byte[] romBytes;
    interface Info { void info(String s); }
    Info colInfo;
    interface BlockOpen { void open(int block); }
    BlockOpen colEdit;                 // herramienta «Col. editar»: abre el editor de colisión en el bloque tocado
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

    int[] data() { return bgPlane ? lv.bg : lv.fg; }
    int pw() { return bgPlane ? lv.bgW : lv.fgW; }
    int ph() { return bgPlane ? lv.bgH : lv.fgH; }

    /** Valor de layout -> índice de chunk (en S1 el 0 es vacío y el resto va desplazado una posición). */
    int chunkOf(int v) { return lv.cellChunk(v); }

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
        int[] d = data();
        int x0 = Math.max(0, (int) Math.floor(-ox / cs)), y0 = Math.max(0, (int) Math.floor(-oy / cs));
        int x1 = Math.min(w - 1, (int) Math.floor((getWidth() - ox) / cs)), y1 = Math.min(h - 1, (int) Math.floor((getHeight() - oy) / cs));
        for (int y = y0; y <= y1; y++)
            for (int x = x0; x <= x1; x++) {
                int cv0 = d[y * w + x];
                int ch = chunkOf(cv0);
                Bitmap b = bmp(ch);
                src.set(0, 0, cp, cp);
                dst.set(Math.round(ox + x * cs), Math.round(oy + y * cs), Math.round(ox + (x + 1) * cs), Math.round(oy + (y + 1) * cs));
                if (lv.spin() && (cv0 & (LevelData.SPIN_FLIPH | LevelData.SPIN_FLIPV)) != 0) {
                    cv.save();
                    cv.scale((cv0 & LevelData.SPIN_FLIPH) != 0 ? -1 : 1, (cv0 & LevelData.SPIN_FLIPV) != 0 ? -1 : 1, (dst.left + dst.right) / 2f, (dst.top + dst.bottom) / 2f);
                    cv.drawBitmap(b, src, dst, p);
                    cv.restore();
                } else cv.drawBitmap(b, src, dst, p);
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
        if (showCol) drawCollision(cv, x0, y0, x1, y1);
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

    private final Rect dstR = new Rect();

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
            ObjSprites.Def sd = sprites == null ? null : sprites.get(o.id, romBytes, rn.pal);
            if (sd != null) {
                float bx = x + sd.ox * scale, by = y + sd.oy * scale;
                dstR.set((int) bx, (int) by, (int) (bx + sd.bmp.getWidth() * scale), (int) (by + sd.bmp.getHeight() * scale));
                Paint bp = new Paint(); bp.setFilterBitmap(false);
                cv.drawBitmap(sd.bmp, null, dstR, bp);
                q.setStyle(Paint.Style.STROKE); q.setStrokeWidth(selKind == 1 && selIdx == i ? 4 : 1);
                q.setColor(selKind == 1 && selIdx == i ? 0xFFFFFFFF : 0x55000000);
                cv.drawRect(dstR, q);
                q.setTextSize(Math.max(10, 9 * scale * 2));
            } else {
            q.setStyle(Paint.Style.FILL); q.setColor(0xAA000000 | objColor(o.id));
            cv.drawRect(x - h, y - h, x + h, y + h, q);
            q.setStyle(Paint.Style.STROKE); q.setStrokeWidth(selKind == 1 && selIdx == i ? 4 : 1.5f);
            q.setColor(selKind == 1 && selIdx == i ? 0xFFFFFFFF : 0xFF000000);
            cv.drawRect(x - h, y - h, x + h, y + h, q);
            if (scale > 0.35f) { q.setStyle(Paint.Style.FILL); q.setColor(0xFFFFFFFF); cv.drawText(Integer.toHexString(o.id).toUpperCase(), x - h + 2, y + 4, q); }
            }
            if (showNames && names != null && scale > 0.3f) {
                String nm = names.name(o.id);
                if (nm != null) {
                    q.setTextSize(Math.max(18, 22 * Math.min(1.5f, scale)));
                    q.setStyle(Paint.Style.FILL); q.setColor(0xFF000000); cv.drawText(nm, x - h + 1, y - h - 3 + 1, q);
                    q.setColor(0xFFFFFFFF); cv.drawText(nm, x - h, y - h - 3, q);
                    q.setTextSize(Math.max(10, 9 * scale * 2));
                }
            }
        }
    }

    /** Color estable por ID de objeto, para distinguir tipos de un vistazo. */
    static int objColor(int id) {
        float[] hsv = {(id * 47) % 360, 0.85f, 0.95f};
        return android.graphics.Color.HSVToColor(hsv) & 0xFFFFFF;
    }

    float toLevelX(float sx) { return (sx - ox) / scale; }
    float toLevelY(float sy) { return (sy - oy) / scale; }

    interface StartMove { void move(float x, float y); }
    StartMove startMove;
    private boolean dragStart, wasSel;
    private int preX, preY;

    private boolean nearStart(float sx, float sy) {
        if (lv.startX < 0 || lv.startY < 0) return false;
        float x = ox + lv.startX * scale, y = oy + lv.startY * scale;
        float d = 40 * getResources().getDisplayMetrics().density;
        return Math.abs(sx - x) < d && Math.abs(sy - y) < d;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        sg.onTouchEvent(e);
        if (sg.isInProgress() || e.getPointerCount() > 1) { scaling = true; dragStart = false; return true; }
        if (startMove != null && tool == PAN) {
            int a0 = e.getActionMasked();
            if (a0 == MotionEvent.ACTION_DOWN && !scaling && nearStart(e.getX(), e.getY())) dragStart = true;
            if (dragStart) {
                if (a0 == MotionEvent.ACTION_DOWN || a0 == MotionEvent.ACTION_MOVE) startMove.move(toLevelX(e.getX()), toLevelY(e.getY()));
                else if (a0 == MotionEvent.ACTION_UP || a0 == MotionEvent.ACTION_CANCEL) dragStart = false;
                return true;
            }
        }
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
                    wasSel = sx0 >= 0 && c0[0] >= Math.min(sx0, sx1) && c0[0] <= Math.max(sx0, sx1) && c0[1] >= Math.min(sy0, sy1) && c0[1] <= Math.max(sy0, sy1);
                    preX = c0[0]; preY = c0[1];
                    ancX = c0[0]; ancY = c0[1]; sx0 = sx1 = ancX; sy0 = sy1 = ancY; invalidate();
                } else if (tool == COLEDIT || tool == COLCONV) {
                    int w0 = blockWordAt(toLevelX(e.getX()), toLevelY(e.getY()));
                    if (w0 >= 0) { colTap(e.getX(), e.getY(), false); if (colEdit != null) colEdit.open((w0 & 0x3FF) | (tool == COLCONV ? 0x10000 : 0)); }
                } else if (tool == COLSET || tool == COLPICK) colTap(e.getX(), e.getY(), tool == COLSET);
                else if (tool == PAINT || tool == PICK || tool == LOOP || tool == ERASE || tool == FILL || tool == PASTE) hit(e.getX(), e.getY());
                return true;
            case MotionEvent.ACTION_MOVE:
                if (scaling) { lx = e.getX(); ly = e.getY(); return true; }
                if (tool == PAN) { ox += e.getX() - lx; oy += e.getY() - ly; lx = e.getX(); ly = e.getY(); invalidate(); }
                else if (tool == COLSET) colTap(e.getX(), e.getY(), true);
                else if (tool == PAINT || tool == LOOP || tool == ERASE) hit(e.getX(), e.getY());
                else if (tool == SELECT) { int[] c1 = cellAt(e.getX(), e.getY()); sx0 = ancX; sy0 = ancY; sx1 = c1[0]; sy1 = c1[1]; invalidate(); }
                return true;
            case MotionEvent.ACTION_UP:
                if (scaling) { scaling = false; return true; }
                if (onStrokeEnd != null && (tool == PAINT || tool == LOOP || tool == ERASE || tool == FILL || tool == PASTE)) onStrokeEnd.run();
                if (tool == PAN && Math.abs(e.getX() - lx) < 6 && Math.abs(e.getY() - ly) < 6) hit(e.getX(), e.getY());
                if (tool == SELECT && wasSel && sx0 == sx1 && sy0 == sy1 && sx0 == preX && sy0 == preY) { sx0 = sy0 = sx1 = sy1 = -1; invalidate(); }
                return true;
        }
        return true;
    }

    /** Palabra de chunk (bloque + flips + solidez) bajo un punto del nivel, o -1. */
    private int blockWordAt(float lx, float ly) {
        int cp = lv.chunkPx();
        int cx = (int) Math.floor(lx / cp), cy = (int) Math.floor(ly / cp);
        if (cx < 0 || cy < 0 || cx >= pw() || cy >= ph()) return -1;
        int ch = chunkOf(data()[cy * pw() + cx]);
        if (ch < 0 || ch >= lv.numChunks()) return -1;
        int side = lv.chunkSide();
        int bx = (int) ((lx - cx * cp) / 16), by = (int) ((ly - cy * cp) / 16);
        if (bx >= side || by >= side) return -1;
        return lv.chunks[ch * lv.chunkWords() + by * side + bx];
    }

    /** Gotero / pincel de colisión: usa o fija la baldosa de colisión del bloque tocado. */
    private void colTap(float sx, float sy, boolean set) {
        int w = blockWordAt(toLevelX(sx), toLevelY(sy));
        if (w < 0) return;
        int blk = w & 0x3FF;
        if (set) {
            CollisionData.setIndex(blk, CollisionData.sel);
            if (colInfo != null) colInfo.info("Bloque " + blk + " → colisión " + CollisionData.sel);
        } else {
            int t = CollisionData.tileOf(blk);
            if (t >= 0) CollisionData.sel = t;
            CollisionData.block = blk;
            if (colInfo != null) colInfo.info("Bloque " + blk + " tiene la colisión " + (t < 0 ? "(sin índice)" : String.valueOf(t)) + (t >= 0 ? " (elegida)" : ""));
        }
        invalidate();
    }

    /** Dibuja la colisión de un bloque sobre el mapa (altura de cada columna, con los flips del bloque). */
    private void drawColBlock(Canvas cv, int word, float bx, float by, float bs, Paint q) {
        int blk = word & 0x3FF;
        int t = CollisionData.tileOf(blk);
        if (t < 0) return;
        boolean s1 = lv.s1();
        int sol = s1 ? (word & 0x6000) : (word & 0x3000);
        if (sol == 0) return;
        boolean top = s1 ? (word & 0x2000) != 0 : (word & 0x1000) != 0;
        boolean side = s1 ? (word & 0x4000) != 0 : (word & 0x2000) != 0;
        q.setColor(top && side ? 0x9000E5FF : top ? 0x9000FF60 : 0x90FF9000);
        boolean fx = (word & lv.chunkFlipXMask()) != 0, fy = (word & lv.chunkFlipYMask()) != 0;
        float px = bs / 16f;
        for (int x = 0; x < 16; x++) {
            int v = CollisionData.heights[t * 16 + x];
            if (v == 0) continue;
            boolean fromBottom = v > 0;
            int n = Math.abs(v);
            if (fy) fromBottom = !fromBottom;
            int col = fx ? 15 - x : x;
            float l = bx + col * px, r = l + px;
            float tp = fromBottom ? by + (16 - n) * px : by, bt = fromBottom ? by + bs : by + n * px;
            cv.drawRect(l, tp, r, bt, q);
        }
    }

    private void drawCollision(Canvas cv, int x0, int y0, int x1, int y1) {
        if (lv.spin() || !CollisionData.hasIndex() || scale < 0.4f) return;
        Paint q = new Paint();
        q.setStyle(Paint.Style.FILL);
        int cp = lv.chunkPx(), side = lv.chunkSide(), w = pw();
        float cs = cp * scale, bs = 16 * scale;
        int[] d = data();
        for (int y = y0; y <= y1; y++)
            for (int x = x0; x <= x1; x++) {
                int ch = chunkOf(d[y * w + x]);
                if (ch < 0 || ch >= lv.numChunks()) continue;
                int base = ch * lv.chunkWords();
                for (int by = 0; by < side; by++) {
                    float oyb = oy + y * cs + by * bs;
                    if (oyb > getHeight() || oyb + bs < 0) continue;
                    for (int bx = 0; bx < side; bx++) {
                        float oxb = ox + x * cs + bx * bs;
                        if (oxb > getWidth() || oxb + bs < 0) continue;
                        drawColBlock(cv, lv.chunks[base + by * side + bx], oxb, oyb, bs, q);
                    }
                }
            }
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
    void centerOn(float lx, float ly) {
        ox = getWidth() / 2f - lx * scale; oy = getHeight() / 2f - ly * scale;
        invalidate();
    }

    void fit() {
        if (lv == null || pw() <= 0 || getWidth() == 0) return;
        float s = Math.min(getWidth() / (float) (pw() * lv.chunkPx()), getHeight() / (float) (ph() * lv.chunkPx()));
        scale = Math.max(0.1f, Math.min(4f, s));
        ox = 0; oy = 0;
        invalidate();
    }
}
