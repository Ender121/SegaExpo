package io.github.ender121.smpsplayer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** Piano roll estilo FL Studio: teclas a la izquierda, rejilla de pasos, notas como barras. */
final class PianoRollView extends View {
    private static final int[] COLORS = {0xFF4FC3F7, 0xFF81C784, 0xFFFFB74D, 0xFFE57373, 0xFFBA68C8, 0xFFFFF176, 0xFFFFD54F, 0xFFA1887F, 0xFF64B5F6, 0xFFB0BEC5, 0xFFFF8A65};
    private static final boolean[] BLACK = {false, true, false, true, false, false, true, false, true, false, true, false};

    interface Listener { void preview(int ch, int pitch); }
    Listener listener;
    SmpsSong song;
    int ch, len = 2;
    boolean pan;
    float cellW, rowH, offX, offY, play = -1;
    private float keyW;
    private final float headH, density;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private float downX, downY, lastX, lastY;
    private boolean moved;
    private SmpsSong.Note resizing;       // nota cuyo borde derecho se arrastra
    private SmpsSong.Note tapped;         // nota tocada en el cuerpo (se borra al soltar si no se movió)

    PianoRollView(Context c, SmpsSong s) {
        super(c);
        song = s;
        density = c.getResources().getDisplayMetrics().density;
        cellW = 26 * density; rowH = 18 * density; keyW = 46 * density; headH = 20 * density;
        offY = 0;
        p.setTextSize(11 * density);
        scrollToChannel();
    }

    void scrollToChannel() {
        keyW = (ch >= SmpsSong.NOISE ? 86 : 46) * density;
        // deja visible la zona central del registro del canal
        int mid = SmpsSong.isFm(ch) ? 60 : 72;
        offY = ch >= SmpsSong.NOISE ? 0 : Math.max(0, (song.maxPitch(ch) - mid) * rowH - 3 * rowH);
        offX = 0;
        invalidate();
    }

    void zoom(float f) {
        cellW = Math.max(6 * density, Math.min(120 * density, cellW * f));
        rowH = Math.max(8 * density, Math.min(60 * density, rowH * f));
        clamp();
        invalidate();
    }

    private void clamp() {
        float cw = song.steps * cellW, ch2 = (song.maxPitch(ch) - song.minPitch(ch) + 1) * rowH;
        offX = Math.max(0, Math.min(offX, Math.max(0, cw - (getWidth() - keyW))));
        offY = Math.max(0, Math.min(offY, Math.max(0, ch2 - (getHeight() - headH))));
    }

    @Override
    protected void onDraw(Canvas cv) {
        int w = getWidth(), h = getHeight();
        int lo = song.minPitch(ch), hi = song.maxPitch(ch);
        boolean named = ch >= SmpsSong.NOISE;
        clamp();
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF1E1E24);
        cv.drawRect(0, 0, w, h, p);
        // filas
        for (int pitch = hi; pitch >= lo; pitch--) {
            float y = headH + (hi - pitch) * rowH - offY;
            if (y + rowH < headH || y > h) continue;
            p.setColor(named ? (pitch % 2 == 0 ? 0xFF25252C : 0xFF2C2C34) : BLACK[pitch % 12] ? 0xFF25252C : 0xFF2C2C34);
            cv.drawRect(keyW, y, w, y + rowH, p);
            p.setColor(!named && pitch % 12 == 0 ? 0xFF55555F : 0xFF33333B);
            cv.drawLine(keyW, y + rowH, w, y + rowH, p);
        }
        // columnas
        int total = song.steps;
        for (int s = 0; s <= total; s++) {
            float x = keyW + s * cellW - offX;
            if (x < keyW || x > w) continue;
            p.setColor(s % 16 == 0 ? 0xFF8888A0 : (s % 4 == 0 ? 0xFF55556A : 0xFF303038));
            cv.drawLine(x, headH, x, h, p);
        }
        // notas
        p.setColor(COLORS[ch]);
        for (SmpsSong.Note n : song.notes[ch]) {
            if (n.pitch < lo || n.pitch > hi) continue;
            float x = keyW + n.step * cellW - offX, y = headH + (hi - n.pitch) * rowH - offY;
            if (x + n.len * cellW < keyW || x > w || y + rowH < headH || y > h) continue;
            r.set(Math.max(x, keyW) + 1, y + 1, x + n.len * cellW - 1, y + rowH - 1);
            p.setColor(COLORS[ch]);
            cv.drawRoundRect(r, 4 * density, 4 * density, p);
            p.setStyle(Paint.Style.STROKE);
            p.setColor(0xFFFFFFFF);
            p.setAlpha(120);
            cv.drawRoundRect(r, 4 * density, 4 * density, p);
            p.setAlpha(255);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x99FFFFFF);                      // asa de redimensionado en el borde derecho
            float hw = Math.min(5 * density, (x + n.len * cellW - 1 - Math.max(x, keyW)) / 3);
            cv.drawRect(x + n.len * cellW - 1 - hw, y + 3 * density, x + n.len * cellW - 1 - 1, y + rowH - 3 * density, p);
        }
        // cabecera con números de compás
        p.setColor(0xFF15151A);
        cv.drawRect(keyW, 0, w, headH, p);
        p.setColor(0xFFB0B0C0);
        for (int s = 0; s < total; s += 4) {
            float x = keyW + s * cellW - offX;
            if (x < keyW - cellW || x > w) continue;
            if (s % 16 == 0) cv.drawText(String.valueOf(s / 16 + 1), Math.max(x, keyW) + 3 * density, headH - 5 * density, p);
        }
        // cabeza de reproducción
        if (play >= 0) {
            float x = keyW + play * cellW - offX;
            if (x >= keyW && x <= w) { p.setColor(0xFFFF5252); cv.drawRect(x - 1, 0, x + 1, h, p); }
        }
        // teclas fijas a la izquierda
        for (int pitch = hi; pitch >= lo; pitch--) {
            float y = headH + (hi - pitch) * rowH - offY;
            if (y + rowH < headH || y > h) continue;
            p.setColor(named ? 0xFFD8D8E4 : BLACK[pitch % 12] ? 0xFF111114 : 0xFFE8E8EE);
            cv.drawRect(0, y, keyW, y + rowH, p);
            p.setColor(0xFF777780);
            cv.drawLine(0, y + rowH, keyW, y + rowH, p);
            if (named) {
                p.setColor(0xFF202028);
                p.setTextSize(Math.min(11 * density, rowH * 0.6f));
                cv.drawText(SmpsSong.rowName(ch, pitch), 3 * density, y + rowH - 4 * density, p);
                p.setTextSize(11 * density);
            } else if (pitch % 12 == 0) {
                p.setColor(0xFF202028);
                cv.drawText("C" + (pitch / 12 - 1), 6 * density, y + rowH - 4 * density, p);
            }
        }
        p.setColor(0xFF15151A);
        cv.drawRect(0, 0, keyW, headH, p);
    }

    /** Nota bajo el punto (x, y) y si el toque cae en su borde derecho (zona de redimensionado). */
    private SmpsSong.Note noteAt(float x, float y, boolean[] edge) {
        if (x < keyW || y < headH) return null;
        float fs = (x - keyW + offX) / cellW;
        int pitch = song.maxPitch(ch) - (int) ((y - headH + offY) / rowH);
        for (SmpsSong.Note n : song.notes[ch]) {
            if (n.pitch != pitch || fs < n.step || fs >= n.step + n.len) continue;
            float wpx = n.len * cellW;
            float zone = Math.min(22 * density, wpx * 0.45f);
            edge[0] = (n.step + n.len - fs) * cellW <= zone;
            return n;
        }
        return null;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                downX = lastX = e.getX(); downY = lastY = e.getY(); moved = false;
                resizing = null; tapped = null;
                if (!pan) {
                    boolean[] edge = new boolean[1];
                    SmpsSong.Note n = noteAt(e.getX(), e.getY(), edge);
                    if (n != null) { if (edge[0]) resizing = n; else tapped = n; }
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(e.getX() - downX) > 12 * density || Math.abs(e.getY() - downY) > 12 * density) moved = true;
                if (resizing != null) {                   // arrastrar el borde: cambia la duración (en pasos)
                    float fs = (e.getX() - keyW + offX) / cellW;
                    int nl = Math.round(fs - resizing.step);
                    nl = Math.max(1, Math.min(nl, song.steps - resizing.step));
                    if (nl != resizing.len) { resizing.len = nl; invalidate(); }
                    return true;
                }
                if (pan || moved) {                       // arrastrar desplaza (también en modo dibujar, si el dedo se mueve)
                    offX -= e.getX() - lastX; offY -= e.getY() - lastY;
                    clamp(); invalidate();
                }
                lastX = e.getX(); lastY = e.getY();
                return true;
            case MotionEvent.ACTION_UP:
                if (resizing != null) {
                    if (!moved) { len = resizing.len; }   // tocar el borde sin arrastrar: usa esa duración para las notas nuevas
                    song.trimOverlaps(ch, resizing);
                    resizing = null;
                    invalidate();
                } else if (!moved && !pan) tap(e.getX(), e.getY());
                return true;
            default:
                return true;
        }
    }

    private void tap(float x, float y) {
        if (y >= headH && x < keyW) {                       // tocar una tecla: suena esa nota con el instrumento del canal
            int pk = song.maxPitch(ch) - (int) ((y - headH + offY) / rowH);
            if (listener != null && pk >= song.minPitch(ch) && pk <= song.maxPitch(ch)) listener.preview(ch, pk);
            return;
        }
        if (x < keyW || y < headH) return;
        int step = (int) ((x - keyW + offX) / cellW);
        int pitch = song.maxPitch(ch) - (int) ((y - headH + offY) / rowH);
        if (step < 0 || step >= song.steps || pitch < song.minPitch(ch) || pitch > song.maxPitch(ch)) return;
        SmpsSong.Note n = song.find(ch, step, pitch);
        if (n != null) song.notes[ch].remove(n);
        else {
            song.put(ch, step, Math.min(len, song.steps - step), pitch);
            if (listener != null) listener.preview(ch, pitch);   // suena al poner la nota
        }
        invalidate();
    }
}
