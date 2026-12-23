package io.github.ender121.smpsplayer;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.util.Base64;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashMap;

/**
 * Jugar el nivel cargado en el editor con la física de Sonic 1 (portada de _incObj/01 Sonic.asm y los sensores de
 * sub FindNearestTile & FindFloor & FindWall.asm) y grabar lo que se juega como demo de S1: pares (botones, duración-1).
 * Usa la colisión cargada en CollisionData (índice por bloque + alturas + ángulos). Niveles con chunks de 256 px (S1/CD).
 */
public class DemoActivity extends Activity {
    static final int REQ_SAVE_BIN = 31, REQ_SAVE_ASM = 32, REQ_OPEN = 33;
    // botones del mando de S1 (v_jpadhold)
    static final int UP = 1, DN = 2, LF = 4, RT = 8, BB = 0x10, CC = 0x20, AA = 0x40, ST = 0x80;
    static final int SW = 320, SH = 224;
    static final String SONIC_PNG = "iVBORw0KGgoAAAANSUhEUgAAAB0AAAAnCAYAAADzckPEAAACyklEQVR4Xq1Xi43sIAwkpyuEUiiFUlwKpbgUOtmnwTEYwif7dCNFyXIJ4/GXu9wBIaTP+ApzvE7f7fD4eEai8N6Xx5xzXfsfAyqp99QpUgILJQsh1GVdG8mxX8409chjcSQHrEIm5wIuQ2zVg1z3eE1qMRpAgSuZEsMg62486+8V6c8u4PrRzNVQrJvj7/qOfV7hd0c6z1x27Kh8FoIklk00GNLCMd99SmrJdBNslHLsFFm32tif0CXSqMy6b7UpkahNSdxtY4zfs5KqMd3V5wo21jFKllv1Y4YrCqkSauaNblOs1hVQbd9RL4z4kSJuaT4jOJFZMMfj+7+zWpo1iNGY5so+g8VzYakSmNYpDBmNGdWqd4iedYH4AkRSWg/3TlfvOI9NQYmjTy6lUC6sIXMBNYQpFsL7ekyp45QZFdpWKL68ZSlYLPCxU9nxdM1hbAqvcJNMMJ0wwKMjnTKVODhyrfFbMLO4Ocl9hWoNVJ4IcyZkdtkLbh6hZOTWKoGlC0pchsFeVGQhVXIkW+AW1xPhkVSh5BhnFjH5ksna7uBeqD0Rb0ebqlUyjRmAiWMJAZAXpx9iuiWFQhAqGZKoqd9kygHL5jDCElpY9ereE5aJpHEszYCk4FNKLsZY7swiFS5W3PG83czO8Xz/I2nM5GJpdUKoCCE9zk4yxFsNE82PoMdESqjLomxe8NJvpX7l3uK+wpZUJw2GBVHfuJGpN2E95wJqHDMvvbhMpHG02TGlU2Vy/gHRtSMEju41uJR4N+Tf4HXJtPqkD1ybUti20B2+Jv0LvLYWiVSau/nHyXt/hRCKcsWqTCy+UipHEymfsRPVVjlk+QxvST+lbm7kGOXKuVNZsDiMdRk5NeWJj51qPsk4g2ogErnaq0KoIVi5+g1pRwglJbamJVrYY5rtTXbGflOnFStCoLV/Vw0AOTlXj6KvlL4MwWv8A+i4pB8S2oP6AAAAAElFTkSuQmCC";

    LevelRenderer rn; LevelData lv;
    byte[] heights, angleMap, index, rot;
    final HashMap<Integer, int[]> blockCache = new HashMap<Integer, int[]>();
    Bitmap sonic, frame; int[] buf = new int[SW * SH];
    GameView view; Handler handler = new Handler();

    // ---- estado de Sonic (obX/obY en 16.16 como en el original)
    int px, py, xvel, yvel, inertia, angle;
    boolean air, rolling, xflip, rollJump;
    int jumping, locktime;
    int ow = 9, oh = 19;
    int angleA, angleB;
    int hold, prevHold, press, frameNo;
    int camX, camY;

    // ---- demo
    boolean recording, playing;
    ByteArrayOutputStream recBytes = new ByteArrayOutputStream();
    int runBtn = -1, runLen = 0;
    byte[] demo = new byte[0]; int demoPos, demoLeft;
    byte[] outBytes;
    int[] pad = new int[8];                    // botones tocados en pantalla
    boolean running = true;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        rn = CollisionData.userArt != null && CollisionData.userArt.lv.numChunks() > 0 ? CollisionData.userArt : CollisionData.art;
        if (rn == null || rn.lv.fg.length == 0 || !CollisionData.hasIndex()) {
            Toast.makeText(this, "Primero abrí un nivel y cargá su colisión (índice, alturas y ángulos) en el editor de niveles", Toast.LENGTH_LONG).show();
            finish(); return;
        }
        lv = rn.lv; heights = CollisionData.heights; angleMap = CollisionData.angles; index = CollisionData.index;
        rot = CollisionData.baseR.length >= 4096 && CollisionData.baseH == heights ? CollisionData.baseR : CollisionActivity.rotated(heights);
        byte[] pb = Base64.decode(SONIC_PNG, Base64.DEFAULT);
        sonic = BitmapFactory.decodeByteArray(pb, 0, pb.length);
        frame = Bitmap.createBitmap(SW, SH, Bitmap.Config.ARGB_8888);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        LinearLayout bar = new LinearLayout(this);
        bar.addView(btn("Reiniciar", new Runnable() { public void run() { restart(); } }));
        bar.addView(btn("● Grabar", new Runnable() { public void run() { startRec(); } }));
        bar.addView(btn("■ Parar", new Runnable() { public void run() { stopRec(); } }));
        bar.addView(btn("▶ Reproducir", new Runnable() { public void run() { playDemo(); } }));
        bar.addView(btn("Guardar .bin", new Runnable() { public void run() { save(REQ_SAVE_BIN, "Demo.bin"); } }));
        bar.addView(btn("Guardar .asm", new Runnable() { public void run() { save(REQ_SAVE_ASM, "Demo.asm"); } }));
        bar.addView(btn("Abrir demo", new Runnable() { public void run() { open(); } }));
        hs.addView(bar);
        root.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        view = new GameView(this);
        root.addView(view, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
        restart();
        handler.post(loop);
    }

    Button btn(String t, final Runnable r) {
        Button b = new Button(this); b.setText(t); b.setAllCaps(false);
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return b;
    }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    @Override protected void onDestroy() { running = false; handler.removeCallbacks(loop); super.onDestroy(); }

    // ------------------------------------------------------------------ bucle
    long last; double acc;
    final Runnable loop = new Runnable() {
        public void run() {
            if (!running) return;
            long now = System.nanoTime();
            if (last == 0) last = now;
            acc += (now - last) / 16666667.0; last = now;
            if (acc > 5) acc = 5;
            try { while (acc >= 1) { step(); acc -= 1; } } catch (Exception e) { toast("Error: " + e); running = false; return; }
            view.invalidate();
            handler.postDelayed(this, 8);
        }
    };

    void restart() {
        int sx = lv.startX >= 0 ? lv.startX : 96, sy = lv.startY >= 0 ? lv.startY : 0x28F;
        px = sx << 16; py = sy << 16; xvel = yvel = inertia = 0; angle = 0; air = false; rolling = false; xflip = false; rollJump = false;
        jumping = 0; locktime = 0; ow = 9; oh = 19; hold = prevHold = press = 0; frameNo = 0;
        demoPos = 0; demoLeft = demo.length >= 2 ? (demo[1] & 255) : 0;
        runBtn = -1; runLen = 0;
        if (recording) recBytes.reset();
        camX = (px >> 16) - 160; camY = (py >> 16) - 96;
    }

    void startRec() { playing = false; recording = true; recBytes.reset(); restart(); toast("Grabando: jugá y apretá ■ Parar"); }
    void stopRec() {
        if (recording) { flushRun(); recording = false; toast("Demo: " + recBytes.size() / 2 + " pares, " + frameNo + " cuadros"); }
        playing = false;
    }
    void playDemo() {
        byte[] d = recBytes.size() > 0 ? recBytes.toByteArray() : demo;
        if (recording) stopRec();
        if (recBytes.size() > 0) d = recBytes.toByteArray();
        if (d.length < 2) { toast("No hay demo: grabá una o abrí un .bin"); return; }
        demo = d; playing = true; restart();
    }

    void flushRun() { if (runBtn >= 0) { recBytes.write(runBtn); recBytes.write(runLen - 1); runBtn = -1; runLen = 0; } }
    void record(int h) {
        if (h == runBtn && runLen < 256) { runLen++; return; }
        flushRun(); runBtn = h; runLen = 1;
    }

    // ------------------------------------------------------------------ un cuadro
    void step() {
        int h;
        if (playing) {
            if (demoPos >= demo.length) { playing = false; toast("Fin de la demo"); h = 0; }
            else {
                h = demo[demoPos] & 255;
                if (demoLeft-- <= 0) { demoPos += 2; demoLeft = demoPos + 1 < demo.length ? demo[demoPos + 1] & 255 : 0; }
            }
        } else {
            h = 0;
            for (int i = 0; i < 8; i++) if (pad[i] != 0) h |= 1 << i;
        }
        prevHold = hold; hold = h; press = hold & ~prevHold;
        if (recording) record(h);
        frameNo++;
        control();
        // cámara
        int bl = 0, br = lv.fgW * lv.chunkPx(), bt = 0, bb = lv.fgH * lv.chunkPx();
        if (lv.bounds != null && lv.bounds.length >= 4) { bl = lv.bounds[0]; br = Math.max(lv.bounds[1], SW); bt = lv.bounds[2]; bb = Math.max(lv.bounds[3] + SH, SH); }
        int tx = (px >> 16) - 160, ty = (py >> 16) - 96;
        camX = Math.max(bl, Math.min(br - SW, tx)); camY = Math.max(bt, Math.min(bb - SH, ty));
    }

    static int sh(int v) { return (short) v; }

    int cosv(int a) { return (int) Math.round(Math.cos((a & 255) * 2 * Math.PI / 256) * 256); }
    int sinv(int a) { return (int) Math.round(Math.sin((a & 255) * 2 * Math.PI / 256) * 256); }

    // ------------------------------------------------------------------ Sonic_Control
    void control() {
        if (air) { jumpHeight(); jumpDirection(); levelBound(); objectFall(); jumpAngle(); floor(); return; }   // Sonic_MdJump / MdJump2
        if (!rolling) {                                // Sonic_MdNormal
            jump(); if (air) return;
            slopeResistWalk(); move(); roll(); levelBound(); speedToPos(); anglePos(); slopeRepel();
        } else {                                       // Sonic_MdRoll
            jump(); if (air) return;
            slopeResistRoll(); rollSpeed(); levelBound(); speedToPos(); anglePos(); slopeRepel();
        }
    }

    void speedToPos() { px += xvel << 8; py += yvel << 8; }
    void objectFall() { px += xvel << 8; int v = yvel; yvel = sh(yvel + 0x38); py += v << 8; }

    // ---- salto
    void jump() {
        if ((press & (AA | BB | CC)) == 0) return;
        int d1 = calcHeadroom((angle + 0x80) & 255);
        if (d1 < 6) return;
        int d2 = 0x680;
        int a = (angle - 0x40) & 255;
        xvel = sh(xvel + (d2 * cosv(a) >> 8));
        yvel = sh(yvel + (d2 * sinv(a) >> 8));
        air = true; jumping = 1;
        if (!rolling) { ow = 7; oh = 14; rolling = true; py += (19 - 14) << 16; }
        else rollJump = true;
    }
    void jumpHeight() {
        if (jumping != 0) {
            if (yvel < -0x400 && (hold & (AA | BB | CC)) == 0) yvel = -0x400;
        } else {
            if (yvel < -0xFC0) yvel = -0xFC0;
        }
    }
    void jumpDirection() {
        int top = 0x600, d5 = 0xC * 2;
        if (!rollJump) {
            int d0 = xvel;
            if ((hold & LF) != 0) { xflip = true; d0 -= d5; if (d0 <= -top) d0 = -top; }
            if ((hold & RT) != 0) { xflip = false; d0 += d5; if (d0 >= top) d0 = top; }
            xvel = d0;
        }
        if (yvel < 0 && yvel >= -0x400) {          // fricción del aire
            int d1 = xvel >> 5;
            if (d1 > 0) { xvel = Math.max(0, xvel - d1); }
            else if (d1 < 0) { xvel = Math.min(0, xvel - d1); }
        }
    }
    void jumpAngle() {
        if (angle == 0) return;
        if (angle >= 0x80) { angle += 2; if (angle > 255) angle = 0; }
        else { angle -= 2; if (angle < 0) angle = 0; }
    }

    // ---- suelo
    void slopeResistWalk() {
        if (((angle + 0x60) & 255) >= 0xC0) return;
        int d0 = (0x20 * sinv(angle)) >> 8;
        if (inertia == 0) return;
        if (inertia < 0) inertia = sh(inertia + d0);
        else if (d0 != 0) inertia = sh(inertia + d0);
    }
    void slopeResistRoll() {
        if (((angle + 0x60) & 255) >= 0xC0) return;
        int d0 = (0x50 * sinv(angle)) >> 8;
        if (inertia < 0) { if (d0 >= 0) d0 >>= 2; }
        else { if (d0 < 0) d0 >>= 2; }
        inertia = sh(inertia + d0);
    }
    void slopeRepel() {
        if (locktime != 0) { locktime--; return; }
        if ((((angle + 0x20) & 0xC0)) == 0) return;
        if (Math.abs(inertia) >= 0x280) return;
        inertia = 0; air = true; locktime = 30;
    }
    void move() {
        int top = 0x600, acc = 0xC, dec = 0x80;
        if (locktime == 0) {
            if ((hold & LF) != 0) moveLeft(acc, dec, top);
            if ((hold & RT) != 0) moveRight(acc, dec, top);
        }
        if ((hold & (LF | RT)) == 0 && inertia != 0) {         // Sonic_CheckDpadLetGo
            if (inertia > 0) inertia = Math.max(0, inertia - acc); else inertia = Math.min(0, inertia + acc);
        }
        angleSpeed();
    }
    void moveLeft(int acc, int dec, int top) {
        int d0 = inertia;
        if (d0 > 0) { d0 = d0 >= dec ? d0 - dec : -0x80; inertia = d0; }
        else { xflip = true; d0 -= acc; if (d0 <= -top) d0 = -top; inertia = d0; }
    }
    void moveRight(int acc, int dec, int top) {
        int d0 = inertia;
        if (d0 < 0) { d0 = d0 + dec >= 0 ? 0x80 : d0 + dec; inertia = d0; }
        else { xflip = false; d0 += acc; if (d0 >= top) d0 = top; inertia = d0; }
    }
    void angleSpeed() {
        xvel = sh((inertia * cosv(angle)) >> 8);
        yvel = sh((inertia * sinv(angle)) >> 8);
        wallSpeedAdjust();
    }
    void wallSpeedAdjust() {
        if (((angle + 0x40) & 0x80) != 0) return;
        if (inertia == 0) return;
        int d1 = inertia < 0 ? 0x40 : -0x40;
        int d0 = (angle + d1) & 255;
        int r = calcRoomAhead(d0);
        if (r >= 0) return;
        r <<= 8;
        int q = (d0 + 0x20) & 0xC0;
        if (q == 0) yvel = sh(yvel + r);
        else if (q == 0x40) { xvel = sh(xvel - r); inertia = 0; }
        else if (q == 0x80) yvel = sh(yvel - r);
        else { xvel = sh(xvel + r); inertia = 0; }
    }
    void roll() {
        if (Math.abs(inertia) < 0x80) return;
        if ((hold & (LF | RT)) != 0) return;
        if ((hold & DN) == 0) return;
        if (rolling) return;
        rolling = true; ow = 7; oh = 14; py += (19 - 14) << 16;
        if (inertia == 0) inertia = 0x200;
    }
    void rollSpeed() {
        int top = 0x600 * 2, acc = 0xC >> 1, dec = 0x80 >> 2;
        if (locktime == 0) {
            if ((hold & LF) != 0) { if (inertia > 0) inertia = inertia >= dec ? inertia - dec : -0x80; else xflip = true; }
            if ((hold & RT) != 0) { if (inertia < 0) inertia = inertia + dec >= 0 ? 0x80 : inertia + dec; else xflip = false; }
        }
        if (inertia > 0) inertia = Math.max(0, inertia - acc);
        else if (inertia < 0) inertia = Math.min(0, inertia + acc);
        if (inertia == 0) { rolling = false; ow = 9; oh = 19; py -= (19 - 14) << 16; }
        int d0 = (inertia * sinv(angle)) >> 8, d1 = (inertia * cosv(angle)) >> 8;
        d0 = Math.max(-0x1000, Math.min(0x1000, d0)); d1 = Math.max(-0x1000, Math.min(0x1000, d1));
        yvel = sh(d0); xvel = sh(d1);
        wallSpeedAdjust();
    }
    void levelBound() {
        int bl = 0, br = lv.fgW * lv.chunkPx(), bb = lv.fgH * lv.chunkPx();
        if (lv.bounds != null && lv.bounds.length >= 4) { bl = lv.bounds[0]; br = lv.bounds[1]; bb = lv.bounds[3]; }
        long nx = ((long) px + ((long) xvel << 8)) >> 16;
        if (nx < bl + 16 || nx > br + 320 - 24) {
            px = (nx < bl + 16 ? bl + 16 : br + 320 - 24) << 16; xvel = 0; inertia = 0;
        }
        if ((py >> 16) > bb + SH) restart2();
    }
    void restart2() { boolean r = recording; int f = frameNo; restart(); frameNo = f; }

    // ---- aire → suelo (Sonic_Floor)
    void floor() {
        int d0a = (int) Math.round(Math.atan2(yvel, xvel) * 256 / (2 * Math.PI)) & 255;
        int q = (d0a - 0x20) & 0xC0;
        int[] r = new int[3];
        if (q == 0x40) floorLeft(); else if (q == 0x80) floorUp(); else if (q == 0xC0) floorRight(); else floorDown();
    }
    void floorDown() {
        int d;
        d = wallLeftQuick(); if (d < 0) { px -= d << 16; xvel = 0; }
        d = wallRightQuick(); if (d < 0) { px += d << 16; xvel = 0; }
        int[] o = findFloorFull();
        int d1 = o[0], d0 = o[1], d3 = o[2];
        if (d1 >= 0) return;
        int d2 = (-((yvel & 255) + 8)) & 255;
        boolean landed = (byte) d1 >= (byte) d2;
        if (!landed) { if ((byte) d0 < (byte) d2) return; }
        py += d1 << 16; angle = d3; resetOnFloor();
        int a = (d3 + 0x20) & 0x40;
        boolean steep = a != 0;
        boolean flat = false;
        if (!steep) { flat = ((d3 + 0x10) & 0x20) == 0; }
        if (flat) { yvel = 0; inertia = xvel; return; }
        if (steep) { xvel = 0; if (yvel > 0xFC0) yvel = 0xFC0; } else yvel >>= 1;
        inertia = yvel;
        if (d3 >= 0x80) inertia = -inertia;
    }
    void floorLeft() {
        int d = wallLeftQuick();
        if (d < 0) { px -= d << 16; xvel = 0; inertia = yvel; return; }
        int[] c = findCeilingFull();
        if (c[0] < 0) { py -= c[0] << 16; if (yvel < 0) yvel = 0; return; }
        if (yvel < 0) return;
        int[] o = findFloorFull();
        if (o[0] >= 0) return;
        py += o[0] << 16; angle = o[2]; resetOnFloor(); yvel = 0; inertia = xvel;
    }
    void floorUp() {
        int d = wallLeftQuick(); if (d < 0) { px -= d << 16; xvel = 0; }
        d = wallRightQuick(); if (d < 0) { px += d << 16; xvel = 0; }
        int[] c = findCeilingFull();
        if (c[0] >= 0) return;
        py -= c[0] << 16;
        if (((c[2] + 0x20) & 0x40) == 0) { yvel = 0; return; }
        angle = c[2]; resetOnFloor(); inertia = yvel; if (c[2] >= 0x80) inertia = -inertia;
    }
    void floorRight() {
        int d = wallRightQuick();
        if (d < 0) { px += d << 16; xvel = 0; inertia = yvel; return; }
        int[] c = findCeilingFull();
        if (c[0] < 0) { py -= c[0] << 16; if (yvel < 0) yvel = 0; return; }
        if (yvel < 0) return;
        int[] o = findFloorFull();
        if (o[0] >= 0) return;
        py += o[0] << 16; angle = o[2]; resetOnFloor(); yvel = 0; inertia = xvel;
    }
    void resetOnFloor() {
        air = false; rollJump = false;
        if (rolling) { rolling = false; ow = 9; oh = 19; py -= (19 - 14) << 16; }
        jumping = 0;
    }

    // ---- Sonic_AnglePos
    void anglePos() {
        int d0 = angle;
        if (((angle + 0x20) & 0x80) == 0) { if (d0 >= 0x80) d0 = (d0 + 1) & 255; d0 = (d0 + 0x1F) & 255; }
        else { if (d0 >= 0x80) d0 = (d0 - 1) & 255; d0 = (d0 + 0x20) & 255; }
        int q = d0 & 0xC0;
        ab[0] = ab[1] = 3;
        int a, b;
        if (q == 0) { a = findFloor(Y() + oh, X() + ow, 13, 0, 16, 0); b = findFloor(Y() + oh, X() - ow, 13, 0, 16, 1); }
        else if (q == 0x40) { a = findWall(Y() - ow, (X() - oh) ^ 15, 13, 0x800, -16, 0); b = findWall(Y() + ow, (X() - oh) ^ 15, 13, 0x800, -16, 1); }
        else if (q == 0x80) { a = findFloor((Y() - oh) ^ 15, X() + ow, 13, 0x1000, -16, 0); b = findFloor((Y() - oh) ^ 15, X() - ow, 13, 0x1000, -16, 1); }
        else { a = findWall(Y() - ow, X() + oh, 13, 0, 16, 0); b = findWall(Y() + ow, X() + oh, 13, 0, 16, 1); }
        // Sonic_Angle
        int d2 = ab[1], d1 = b;
        if (!(b <= a)) { d2 = ab[0]; d1 = a; }
        if ((d2 & 1) != 0) angle = (angle + 0x20) & 0xC0; else angle = d2 & 255;
        if (d1 == 0) return;
        boolean inAir = false;
        if (d1 > 0) { if (d1 > 14) inAir = true; }
        else if (d1 < -14) return;
        if (inAir) { air = true; return; }
        if (q == 0) py += d1 << 16;
        else if (q == 0x40) px -= d1 << 16;
        else if (q == 0x80) py -= d1 << 16;
        else px += d1 << 16;
    }

    // ------------------------------------------------------------------ sensores (FindFloor / FindWall)
    int tileWord(int x, int y) {
        int cp = lv.chunkPx();
        if (x < 0 || y < 0) return 0;
        int cx = x / cp, cy = y / cp;
        if (cx >= lv.fgW || cy >= lv.fgH) return 0;
        int ch = lv.cellChunk(lv.fg[cy * lv.fgW + cx]);
        if (ch < 0 || ch >= lv.numChunks()) return 0;
        int side = lv.chunkSide();
        return lv.chunks[ch * side * side + (((y % cp) >> 4) * side) + (((x % cp) >> 4))];
    }
    int tileOfBlock(int b) { return b >= 0 && b < index.length ? index[b] & 255 : 0; }
    int[] ab = new int[2];
    int d4;

    int findFloor(int d2, int d3, int d5, int d6, int a3, int k) {
        int w = tileWord(d3, d2); d4 = w;
        int d0 = w & 0x7FF;
        if (d0 != 0 && ((d4 >> d5) & 1) != 0) {
            int t = tileOfBlock(d0);
            if (t != 0) {
                ab[k] = angleMap[t] & 255; int d1 = d3;
                if ((d4 & 0x800) != 0) { d1 = ~d1; ab[k] = (-ab[k]) & 255; }
                if ((d4 & 0x1000) != 0) ab[k] = (-(ab[k] + 0x40) - 0x40) & 255;
                d1 &= 15;
                int h = heights[t * 16 + d1];
                d4 ^= d6; if ((d4 & 0x1000) != 0) h = -h;
                if (h != 0) {
                    if (h > 0) {
                        if (h != 16) return 15 - (h + (d2 & 15));
                    } else {
                        if (h + (d2 & 15) >= 0) return blankFloor(d2, d3, d5, d6, a3, k);
                    }
                    return findFloor2(d2 - a3, d3, d5, d6, k) - 0x10;
                }
            }
        }
        return blankFloor(d2, d3, d5, d6, a3, k);
    }
    int blankFloor(int d2, int d3, int d5, int d6, int a3, int k) { return findFloor2(d2 + a3, d3, d5, d6, k) + 0x10; }
    int findFloor2(int d2, int d3, int d5, int d6, int k) {
        int w = tileWord(d3, d2); int d4 = w;
        int d0 = w & 0x7FF;
        if (d0 != 0 && ((d4 >> d5) & 1) != 0) {
            int t = tileOfBlock(d0);
            if (t != 0) {
                ab[k] = angleMap[t] & 255; int d1 = d3;
                if ((d4 & 0x800) != 0) { d1 = ~d1; ab[k] = (-ab[k]) & 255; }
                if ((d4 & 0x1000) != 0) ab[k] = (-(ab[k] + 0x40) - 0x40) & 255;
                d1 &= 15;
                int h = heights[t * 16 + d1];
                d4 ^= d6; if ((d4 & 0x1000) != 0) h = -h;
                if (h != 0) {
                    if (h > 0) return 15 - (h + (d2 & 15));
                    int e = d2 & 15;
                    if (h + e < 0) return ~e;
                }
            }
        }
        return 15 - (d2 & 15);
    }
    int findWall(int d2, int d3, int d5, int d6, int a3, int k) {
        int w = tileWord(d3, d2); d4 = w;
        int d0 = w & 0x7FF;
        if (d0 != 0 && ((d4 >> d5) & 1) != 0) {
            int t = tileOfBlock(d0);
            if (t != 0) {
                ab[k] = angleMap[t] & 255; int d1 = d2;
                if ((d4 & 0x1000) != 0) { d1 = ~d1; ab[k] = (-(ab[k] + 0x40) - 0x40) & 255; }
                if ((d4 & 0x800) != 0) ab[k] = (-ab[k]) & 255;
                d1 &= 15;
                int h = rot[t * 16 + d1];
                d4 ^= d6; if ((d4 & 0x800) != 0) h = -h;
                if (h != 0) {
                    if (h > 0) {
                        if (h != 16) return 15 - (h + (d3 & 15));
                    } else {
                        if (h + (d3 & 15) >= 0) return findWall2(d2, d3 + a3, d5, d6, k) + 0x10;
                    }
                    return findWall2(d2, d3 - a3, d5, d6, k) - 0x10;
                }
            }
        }
        return findWall2(d2, d3 + a3, d5, d6, k) + 0x10;
    }
    int findWall2(int d2, int d3, int d5, int d6, int k) {
        int w = tileWord(d3, d2); int d4 = w;
        int d0 = w & 0x7FF;
        if (d0 != 0 && ((d4 >> d5) & 1) != 0) {
            int t = tileOfBlock(d0);
            if (t != 0) {
                ab[k] = angleMap[t] & 255; int d1 = d2;
                if ((d4 & 0x1000) != 0) { d1 = ~d1; ab[k] = (-(ab[k] + 0x40) - 0x40) & 255; }
                if ((d4 & 0x800) != 0) ab[k] = (-ab[k]) & 255;
                d1 &= 15;
                int h = rot[t * 16 + d1];
                d4 ^= d6; if ((d4 & 0x800) != 0) h = -h;
                if (h != 0) {
                    if (h > 0) return 15 - (h + (d3 & 15));
                    int e = d3 & 15;
                    if (h + e < 0) return ~e;
                }
            }
        }
        return 15 - (d3 & 15);
    }

    int X() { return px >> 16; }
    int Y() { return py >> 16; }
    int snapA(int a, int d2) { return (a & 1) != 0 ? d2 : a; }
    int[] smaller(int dA, int dB, int snapTo) {         // Sonic_FindSmaller: [distancia menor, la otra, ángulo]
        int ang = ab[1], d0 = dA, d1 = dB;
        if (d1 > d0) { ang = ab[0]; int t = d0; d0 = d1; d1 = t; }
        if ((ang & 1) != 0) ang = snapTo;
        return new int[]{d1, d0, ang & 255};
    }
    int[] findFloorFull() {
        int a = findFloor(Y() + oh, X() + ow, 13, 0, 16, 0);
        int b = findFloor(Y() + oh, X() - ow, 13, 0, 16, 1);
        return smaller(a, b, 0);
    }
    int[] findCeilingFull() {
        int a = findFloor((Y() - oh) ^ 15, X() + ow, 14, 0x1000, -16, 0);
        int b = findFloor((Y() - oh) ^ 15, X() - ow, 14, 0x1000, -16, 1);
        return smaller(a, b, 0x80);
    }
    int[] findWallRightFull() {
        int a = findWall(Y() - ow, X() + oh, 14, 0, 16, 0);
        int b = findWall(Y() + ow, X() + oh, 14, 0, 16, 1);
        return smaller(a, b, 0xC0);
    }
    int[] findWallLeftFull() {
        int a = findWall(Y() - ow, (X() - oh) ^ 15, 14, 0x800, -16, 0);
        int b = findWall(Y() + ow, (X() - oh) ^ 15, 14, 0x800, -16, 1);
        return smaller(a, b, 0x40);
    }
    int wallRightQuick() { return findWall(Y(), X() + 10, 14, 0, 16, 0); }
    int wallLeftQuick() { return findWall(Y(), (X() - 10) ^ 15, 14, 0x800, -16, 0); }
    int calcHeadroom(int d0) {
        ab[0] = ab[1] = d0;
        int q = (d0 + 0x20) & 0xC0;
        if (q == 0x40) return findWallLeftFull()[0];
        if (q == 0x80) return findCeilingFull()[0];
        if (q == 0xC0) return findWallRightFull()[0];
        return findFloorFull()[0];
    }
    /** Sonic_CalcRoomAhead: distancia a lo que hay delante según el ángulo de movimiento. */
    int calcRoomAhead(int d0) {
        int x = (int) (((long) px + ((long) xvel << 8)) >> 16), y = (int) (((long) py + ((long) yvel << 8)) >> 16);
        ab[0] = ab[1] = d0;
        int d1 = d0, e;
        if (((d0 + 0x20) & 0x80) == 0) { e = d1; if (e >= 0x80) e = (e + 1) & 255; e = (e + 0x1F) & 255; }
        else { e = d1; if (e >= 0x80) e = (e - 1) & 255; e = (e + 0x20) & 255; }
        int q = e & 0xC0;
        if (q == 0) return findFloor(y + 10, x, 14, 0, 16, 0);
        if (q == 0x80) return findFloor((y - 10) ^ 15, x, 14, 0x1000, -16, 0);
        int yy = y; if ((d1 & 0x38) == 0) yy += 8;
        if (q == 0x40) return findWall(yy, (x - 10) ^ 15, 14, 0x800, -16, 0);
        return findWall(yy, x + 10, 14, 0, 16, 0);
    }

    // ------------------------------------------------------------------ dibujo
    int[] blockPixels(int w) {
        int key = (w & 0x3FF) | (w & 0x1800) << 4;
        int[] p = blockCache.get(key);
        if (p == null) {
            p = new int[256];
            rn.drawBlock(w & lv.blockMask(), p, 16, 0, 0, (w & lv.chunkFlipXMask()) != 0, (w & lv.chunkFlipYMask()) != 0);
            blockCache.put(key, p);
        }
        return p;
    }
    void render() {
        int bg = 0xFF000000 | rn.pal[0][0];
        java.util.Arrays.fill(buf, bg);
        for (int by = camY >> 4; by <= (camY + SH - 1) >> 4; by++)
            for (int bx = camX >> 4; bx <= (camX + SW - 1) >> 4; bx++) {
                int w = tileWord(bx * 16, by * 16);
                if ((w & 0x7FF) == 0 && (w & 0x7FF) == 0) { if (w == 0) continue; }
                int[] p = blockPixels(w);
                for (int y = 0; y < 16; y++) {
                    int sy = by * 16 + y - camY; if (sy < 0 || sy >= SH) continue;
                    for (int x = 0; x < 16; x++) {
                        int sx = bx * 16 + x - camX; if (sx < 0 || sx >= SW) continue;
                        int c = p[y * 16 + x]; if (c != 0) buf[sy * SW + sx] = c;
                    }
                }
            }
        frame.setPixels(buf, 0, SW, 0, 0, SW, SH);
    }

    final class GameView extends View {
        final Paint p = new Paint();
        final RectF[] btns = new RectF[8];
        GameView(android.content.Context c) { super(c); }
        float scale, ox, oy;
        @Override protected void onDraw(Canvas cv) {
            cv.drawColor(0xFF000000);
            try { render(); } catch (Exception e) { }
            scale = Math.min(getWidth() / (float) SW, getHeight() / (float) SH);
            ox = (getWidth() - SW * scale) / 2f; oy = 0;
            p.setFilterBitmap(false);
            cv.drawBitmap(frame, null, new RectF(ox, oy, ox + SW * scale, oy + SH * scale), p);
            // Sonic
            int sx = (px >> 16) - camX, sy = (py >> 16) - camY;
            float cx = ox + sx * scale, cyy = oy + sy * scale;
            if (rolling || air && jumping != 0) {
                p.setStyle(Paint.Style.FILL); p.setColor(0xFF2040C0);
                cv.drawCircle(cx, cyy, 13 * scale, p);
                p.setColor(0xFFFFFFFF); cv.drawCircle(cx + (xflip ? -4 : 4) * scale, cyy - 3 * scale, 3 * scale, p);
            } else {
                float bw = sonic.getWidth() * scale, bh = sonic.getHeight() * scale;
                float left = cx - bw / 2, top = cyy + 19 * scale - bh;
                cv.save();
                if (xflip) cv.scale(-1, 1, cx, cyy);
                cv.drawBitmap(sonic, null, new RectF(left, top, left + bw, top + bh), p);
                cv.restore();
            }
            // estado
            p.setColor(0xFFFFFFFF); p.setTextSize(24 * getResources().getDisplayMetrics().density / 2.6f);
            String st = (recording ? "● GRABANDO " : playing ? "▶ DEMO " : "") + "x=" + (px >> 16) + " y=" + (py >> 16) + " vel=" + inertia + " áng=" + angle + (air ? " aire" : "");
            cv.drawText(st, 8, getHeight() - 8, p);
            drawPad(cv);
        }
        void drawPad(Canvas cv) {
            float w = getWidth(), h = getHeight(), r = Math.min(w, h) * 0.09f;
            float[][] c = {{r * 2.2f, h - r * 4.6f}, {r * 2.2f, h - r * 1.6f}, {r * 0.9f, h - r * 3.1f}, {r * 3.5f, h - r * 3.1f},
                           {w - r * 4.4f, h - r * 1.6f}, {w - r * 2.9f, h - r * 2.3f}, {w - r * 1.4f, h - r * 1.6f}};
            int[] id = {UP, DN, LF, RT, BB, CC, AA};
            String[] nm = {"↑", "↓", "←", "→", "B", "C", "A"};
            for (int i = 0; i < 7; i++) {
                btns[i] = new RectF(c[i][0] - r, c[i][1] - r, c[i][0] + r, c[i][1] + r);
                p.setStyle(Paint.Style.FILL);
                p.setColor((hold & id[i]) != 0 ? 0x88FFFFFF : 0x44FFFFFF);
                cv.drawCircle(c[i][0], c[i][1], r, p);
                p.setColor(0xFFFFFFFF); p.setTextSize(r * 0.9f); p.setTextAlign(Paint.Align.CENTER);
                cv.drawText(nm[i], c[i][0], c[i][1] + r * 0.3f, p);
                p.setTextAlign(Paint.Align.LEFT);
            }
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            int[] id = {UP, DN, LF, RT, BB, CC, AA};
            int act = e.getActionMasked();
            java.util.Arrays.fill(pad, 0);
            if (act != MotionEvent.ACTION_UP && act != MotionEvent.ACTION_CANCEL) {
                for (int i = 0; i < e.getPointerCount(); i++) {
                    if (act == MotionEvent.ACTION_POINTER_UP && i == e.getActionIndex()) continue;
                    float x = e.getX(i), y = e.getY(i);
                    for (int k = 0; k < 7; k++) if (btns[k] != null && btns[k].contains(x, y)) for (int bit = 0; bit < 8; bit++) if ((id[k] >> bit & 1) != 0) pad[bit] = 1;
                }
            }
            return true;
        }
    }

    // ------------------------------------------------------------------ archivos
    void open() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("*/*");
        startActivityForResult(i, REQ_OPEN);
    }
    void save(int req, String name) {
        if (recording) stopRec();
        byte[] d = recBytes.size() > 0 ? recBytes.toByteArray() : demo;
        if (d.length < 2) { toast("No hay demo grabada"); return; }
        if (req == REQ_SAVE_BIN) outBytes = d;
        else outBytes = asm(d).getBytes();
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, name);
        startActivityForResult(i, req);
    }
    /** Texto en el formato del desensamblado de S1: demoinput RC, $62 */
    static String asm(byte[] d) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i + 1 < d.length; i += 2) {
            int b = d[i] & 255, n = (d[i + 1] & 255) + 1;
            String s = "";
            if ((b & UP) != 0) s += "U"; if ((b & DN) != 0) s += "D"; if ((b & LF) != 0) s += "L"; if ((b & RT) != 0) s += "R";
            if ((b & AA) != 0) s += "A"; if ((b & BB) != 0) s += "B"; if ((b & CC) != 0) s += "C"; if ((b & ST) != 0) s += "S";
            sb.append("\tdemoinput ").append(s).append(",\t").append(n < 10 ? String.valueOf(n) : "$" + Integer.toHexString(n).toUpperCase()).append("\n");
        }
        return sb.toString();
    }
    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        try {
            if (req == REQ_OPEN) {
                InputStream in = getContentResolver().openInputStream(u);
                ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] t = new byte[4096]; int n;
                while ((n = in.read(t)) > 0) o.write(t, 0, n);
                in.close(); demo = o.toByteArray(); recBytes.reset();
                toast("Demo abierta: " + demo.length / 2 + " pares"); playDemo();
            } else {
                java.io.OutputStream os = getContentResolver().openOutputStream(u);
                os.write(outBytes); os.close(); toast("Guardado");
            }
        } catch (Exception e) { toast("Error: " + e.getMessage()); }
    }
}
