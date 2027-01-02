package io.github.ender121.smpsplayer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/** Un bloque de 16×16 ampliado y, debajo, las dos líneas de paleta del field (2 y 3). */
final class BlockEditor extends View {
    static final int PEN = 0, FILL = 1, DROP = 2;
    final byte[] px = new byte[256];
    final int[] line = { 2, 2, 2, 2 };        // línea de paleta de cada baldosa
    final int[] pal = new int[64];
    int tool = PEN;
    boolean lock;                             // cuadros de animación: las líneas no cambian
    private int selLine = 2, sel = 1;
    private final boolean[] seen = new boolean[256];
    private final Paint p = new Paint();

    BlockEditor(Context c) { super(c); }

    private int color(int l, int i) { return i == 0 ? 0xFF000000 : pal[l * 16 + i]; }

    private static int quad(int x, int y) { return (y / 8) * 2 + x / 8; }

    /** Pasa una baldosa a otra línea buscando para cada píxel el color más parecido. */
    private void setLine(int q, int l) {
        if (line[q] == l) return;
        for (int y = q / 2 * 8; y < q / 2 * 8 + 8; y++)
            for (int x = q % 2 * 8; x < q % 2 * 8 + 8; x++) {
                int i = px[y * 16 + x];
                if (i == 0) continue;
                px[y * 16 + x] = (byte) nearest(color(line[q], i), l);
            }
        line[q] = l;
    }

    void flip(boolean horizontal) {
        if (lock && (horizontal ? line[0] != line[1] || line[2] != line[3] : line[0] != line[2] || line[1] != line[3])) return;
        byte[] o = px.clone();
        int[] ol = line.clone();
        for (int y = 0; y < 16; y++)
            for (int x = 0; x < 16; x++) px[y * 16 + x] = o[horizontal ? y * 16 + 15 - x : (15 - y) * 16 + x];
        for (int q = 0; q < 4; q++) line[q] = ol[horizontal ? q ^ 1 : q ^ 2];
        invalidate();
    }

    /** El color de la línea l más parecido a a. */
    private int nearest(int a, int l) {
        int best = 1;
        long bd = Long.MAX_VALUE;
        for (int k = 1; k < 16; k++) {
            int b = color(l, k);
            long dr = (a >> 16 & 255) - (b >> 16 & 255), dg = (a >> 8 & 255) - (b >> 8 & 255), db = (a & 255) - (b & 255);
            long d = dr * dr + dg * dg + db * db;
            if (d < bd) { bd = d; best = k; }
        }
        return best;
    }

    /** El índice que queda en la baldosa q al pintar con el color elegido. */
    private int value(int q) {
        if (sel == 0 || line[q] == selLine) return sel;
        return lock ? nearest(color(selLine, sel), line[q]) : sel;
    }

    private void put(int x, int y) {
        int q = quad(x, y);
        if (sel != 0 && !lock) setLine(q, selLine);
        px[y * 16 + x] = (byte) value(q);
    }

    private void fill(int x, int y, int from, int fromLine) {
        if (x < 0 || y < 0 || x > 15 || y > 15) return;
        if (seen[y * 16 + x] || px[y * 16 + x] != from || (from != 0 && line[quad(x, y)] != fromLine)) return;
        seen[y * 16 + x] = true;
        put(x, y);
        fill(x + 1, y, from, fromLine); fill(x - 1, y, from, fromLine);
        fill(x, y + 1, from, fromLine); fill(x, y - 1, from, fromLine);
    }

    @Override protected void onMeasure(int wm, int hm) {
        int w = MeasureSpec.getSize(wm);
        setMeasuredDimension(w, w + w / 8 + 8);
    }

    @Override protected void onDraw(Canvas c) {
        float s = getWidth() / 16f;
        for (int y = 0; y < 16; y++)
            for (int x = 0; x < 16; x++) {
                p.setColor(color(line[quad(x, y)], px[y * 16 + x]));
                c.drawRect(x * s, y * s, (x + 1) * s - 1, (y + 1) * s - 1, p);
            }
        p.setColor(0x80FFFFFF);
        c.drawRect(8 * s - 1, 0, 8 * s, 16 * s, p);
        c.drawRect(0, 8 * s - 1, 16 * s, 8 * s, p);
        float top = 16 * s + 8;
        for (int i = 0; i < 32; i++) {
            float x = (i % 16) * s, y = top + (i / 16) * s;
            if (2 + i / 16 == selLine && i % 16 == sel) {
                p.setColor(0xFFFFFFFF);
                c.drawRect(x, y, x + s, y + s, p);
                p.setColor(color(2 + i / 16, i % 16));
                c.drawRect(x + 4, y + 4, x + s - 4, y + s - 4, p);
            } else {
                p.setColor(color(2 + i / 16, i % 16));
                c.drawRect(x, y, x + s - 1, y + s - 1, p);
            }
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a != MotionEvent.ACTION_DOWN && a != MotionEvent.ACTION_MOVE) return true;
        float s = getWidth() / 16f;
        int x = (int) (e.getX() / s), y = (int) (e.getY() / s);
        if (x < 0 || x > 15 || y < 0) return true;
        getParent().requestDisallowInterceptTouchEvent(true);    // que el ScrollView no robe el trazo
        if (y < 16) {
            if (tool == PEN) put(x, y);
            else if (a == MotionEvent.ACTION_DOWN && tool == FILL) {
                int from = px[y * 16 + x], fl = line[quad(x, y)];
                java.util.Arrays.fill(seen, false);
                fill(x, y, from, fl);
            } else if (tool == DROP) { sel = px[y * 16 + x]; selLine = line[quad(x, y)]; tool = PEN; }
        } else {
            int row = (int) ((e.getY() - 16 * s - 8) / s);
            if (row >= 0 && row < 2) { selLine = 2 + row; sel = x; }
        }
        invalidate();
        return true;
    }
}
