package io.github.ender121.smpsplayer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;

/** Cuadrícula de miniaturas iguales (hoja en un único bitmap); al tocar una se avisa del índice. */
final class PickGrid extends View {
    interface Pick { void pick(int index); }

    private Bitmap sheet;
    int cols = 16, count, cellSrc = 8;
    int sel = -1;
    Pick listener;
    private final Paint p = new Paint();
    private final Rect src = new Rect(), dst = new Rect();

    PickGrid(Context c) { super(c); }

    void set(int[] argb, int cellSrc, int cols, int count) {
        this.cellSrc = cellSrc; this.cols = cols; this.count = count;
        int rows = Math.max(1, (count + cols - 1) / cols);
        int w = cols * cellSrc, h = rows * cellSrc;
        int[] px = argb.length >= w * h ? argb : java.util.Arrays.copyOf(argb, w * h);
        sheet = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        requestLayout(); invalidate();
    }

    int rows() { return Math.max(1, (count + cols - 1) / cols); }

    @Override protected void onMeasure(int wm, int hm) {
        int w = MeasureSpec.getSize(wm);
        setMeasuredDimension(w, (int) Math.ceil(w / (float) cols * rows()));
    }

    @Override protected void onDraw(Canvas cv) {
        if (sheet == null) return;
        float c = getWidth() / (float) cols;
        src.set(0, 0, sheet.getWidth(), sheet.getHeight());
        dst.set(0, 0, getWidth(), (int) Math.ceil(c * rows()));
        p.setFilterBitmap(false);
        cv.drawBitmap(sheet, src, dst, p);
        p.setColor(0x33FFFFFF);
        if (c > 10) {
            for (int x = 0; x <= cols; x++) cv.drawLine(x * c, 0, x * c, dst.bottom, p);
            for (int y = 0; y <= rows(); y++) cv.drawLine(0, y * c, getWidth(), y * c, p);
        }
        if (sel >= 0 && sel < count) {
            p.setColor(0xFFFFEB3B); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3);
            float x0 = (sel % cols) * c, y0 = (sel / cols) * c;
            cv.drawRect(x0, y0, x0 + c, y0 + c, p);
            p.setStyle(Paint.Style.FILL);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) getParent().requestDisallowInterceptTouchEvent(false);
        if (e.getActionMasked() == MotionEvent.ACTION_UP) {
            float c = getWidth() / (float) cols;
            int i = (int) (e.getY() / c) * cols + (int) (e.getX() / c);
            if (e.getX() >= 0 && e.getX() < getWidth() && i >= 0 && i < count) { sel = (sel == i) ? -1 : i; invalidate(); if (listener != null) listener.pick(sel); }
        }
        return true;
    }
}
