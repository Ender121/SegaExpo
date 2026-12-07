package io.github.ender121.smpsplayer;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** Emulador tradicional: carga una ROM, la ejecuta con PicoDrive (video + audio + mando táctil). */
public class EmuActivity extends Activity {
    private static final int REQ_ROM = 1;
    private static final int UP = 1, DOWN = 2, LEFT = 4, RIGHT = 8, B = 0x10, C = 0x20, A = 0x40, START = 0x80;

    private ImageView screen;
    private TextView status;
    private Bitmap bmp;
    private final int[] pix = new int[320 * 240];
    private volatile boolean running, ready;
    private volatile int pad;
    private Thread audioThread, videoThread;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);

        screen = new ImageView(this);
        screen.setScaleType(ImageView.ScaleType.FIT_CENTER);
        root.addView(screen, new FrameLayout.LayoutParams(-1, -1));

        status = new TextView(this);
        status.setTextColor(0xFFFFFFFF);
        status.setGravity(Gravity.CENTER);
        status.setText("Pulsa «Cargar ROM» para empezar.");
        root.addView(status, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));

        Button vram = new Button(this);
        vram.setText("Inspeccionar VRAM");
        vram.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!ready) { status.setText("Primero carga una ROM."); return; }
                startActivity(new Intent(EmuActivity.this, VramActivity.class));
            }
        });
        root.addView(vram, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));

        Button load = new Button(this);
        load.setText("Cargar ROM");
        load.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                startActivityForResult(i, REQ_ROM);
            }
        });
        root.addView(load, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));

        // Cruceta (abajo a la izquierda) y botones (abajo a la derecha)
        int u = Math.round(48 * getResources().getDisplayMetrics().density);
        addPad(root, "▲", UP, u, Gravity.BOTTOM | Gravity.START, u, 2 * u);
        addPad(root, "▼", DOWN, u, Gravity.BOTTOM | Gravity.START, u, 0);
        addPad(root, "◀", LEFT, u, Gravity.BOTTOM | Gravity.START, 0, u);
        addPad(root, "▶", RIGHT, u, Gravity.BOTTOM | Gravity.START, 2 * u, u);
        addPad(root, "A", A, u, Gravity.BOTTOM | Gravity.END, 2 * u, u / 2);
        addPad(root, "B", B, u, Gravity.BOTTOM | Gravity.END, u, u);
        addPad(root, "C", C, u, Gravity.BOTTOM | Gravity.END, 0, u * 3 / 2);
        addPad(root, "START", START, u, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, 0);
        setContentView(root);
        final String autoRom = getIntent().getStringExtra("rom");
        if (autoRom != null) {
            root.post(new Runnable() { public void run() {
                try { openRom(Uri.fromFile(new File(autoRom))); } catch (Exception e) { status.setText("Error: " + e.getMessage()); }
            } });
        }
    }

    private void addPad(FrameLayout root, String label, final int bit, int size, int gravity, int mx, int my) {
        Button bt = new Button(this);
        bt.setText(label);
        bt.setAlpha(0.45f);
        bt.setPadding(0, 0, 0, 0);
        bt.setMinWidth(0);
        bt.setMinimumWidth(0);
        bt.setMinHeight(0);
        bt.setMinimumHeight(0);
        bt.setAllCaps(false);
        bt.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) { pad |= bit; Native.picoPad(pad); }
                else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) { pad &= ~bit; Native.picoPad(pad); }
                return true;
            }
        });
        int w = bit == START ? size * 2 : size;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, size, gravity);
        boolean right = (gravity & Gravity.END) != 0;
        if (right) lp.rightMargin = mx; else if ((gravity & Gravity.START) != 0) lp.leftMargin = mx;
        lp.bottomMargin = my;
        root.addView(bt, lp);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_ROM || res != RESULT_OK || data == null || data.getData() == null) return;
        try {
            openRom(data.getData());
        } catch (Exception e) {
            status.setText("Error: " + e.getMessage());
        }
    }

    private void openRom(Uri uri) throws Exception {
        stopThreads();
        ready = false;
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("no se pudo abrir el archivo");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) { bo.write(buf, 0, n); if (bo.size() > 16 << 20) throw new Exception("archivo demasiado grande"); }
        } finally { in.close(); }
        byte[] data = bo.toByteArray();
        SpriteSession.setRom(data);               // si es otra ROM se descartan las ediciones; si es la misma se reaplican
        File f = new File(getCacheDir(), "pico_rom.bin");
        FileOutputStream fo = new FileOutputStream(f);
        try { fo.write(data); } finally { fo.close(); }
        status.setText("Arrancando la consola…");
        status.setVisibility(View.VISIBLE);
        int sr = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC);
        if (sr < 8000) sr = 48000;
        final int rate = sr;
        final String lib = getApplicationInfo().nativeLibraryDir + "/libsmpspico.so";
        final String path = f.getAbsolutePath();
        new Thread(new Runnable() {
            public void run() {
                final int rc = Native.picoOpen(lib, path, rate, -1, -1);   // -1: modo emulador
                runOnUiThread(new Runnable() { public void run() { opened(rc); } });
            }
        }, "emu-boot").start();
    }

    private void opened(int rc) {
        if (rc == -2) { status.setText("Esta compilación no incluye PicoDrive (libsmpspico)."); return; }
        if (rc < 0) { status.setText("PicoDrive no pudo abrir esa ROM."); return; }
        status.setVisibility(View.GONE);
        pad = 0;
        SpriteSession.reapply();
        ready = true;
        startThreads();
    }

    private void startThreads() {
        running = true;
        audioThread = new Thread(new Runnable() { public void run() { audioLoop(); } }, "emu-audio");
        audioThread.start();
        videoThread = new Thread(new Runnable() { public void run() { videoLoop(); } }, "emu-video");
        videoThread.start();
    }

    private void stopThreads() {
        running = false;
        try { if (audioThread != null) audioThread.join(500); } catch (InterruptedException ignored) {}
        try { if (videoThread != null) videoThread.join(500); } catch (InterruptedException ignored) {}
    }

    /** El audio marca el ritmo: cada bloque de render ejecuta cuadros de la consola. */
    private void audioLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        int sr = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC);
        if (sr < 8000) sr = 48000;
        final int frames = 1024;
        int min = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack track = new AudioTrack(AudioManager.STREAM_MUSIC, sr, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT, Math.max(min * 2, frames * 16), AudioTrack.MODE_STREAM);
        short[] buf = new short[frames * 2];
        try {
            track.play();
            while (running) {
                Native.render(buf, frames);
                track.write(buf, 0, buf.length);
            }
        } finally {
            try { track.stop(); } catch (IllegalStateException ignored) {}
            track.release();
        }
    }

    /** Muestra el último cuadro unas 60 veces por segundo. */
    private void videoLoop() {
        while (running) {
            int r = Native.picoFrame(pix);
            if (r > 0) {
                final int w = r >> 16, h = r & 0xFFFF;
                if (bmp == null || bmp.getWidth() != w || bmp.getHeight() != h)
                    bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                bmp.setPixels(pix, 0, w, 0, 0, w, h);
                final Bitmap shown = bmp;
                runOnUiThread(new Runnable() { public void run() { screen.setImageBitmap(shown); } });
            }
            try { Thread.sleep(16); } catch (InterruptedException e) { break; }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (ready) stopThreads();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ready && !running) startThreads();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopThreads();
        Native.picoClose();
    }
}
