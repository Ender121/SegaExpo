package io.github.ender121.smpsplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Process;
import android.text.InputType;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Compositor SMPS: piano roll por canal (FM1-5, PSG1-3), reproducción con el motor SMPS y exportación a .bin y .asm. */
public class CompositorActivity extends Activity {
    private static final int REQ_ASM = 1, REQ_BIN = 2, REQ_OUT_ASM = 3, REQ_SONG = 4, REQ_MIDI_IN = 5, REQ_MIDI_OUT = 6, REQ_DIR = 7, REQ_OUT_SCD = 8;
    private final SmpsSong song = new SmpsSong();
    private PianoRollView roll;
    private Spinner inst;
    private TextView info;
    private SeekBar volBar;
    private EditText bpm;
    private Button playBtn;
    private volatile boolean running;
    private Thread audio;
    private final Handler ui = new Handler();
    private long startNanos;
    private double stepFrames = 6;
    private final Button[] chBtn = new Button[SmpsSong.CH];
    private boolean updating;
    private Spinner stepsSpin;
    private Button loopBtn;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        int sr = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC);
        if (sr < 8000) sr = 48000;
        Native.picoClose();
        Native.init(sr);
        buildUi();
        refreshInst();
    }

    private Button btn(String t, View.OnClickListener l) {
        Button x = new Button(this);
        x.setText(t);
        x.setAllCaps(false);
        x.setMinWidth(0); x.setMinimumWidth(0);
        x.setOnClickListener(l);
        return x;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF1E1E24);

        LinearLayout r1 = new LinearLayout(this);
        r1.addView(btn("Cargar canción", new View.OnClickListener() { public void onClick(View v) { pick(REQ_SONG); } }), new LinearLayout.LayoutParams(0, -2, 1f));
        r1.addView(btn("Cargar driver .asm", new View.OnClickListener() { public void onClick(View v) { pick(REQ_ASM); } }), new LinearLayout.LayoutParams(0, -2, 1f));
        r1.addView(btn("Exportar .bin", new View.OnClickListener() { public void onClick(View v) { save(REQ_BIN, "cancion.bin"); } }), new LinearLayout.LayoutParams(0, -2, 1f));
        r1.addView(btn("Exportar .asm", new View.OnClickListener() { public void onClick(View v) { save(REQ_OUT_ASM, "cancion_" + new java.text.SimpleDateFormat("HHmmss", java.util.Locale.US).format(new java.util.Date()) + ".asm"); } }), new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(r1);

        LinearLayout r1b = new LinearLayout(this);
        r1b.addView(btn("Instrumentos de carpeta", new View.OnClickListener() { public void onClick(View v) {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            startActivityForResult(i, REQ_DIR);
        } }), new LinearLayout.LayoutParams(0, -2, 1f));
        r1b.addView(btn("Importar MIDI", new View.OnClickListener() { public void onClick(View v) { pick(REQ_MIDI_IN); } }), new LinearLayout.LayoutParams(0, -2, 1f));
        r1b.addView(btn("Exportar MIDI", new View.OnClickListener() { public void onClick(View v) { save(REQ_MIDI_OUT, "cancion.mid"); } }), new LinearLayout.LayoutParams(0, -2, 1f));
        r1b.addView(btn("SFX Sonic CD (.asm)", new View.OnClickListener() { public void onClick(View v) { save(REQ_OUT_SCD, "sfx_scd_" + new java.text.SimpleDateFormat("HHmmss", java.util.Locale.US).format(new java.util.Date()) + ".asm"); } }), new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(r1b);

        LinearLayout r2 = new LinearLayout(this);
        r2.setGravity(android.view.Gravity.CENTER_VERTICAL);
        playBtn = btn("▶ Reproducir", new View.OnClickListener() { public void onClick(View v) { toggle(); } });
        r2.addView(playBtn, new LinearLayout.LayoutParams(0, -2, 2f));
        TextView lb = label("BPM");
        r2.addView(lb);
        bpm = new EditText(this);
        bpm.setInputType(InputType.TYPE_CLASS_NUMBER);
        bpm.setText("120");
        bpm.setTextColor(0xFFFFFFFF);
        bpm.setSingleLine(true);
        bpm.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            public void onFocusChange(View v, boolean f) { if (!f) applyBpm(); }
        });
        r2.addView(bpm, new LinearLayout.LayoutParams(0, -2, 1f));
        r2.addView(label(" Pasos"));
        final Spinner st = spinner(new String[] {"16", "32", "64", "128", "256", "512", "1024", "2048"}, 2);
        stepsSpin = st;
        st.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                song.steps = 16 << pos;
                roll.invalidate();
            }
            public void onNothingSelected(AdapterView<?> p) {}
        });
        r2.addView(st, new LinearLayout.LayoutParams(0, -2, 1.3f));
        r2.addView(label(" Nota"));
        final int[] lens = {1, 2, 3, 4, 6, 8, 12, 16};
        Spinner ln = spinner(new String[] {"1/16", "2", "3", "4 (1/4)", "6", "8", "12", "16 (1c)"}, 1);
        ln.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { roll.len = lens[pos]; }
            public void onNothingSelected(AdapterView<?> p) {}
        });
        r2.addView(ln, new LinearLayout.LayoutParams(0, -2, 1.6f));
        root.addView(r2);

        LinearLayout r3 = new LinearLayout(this);
        r3.setGravity(android.view.Gravity.CENTER_VERTICAL);
        r3.addView(btn("Zoom −", new View.OnClickListener() { public void onClick(View v) { roll.zoom(1 / 1.3f); } }), new LinearLayout.LayoutParams(0, -2, 1f));
        r3.addView(btn("Zoom +", new View.OnClickListener() { public void onClick(View v) { roll.zoom(1.3f); } }), new LinearLayout.LayoutParams(0, -2, 1f));
        final Button mv = btn("Dibujar", null);
        mv.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { roll.pan = !roll.pan; mv.setText(roll.pan ? "Mover" : "Dibujar"); }
        });
        r3.addView(mv, new LinearLayout.LayoutParams(0, -2, 1f));
        final Button lp = btn("Bucle: sí", null);
        loopBtn = lp;
        lp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { song.loop = !song.loop; lp.setText(song.loop ? "Bucle: sí" : "Bucle: no"); }
        });
        r3.addView(lp, new LinearLayout.LayoutParams(0, -2, 1f));
        final Button eng = btn(Native.engine() == 2 ? "Chips: PicoDrive" : "Chips: ymfm", null);
        eng.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                stop0();
                boolean toPico = Native.engine() != 2;
                String lib = getApplicationInfo().nativeLibraryDir + "/libsmpspico.so";
                if (Native.setEngine(toPico ? 2 : 0, lib) < 0) {
                    Toast.makeText(CompositorActivity.this, "Esta compilación no incluye PicoDrive (libsmpspico).", Toast.LENGTH_LONG).show();
                    return;
                }
                eng.setText(toPico ? "Chips: PicoDrive" : "Chips: ymfm");
                Toast.makeText(CompositorActivity.this, toPico ? "Suena con el YM2612 y el SN76489 de PicoDrive (se cierra la sesión de ROM de la pantalla principal)." : "Suena con ymfm.", Toast.LENGTH_SHORT).show();
            }
        });
        r3.addView(eng, new LinearLayout.LayoutParams(0, -2, 1.3f));
        r3.addView(btn("Borrar canal", new View.OnClickListener() {
            public void onClick(View v) { song.notes[roll.ch].clear(); roll.invalidate(); }
        }), new LinearLayout.LayoutParams(0, -2, 1.2f));
        root.addView(r3);

        HorizontalScrollView hs = new HorizontalScrollView(this);
        LinearLayout chs = new LinearLayout(this);
        for (int i = 0; i < SmpsSong.CH; i++) {
            final int c = i;
            chBtn[i] = btn(SmpsSong.NAMES[i], new View.OnClickListener() { public void onClick(View v) { selectChannel(c); } });
            chs.addView(chBtn[i], new LinearLayout.LayoutParams(-2, -2));
        }
        hs.addView(chs);
        root.addView(hs);

        LinearLayout r4 = new LinearLayout(this);
        r4.setGravity(android.view.Gravity.CENTER_VERTICAL);
        r4.addView(label("Instrumento"));
        inst = new Spinner(this);
        r4.addView(inst, new LinearLayout.LayoutParams(0, -2, 2f));
        r4.addView(label(" Vol"));
        volBar = new SeekBar(this);
        volBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int v, boolean user) { if (user) { song.vol[roll.ch] = v; } }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        r4.addView(volBar, new LinearLayout.LayoutParams(0, -2, 2f));
        root.addView(r4);

        info = label("Toca la rejilla para poner/quitar notas (suenan con el instrumento del canal; también al tocar una tecla). Arrastra el borde de una nota para alargarla. «Cargar driver .asm» acepta el driver, _smps2asm_inc.asm y canciones .asm; «Instrumentos de carpeta» lee todos los .asm de una carpeta (por ejemplo sound/music).");
        info.setTextSize(11);
        root.addView(info);

        roll = new PianoRollView(this, song);
        roll.listener = new PianoRollView.Listener() { public void preview(int ch, int pitch) { CompositorActivity.this.preview(ch, pitch); } };
        root.addView(roll, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
        selectChannel(0);
    }

    private TextView label(String t) {
        TextView x = new TextView(this);
        x.setText(t);
        x.setTextColor(0xFFCCCCDD);
        return x;
    }

    private Spinner spinner(String[] items, int sel) {
        Spinner s = new Spinner(this);
        ArrayAdapter<String> a = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(a);
        s.setSelection(sel);
        return s;
    }

    private void selectChannel(int c) {
        roll.ch = c;
        for (int i = 0; i < SmpsSong.CH; i++) chBtn[i].setAlpha(i == c ? 1f : 0.55f);
        roll.scrollToChannel();
        refreshInst();
        volBar.setMax(SmpsSong.isFm(c) ? 127 : 15);
        volBar.setEnabled(c != SmpsSong.DRUM);
        volBar.setProgress(song.vol[c]);
    }

    private void refreshInst() {
        updating = true;
        final int c = roll.ch;
        String[] items;
        if (c == SmpsSong.DRUM) {
            items = new String[] {"Muestras DAC (FM6)"};
        } else if (SmpsSong.isFm(c)) {
            items = new String[song.voices.size()];
            for (int i = 0; i < items.length; i++) items[i] = String.format("%02X  %s", i, song.voices.get(i).name);
        } else {
            items = new String[9];
            for (int i = 0; i < 9; i++) items[i] = "Envolvente " + (i + 1);
        }
        ArrayAdapter<String> a = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        inst.setAdapter(a);
        inst.setSelection(c == SmpsSong.DRUM ? 0 : SmpsSong.isFm(c) ? Math.min(song.voice[c], items.length - 1) : song.env[song.envIdx(c)] - 1);
        inst.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (updating) { updating = false; return; }
                if (roll.ch == SmpsSong.DRUM) return;
                if (SmpsSong.isFm(roll.ch)) song.voice[roll.ch] = pos; else song.env[song.envIdx(roll.ch)] = pos + 1;
            }
            public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    private void applyBpm() {
        try { song.bpm = Math.max(30, Math.min(400, Integer.parseInt(bpm.getText().toString().trim()))); } catch (NumberFormatException e) { song.bpm = 120; }
        bpm.setText(String.valueOf(song.bpm));
    }

    /* ---------- reproducción ---------- */

    private volatile boolean playing;           // reproduciendo la canción completa (cursor y botón)

    private void toggle() {
        if (playing) { stop(); return; }
        applyBpm();
        bpm.clearFocus();
        byte[] d = song.toBinary();
        warnDropped();
        if (Native.loadSong(d) != 0) { Toast.makeText(this, "No se pudo cargar la canción.", Toast.LENGTH_SHORT).show(); return; }
        stepFrames = song.actualFramesPerStep();
        playing = true;
        playBtn.setText("■ Detener");
        startNanos = System.nanoTime();
        startAudioThread();
        ui.post(tick);
    }

    /** Hace sonar una sola nota con el instrumento (y volumen) del canal, como al tocar una tecla en un piano roll. */
    private void preview(int ch, int pitch) {
        if (playing) stop();
        applyBpm();
        SmpsSong t = new SmpsSong();
        t.voices.clear();
        t.voices.addAll(song.voices);
        System.arraycopy(song.voice, 0, t.voice, 0, song.voice.length);
        System.arraycopy(song.vol, 0, t.vol, 0, song.vol.length);
        System.arraycopy(song.env, 0, t.env, 0, song.env.length);
        t.bpm = song.bpm;
        t.steps = 4;
        t.loop = false;
        t.put(ch, 0, 4, pitch);
        if (Native.loadSong(t.toBinary()) == 0) startAudioThread();
    }

    private void stop() {
        playing = false;
        running = false;
        playBtn.setText("▶ Reproducir");
        roll.play = -1;
        roll.invalidate();
    }

    private final Runnable tick = new Runnable() {
        public void run() {
            if (!playing) return;
            double frames = (System.nanoTime() - startNanos) / 1e9 * 60.0;
            double step = frames / stepFrames;
            roll.play = (float) (song.loop ? step % song.steps : Math.min(step, song.steps));
            roll.invalidate();
            ui.postDelayed(this, 33);
        }
    };

    private void startAudioThread() {
        if (running && audio != null && audio.isAlive()) return;     // ya hay un hilo de audio: toma la canción recién cargada
        if (audio != null && audio.isAlive()) { try { audio.join(300); } catch (InterruptedException ignored) {} }
        running = true;
        audio = new Thread(new Runnable() { public void run() { audioLoop(); } }, "composer-audio");
        audio.start();
    }

    private void audioLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        int sr = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC);
        if (sr < 8000) sr = 48000;
        final int frames = 1024;
        int min = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack track = new AudioTrack(AudioManager.STREAM_MUSIC, sr, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT, Math.max(min * 2, frames * 16), AudioTrack.MODE_STREAM);
        short[] buf = new short[frames * 2];
        int tail = 0;
        try {
            track.play();
            while (running) {
                Native.render(buf, frames);
                track.write(buf, 0, buf.length);
                if (Native.finished()) {
                    if (++tail > sr / frames) {                    // ~1 s de cola de release
                        running = false;
                        if (playing) runOnUiThread(new Runnable() { public void run() { stop(); } });
                        break;
                    }
                } else tail = 0;
            }
        } finally {
            try { track.stop(); } catch (IllegalStateException ignored) {}
            track.release();
        }
    }

    /* ---------- archivos ---------- */

    private void pick(int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        if (req == REQ_ASM) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);   // driver + varias canciones a la vez
        startActivityForResult(i, req);
    }

    private void save(int req, String name) {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, name);
        startActivityForResult(i, req);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        if (req == REQ_ASM) { loadAsmFiles(data); return; }
        if (req == REQ_DIR) { loadVoicesFromTree(data.getData()); return; }
        if (req == REQ_SONG) { loadSongFile(data.getData()); return; }
        if (req == REQ_MIDI_IN) { loadMidiFile(data.getData()); return; }
        if (data.getData() == null) return;
        Uri uri = data.getData();
        try {
            if (req == REQ_MIDI_OUT) {
                applyBpm();
                byte[] out = MidiIO.export(song);
                OutputStream os = getContentResolver().openOutputStream(uri);
                if (os == null) throw new Exception("no se pudo escribir");
                try { os.write(out); } finally { os.close(); }
                Toast.makeText(this, "MIDI guardado (" + out.length + " bytes)", Toast.LENGTH_SHORT).show();
            } else if (req == REQ_BIN || req == REQ_OUT_ASM || req == REQ_OUT_SCD) {
                applyBpm();
                song.scdSfx = req == REQ_OUT_SCD;
                byte[] out;
                try { out = req == REQ_BIN ? song.toBinary() : song.toAsm(asmLabel(uri)).getBytes("UTF-8"); } finally { song.scdSfx = false; }
                OutputStream os = getContentResolver().openOutputStream(uri);
                if (os == null) throw new Exception("no se pudo escribir");
                try { os.write(out); } finally { os.close(); }
                Toast.makeText(this, "Guardado (" + out.length + " bytes)", Toast.LENGTH_SHORT).show();
                warnDropped();
            }
        } catch (Exception e) {
            Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** Prefijo de las etiquetas del .asm: sale del nombre del archivo, para que dos canciones no repitan símbolos. */
    private String asmLabel(Uri uri) {
        String n = null;
        try {
            android.database.Cursor c = getContentResolver().query(uri, new String[] { android.provider.OpenableColumns.DISPLAY_NAME }, null, null, null);
            if (c != null) { try { if (c.moveToFirst()) n = c.getString(0); } finally { c.close(); } }
        } catch (Exception e) { /* se usa el nombre por defecto */ }
        if (n == null) n = "Cancion";
        n = n.replaceFirst("\\.[^.]*$", "").replaceAll("[^A-Za-z0-9_]", "_");
        if (n.isEmpty() || !Character.isLetter(n.charAt(0))) n = "Song_" + n;
        return n;
    }

    /** Carga una canción: .bin SMPS 68k (la exportada por la app o extraída de una ROM) o .asm de canción estilo smps2asm. */
    private void loadSongFile(Uri uri) {
        if (uri == null) return;
        String name = uri.getLastPathSegment();
        if (name == null) name = "cancion";
        int slash = name.lastIndexOf('/');
        if (slash >= 0) name = name.substring(slash + 1);
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) throw new Exception("no se pudo abrir");
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try {
                byte[] b = new byte[65536]; int n;
                while ((n = in.read(b)) > 0) { bo.write(b, 0, n); if (bo.size() > 8 << 20) throw new Exception("archivo demasiado grande"); }
            } finally { in.close(); }
            byte[] data = bo.toByteArray();
            boolean text = true;
            for (int i = 0; i < Math.min(data.length, 4096); i++) if (data[i] == 0) { text = false; break; }
            if (stop0()) { /* se detuvo la reproducción */ }
            SmpsSong backup = null;
            song.clear();
            String rep = text ? SmpsImport.loadAsm(song, bo.toString("UTF-8"), name) : SmpsImport.loadBin(song, data);
            if (rep == null) {
                new AlertDialog.Builder(this).setTitle("No se pudo cargar").setMessage(text
                        ? "No parece una canción .asm de smps2asm (faltan smpsHeaderStartSong y smpsHeaderFM/PSG). Para cargar instrumentos o el dialecto usa «Cargar driver .asm»."
                        : "No es un SMPS 68k válido. Las canciones Z80 (S2, S3, S&K) no se leen como .bin: carga su .asm de canción.")
                        .setPositiveButton("OK", null).show();
                return;
            }
            // reflejar los ajustes en la interfaz
            bpm.setText(String.valueOf(song.bpm));
            int idx = 0;
            while ((16 << idx) < song.steps && idx < 7) idx++;
            updating = false;
            stepsSpin.setSelection(idx);
            song.steps = 16 << idx;
            loopBtn.setText(song.loop ? "Bucle: sí" : "Bucle: no");
            selectChannel(roll.ch);
            roll.scrollToChannel();
            roll.invalidate();
            info.setText("Canción cargada: " + name);
            new AlertDialog.Builder(this).setTitle("Canción cargada").setMessage(rep.trim()).setPositiveButton("OK", null).show();
        } catch (Exception e) {
            Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** Importa un .mid (SMF 0/1, multipista) sustituyendo la canción actual. */
    private void loadMidiFile(Uri uri) {
        if (uri == null) return;
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) throw new Exception("no se pudo abrir");
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try {
                byte[] b = new byte[65536]; int n;
                while ((n = in.read(b)) > 0) { bo.write(b, 0, n); if (bo.size() > 8 << 20) throw new Exception("archivo demasiado grande"); }
            } finally { in.close(); }
            stop0();
            String rep = MidiIO.importMidi(song, bo.toByteArray());
            if (rep == null) {
                new AlertDialog.Builder(this).setTitle("No se pudo importar").setMessage("No es un MIDI estándar (.mid, formato 0 o 1 con tiempo en pulsos por negra).")
                        .setPositiveButton("OK", null).show();
                return;
            }
            bpm.setText(String.valueOf(song.bpm));
            int idx = 0;
            while ((16 << idx) < song.steps && idx < 7) idx++;
            stepsSpin.setSelection(idx);
            song.steps = 16 << idx;
            loopBtn.setText(song.loop ? "Bucle: sí" : "Bucle: no");
            selectChannel(roll.ch);
            roll.scrollToChannel();
            roll.invalidate();
            info.setText("MIDI importado");
            new AlertDialog.Builder(this).setTitle("MIDI importado").setMessage(rep.trim()).setPositiveButton("OK", null).show();
        } catch (Exception e) {
            Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private boolean stop0() {
        if (playing) { stop(); return true; }
        return false;
    }

    /** Carga los instrumentos de todos los .asm de una carpeta (y subcarpetas), por ejemplo sound/music y sound/sfx. */
    private void loadVoicesFromTree(final Uri tree) {
        if (tree == null) return;
        info.setText("Leyendo la carpeta…");
        new Thread(new Runnable() { public void run() {
            final int[] cnt = new int[3];       // archivos, instrumentos nuevos, repetidos aprox.
            final StringBuilder err = new StringBuilder();
            try {
                String rootId = android.provider.DocumentsContract.getTreeDocumentId(tree);
                walkTree(tree, rootId, 0, cnt, err);
            } catch (Exception e) { err.append("Error: ").append(e.getMessage()).append('\n'); }
            runOnUiThread(new Runnable() { public void run() {
                refreshInst();
                String m = cnt[0] + " archivos .asm leídos, " + cnt[1] + " instrumentos nuevos (total " + song.voices.size() + ").";
                info.setText(m);
                new AlertDialog.Builder(CompositorActivity.this).setTitle("Instrumentos de la carpeta").setMessage(m + (err.length() > 0 ? "\n\n" + err : "")).setPositiveButton("OK", null).show();
            } });
        } }).start();
    }

    private void walkTree(Uri tree, String docId, int depth, int[] cnt, StringBuilder err) throws Exception {
        if (depth > 4 || cnt[0] > 600) return;
        Uri kids = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        java.util.List<String[]> list = new java.util.ArrayList<String[]>();
        android.database.Cursor c = getContentResolver().query(kids, new String[] {
            android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE }, null, null, null);
        try { while (c != null && c.moveToNext()) list.add(new String[] {c.getString(0), c.getString(1), c.getString(2)}); }
        finally { if (c != null) c.close(); }
        for (String[] d : list) {
            if (android.provider.DocumentsContract.Document.MIME_TYPE_DIR.equals(d[2])) { walkTree(tree, d[0], depth + 1, cnt, err); continue; }
            if (!d[1].toLowerCase(java.util.Locale.US).endsWith(".asm")) continue;
            try {
                Uri u = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, d[0]);
                InputStream in = getContentResolver().openInputStream(u);
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                try { byte[] b = new byte[65536]; int n; while ((n = in.read(b)) > 0) bo.write(b, 0, n); } finally { in.close(); }
                int before = song.voices.size();
                song.loadDriverAsm(bo.toString("UTF-8"), d[1]);
                cnt[0]++; cnt[1] += song.voices.size() - before;
            } catch (Exception e) { err.append(d[1]).append(": ").append(e.getMessage()).append('\n'); }
        }
    }

    private void loadAsmFiles(Intent data) {
        java.util.List<Uri> uris = new java.util.ArrayList<Uri>();
        if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        StringBuilder all = new StringBuilder();
        for (Uri uri : uris) {
            String name = uri.getLastPathSegment();
            if (name == null) name = "archivo.asm";
            int slash = name.lastIndexOf('/');
            if (slash >= 0) name = name.substring(slash + 1);
            try {
                InputStream in = getContentResolver().openInputStream(uri);
                if (in == null) throw new Exception("no se pudo abrir");
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                try {
                    byte[] b = new byte[65536]; int n;
                    while ((n = in.read(b)) > 0) { bo.write(b, 0, n); if (bo.size() > 16 << 20) throw new Exception("archivo demasiado grande"); }
                } finally { in.close(); }
                String text = bo.toString("UTF-8");
                if (text.indexOf('\u0000') >= 0) throw new Exception("no parece un archivo de texto (.asm)");
                all.append(song.loadDriverAsm(text, name)).append("\n");
            } catch (Exception e) {
                all.append("Archivo: ").append(name).append("\nError: ").append(e.getMessage()).append("\n\n");
            }
        }
        refreshInst();
        info.setText("Driver cargado: " + (song.driverName.length() > 0 ? song.driverName : "(sin dialecto)") + ", instrumentos: " + song.voices.size());
        new AlertDialog.Builder(this).setTitle("Driver .asm").setMessage(all.toString().trim()
                + "\n\nEl .asm que exportes usa las macros de ese dialecto (smpsHeaderStartSong, smpsHeaderFM, smpsSetvoice, smpsVc…): ensámblalo junto con su _smps2asm_inc.asm.")
                .setPositiveButton("OK", null).show();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stop();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        running = false;
        if (Native.engine() == 2) Native.setEngine(0, null);   // la pantalla principal y la ROM usan el motor por defecto
    }

    /** Avisa si hay más notas simultáneas que canales libres para repartirlas. */
    private void warnDropped() {
        if (song.lastDropped > 0)
            Toast.makeText(this, song.lastDropped + " notas simultáneas no caben: faltan canales libres (FM o PSG) donde repartirlas.", Toast.LENGTH_LONG).show();
    }
}
