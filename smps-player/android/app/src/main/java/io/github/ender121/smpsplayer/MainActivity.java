package io.github.ender121.smpsplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

public class MainActivity extends Activity {
    private static final int REQ_OPEN = 1, REQ_SAVE = 2;
    private static final int MAX_FILE = 64 * 1024 * 1024;

    private TextView status;
    private Button playBtn;
    private ListView list;
    private ArrayAdapter<String> adapter;
    private final CheckBox[] chan = new CheckBox[10];

    private volatile boolean running, paused;
    private Thread audioThread;
    private boolean loaded;           // hay una canción lista
    private int currentRom = -1;      // índice en la ROM, o -1 si es un .bin suelto
    private byte[] currentBin;        // .bin suelto cargado
    private int saveIndex = -1;
    private boolean picoMode;
    private byte[] lastRom;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        int sr = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC);
        if (sr < 8000) sr = 48000;
        Native.init(sr);
        buildUi();
        say("Abre un .bin de SMPS o una ROM de Mega Drive.");
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(8), dp(16), dp(8));

        Button open = new Button(this);
        open.setText("Abrir .bin / ROM");
        open.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openFile(); }
        });
        root.addView(open);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        playBtn = new Button(this);
        playBtn.setText("▶ Reproducir");
        playBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { togglePlay(); }
        });
        Button stop = new Button(this);
        stop.setText("■ Detener");
        stop.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { stopAndRewind(); }
        });
        Button dac = new Button(this);
        dac.setText("DAC…");
        dac.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { dacDialog(); }
        });
        LinearLayout.LayoutParams w = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(playBtn, w);
        row.addView(stop, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(dac, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(row);

        LinearLayout opts = new LinearLayout(this);
        opts.setOrientation(LinearLayout.HORIZONTAL);
        opts.setGravity(Gravity.CENTER_VERTICAL);
        CheckBox pal = new CheckBox(this);
        pal.setText("PAL 50 Hz");
        pal.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton c, boolean on) { Native.setPal(on); }
        });
        opts.addView(pal);
        Spinner flt = new Spinner(this);
        flt.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[] {"Sin filtro", "Model 1 (3,4 kHz)", "Suave (8 kHz)"}));
        flt.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { Native.setFilter(pos); }
            public void onNothingSelected(AdapterView<?> p) {}
        });
        opts.addView(flt);
        root.addView(opts);

        // Canales: marcado = suena. FM6 es también el DAC.
        String[] names = {"FM1", "FM2", "FM3", "FM4", "FM5", "FM6/DAC", "PSG1", "PSG2", "PSG3", "PSG4"};
        LinearLayout[] rows = {new LinearLayout(this), new LinearLayout(this)};
        for (int i = 0; i < 10; i++) {
            CheckBox c = new CheckBox(this);
            c.setText(names[i]);
            c.setChecked(true);
            c.setTextSize(12);
            c.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                public void onCheckedChanged(CompoundButton v, boolean on) { applyMute(); }
            });
            chan[i] = c;
            rows[i / 5].addView(c, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        root.addView(rows[0]);
        root.addView(rows[1]);

        status = new TextView(this);
        status.setPadding(0, dp(6), 0, dp(6));
        root.addView(status);

        list = new ListView(this);
        adapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1);
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) { if (picoMode) picoPlayIndex(pos); else playRomSong(pos); }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) { saveSong(pos); return true; }
        });
        root.addView(list, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        Button emu = new Button(this);
        emu.setText("Cargar ROM (emulador)");
        emu.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pauseAudio();
                startActivity(new Intent(MainActivity.this, EmuActivity.class));
            }
        });
        root.addView(emu);
        Button comp = new Button(this);
        comp.setText("Compositor SMPS");
        comp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pauseAudio();
                startActivity(new Intent(MainActivity.this, CompositorActivity.class));
            }
        });
        root.addView(comp);
        Button spr = new Button(this);
        spr.setText("Editor de sprites (.nem / crudos)");
        spr.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pauseAudio();
                startActivity(new Intent(MainActivity.this, SpriteFileActivity.class));
            }
        });
        root.addView(spr);
        Button bld = new Button(this);
        bld.setText("Compilar disassembly (.bat)");
        bld.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pauseAudio();
                startActivity(new Intent(MainActivity.this, BuildActivity.class));
            }
        });
        root.addView(bld);
        Button lvl = new Button(this);
        lvl.setText("Editor de levels (S1 / S2 / S3K)");
        lvl.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pauseAudio();
                startActivity(new Intent(MainActivity.this, LevelActivity.class));
            }
        });
        root.addView(lvl);
        Button a2c = new Button(this);
        a2c.setText("Convertidor ASM → C (SGDK)");
        a2c.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pauseAudio();
                startActivity(new Intent(MainActivity.this, AsmToCActivity.class));
            }
        });
        root.addView(a2c);
        Button g2a = new Button(this);
        g2a.setText("Convertidor C → ASM (AS)");
        g2a.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pauseAudio();
                startActivity(new Intent(MainActivity.this, GnuToAsActivity.class));
            }
        });
        root.addView(g2a);
        Button cmp = new Button(this);
        cmp.setText("Compilar C (SGDK) → ROM / ASM");
        cmp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pauseAudio();
                startActivity(new Intent(MainActivity.this, CompileActivity.class));
            }
        });
        root.addView(cmp);
        Button palBtn = new Button(this);
        palBtn.setText("Editor de paletas");
        palBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pauseAudio();
                startActivity(new Intent(MainActivity.this, PaletteActivity.class));
            }
        });
        root.addView(palBtn);
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(root);
        setContentView(sv);
    }

    private void say(String s) { status.setText(s); }

    private void applyMute() {
        int ym = 0, psg = 0;
        for (int i = 0; i < 6; i++) if (!chan[i].isChecked()) ym |= 1 << i;
        for (int i = 0; i < 4; i++) if (!chan[6 + i].isChecked()) psg |= 1 << i;
        Native.setMute(ym, psg);
    }

    /* ---------- archivos ---------- */

    private void openFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_OPEN);
    }

    private void saveSong(int index) {
        byte[] d = Native.romSongBytes(index);
        if (d == null) return;
        saveIndex = index;
        int id = Native.songId(index);
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, id >= 0 ? String.format("ID%02X.bin", id) : "song" + index + ".bin");
        startActivityForResult(i, REQ_SAVE);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        try {
            if (req == REQ_OPEN) {
                Native.picoClose();
                picoMode = false;
                handleOpen(readAll(uri));
            } else if (req == REQ_SAVE && saveIndex >= 0) {
                byte[] d = Native.romSongBytes(saveIndex);
                OutputStream os = getContentResolver().openOutputStream(uri);
                if (os != null && d != null) {
                    try { os.write(d); } finally { os.close(); }
                    Toast.makeText(this, "Guardado (" + d.length + " bytes)", Toast.LENGTH_SHORT).show();
                }
            }
        } catch (Exception e) {
            say("Error: " + e.getMessage());
        }
    }

    private byte[] readAll(Uri uri) throws Exception {
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("no se pudo abrir el archivo");
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_FILE) throw new Exception("archivo demasiado grande");
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    /** Copia la ROM a la caché (PicoDrive necesita una ruta) y arranca la consola emulada. */
    private void openPico(byte[] d) throws Exception {
        pauseAudio();
        java.io.File f = new java.io.File(getCacheDir(), "pico_rom.bin");
        java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
        try { fo.write(d); } finally { fo.close(); }
        int sr = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC);
        if (sr < 8000) sr = 48000;
        say("Arrancando la consola…");
        final String lib = getApplicationInfo().nativeLibraryDir + "/libsmpspico.so";
        final String path = f.getAbsolutePath();
        final int rate = sr;
        // El arranque del juego tarda un poco: fuera del hilo de la interfaz para no bloquearla.
        new Thread(new Runnable() {
            public void run() {
                final int rc = Native.picoOpen(lib, path, rate, 240, -1);
                runOnUiThread(new Runnable() {
                    public void run() { picoOpened(rc); }
                });
            }
        }, "pico-boot").start();
    }

    private void picoOpened(int rc) {
        if (rc == 1 || rc == 2) {
            // Juego no reconocido o Sonic 1 (driver en el 68000): si hay SMPS 68k nativo, se usa ese.
            if (lastRom != null && Native.loadRom(lastRom) > 0) rc = -3;
        }
        if (rc < 0) {
            // Sin PicoDrive (o ROM que no abre): se intenta el escaneo SMPS nativo.
            Native.picoClose();
            picoMode = false;
            if (lastRom != null && Native.loadRom(lastRom) > 0) {
                for (String s : Native.romSongs()) adapter.add(s);
                say("ROM: " + Native.romInfo() + ". Toca una canción para oírla.");
            } else {
                say(rc == -2 ? "Esta compilación no incluye PicoDrive (libsmpspico)." : "PicoDrive no pudo abrir esa ROM.");
            }
            return;
        }
        picoMode = true;
        loaded = true;
        currentRom = -1;
        currentBin = null;
        adapter.clear();
        for (String s : Native.picoSongs()) adapter.add(s);
        say("PicoDrive: " + Native.picoGame() + (rc == 1 ? " (juego no reconocido: lista genérica de IDs; prueba cuáles suenan)" : "")
                + ". Toca una canción de la lista.");
        startAudio();
    }

    /** Toca una entrada de la lista escaneada: el ID son los dos primeros caracteres hex. */
    private void picoPlayIndex(int pos) {
        String s = adapter.getItem(pos);
        if (s == null || s.length() < 2) return;
        int id = Integer.parseInt(s.substring(0, 2), 16);
        say(Native.picoPlay(id) == 0 ? "Reproduciendo: " + s : "No se pudo pedir (juego sin buzón conocido).");
        if (paused) startAudio();
    }

    /** Un archivo corto con cabecera válida es una canción suelta; el resto se trata como ROM. */
    private void handleOpen(byte[] d) {
        pauseAudio();
        adapter.clear();
        if (d.length <= 0x8000 && Native.loadSong(d) == 0) {
            currentBin = d;
            currentRom = -1;
            loaded = true;
            say(".bin SMPS cargado (" + d.length + " bytes).");
            startAudio();
            return;
        }
        if (d.length > 0x8000) {            // ROM: PicoDrive la ejecuta y el driver del juego toca la canción
            try { lastRom = d; openPico(d); return; } catch (Exception e) { say("Error: " + e.getMessage()); return; }
        }
        int n = Native.loadRom(d);
        currentBin = null;
        currentRom = -1;
        loaded = false;
        if (n <= 0) {
            say("No parece un SMPS 68k ni una ROM con canciones SMPS 68k (los juegos con driver Z80 no se soportan).");
            return;
        }
        for (String s : Native.romSongs()) adapter.add(s);
        say("ROM: " + Native.romInfo() + ". Toca una canción para oírla; mantén pulsada para guardar el .bin.");
    }

    /* ---------- reproducción ---------- */

    private void playRomSong(int idx) {
        pauseAudio();
        if (Native.playRomSong(idx) != 0) {
            say("No se pudo cargar esa canción.");
            return;
        }
        currentRom = idx;
        currentBin = null;
        loaded = true;
        applyMute();
        startAudio();
    }

    private void togglePlay() {
        if (!loaded) { say("Abre un archivo primero."); return; }
        if (running && !paused) pauseAudio(); else startAudio();
    }

    private void stopAndRewind() {
        pauseAudio();
        if (currentRom >= 0) Native.playRomSong(currentRom);
        else if (currentBin != null) Native.loadSong(currentBin);
        applyMute();
        playBtn.setText("▶ Reproducir");
    }

    private void pauseAudio() {
        paused = true;
        playBtn.setText("▶ Reanudar");
    }

    private void startAudio() {
        paused = false;
        playBtn.setText("⏸ Pausar");
        if (running) return;
        running = true;
        audioThread = new Thread(new Runnable() {
            public void run() { audioLoop(); }
        }, "smps-audio");
        audioThread.start();
    }

    private void audioLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        int sr = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC);
        if (sr < 8000) sr = 48000;
        final int frames = 1024;
        int min = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        int bytes = Math.max(min * 2, frames * 4 * 4);
        AudioTrack track = new AudioTrack(AudioManager.STREAM_MUSIC, sr, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT, bytes, AudioTrack.MODE_STREAM);
        short[] buf = new short[frames * 2];
        boolean started = false;
        int tail = 0;
        try {
            while (running) {
                if (paused) {
                    if (started) { track.pause(); started = false; }
                    try { Thread.sleep(40); } catch (InterruptedException e) { break; }
                    continue;
                }
                Native.render(buf, frames);
                if (!started) { track.play(); started = true; }
                track.write(buf, 0, buf.length);
                if (Native.finished() && ++tail > sr / frames) {   // ~1 s de cola de release
                    running = false;
                    runOnUiThread(new Runnable() {
                        public void run() {
                            playBtn.setText("▶ Reproducir");
                            say("La pista terminó.");
                            if (currentRom >= 0) Native.playRomSong(currentRom);
                            else if (currentBin != null) Native.loadSong(currentBin);
                            applyMute();
                        }
                    });
                }
            }
        } finally {
            try { track.stop(); } catch (IllegalStateException ignored) {}
            track.release();
            running = false;
        }
    }

    /* ---------- DAC desde la ROM ---------- */

    private void dacDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), 0);
        final EditText slot = field(box, "Ranura (81 a 87, hex)", "81");
        final EditText off = field(box, "Offset en la ROM (hex)", "060000");
        final EditText len = field(box, "Largo en bytes", "2560");
        final EditText fmt = field(box, "Formato: pcm o dpcm", "pcm");
        final EditText hz = field(box, "Frecuencia (Hz)", "16000");
        new AlertDialog.Builder(this)
                .setTitle("Muestra DAC desde la ROM")
                .setView(box)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Asignar", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        try {
                            int rc = Native.setDacRom(Integer.parseInt(slot.getText().toString().trim(), 16),
                                    Integer.parseInt(off.getText().toString().trim(), 16),
                                    Integer.parseInt(len.getText().toString().trim()),
                                    fmt.getText().toString().trim().equalsIgnoreCase("dpcm") ? 1 : 0,
                                    Integer.parseInt(hz.getText().toString().trim()));
                            say(rc == 0 ? "Muestra asignada." : "No se pudo (¿hay ROM cargada y el rango es válido?).");
                        } catch (NumberFormatException e) {
                            say("Valores no válidos.");
                        }
                    }
                }).show();
    }

    private EditText field(LinearLayout parent, String hint, String value) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        parent.addView(e);
        return e;
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (running) pauseAudio();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // El compositor con los chips de PicoDrive cierra la consola emulada (comparten el chip FM).
        if (picoMode && !Native.picoIsOpen()) {
            picoMode = false;
            loaded = false;
            adapter.clear();
            say("La sesión PicoDrive se cerró (el compositor usó los chips). Vuelve a abrir la ROM.");
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        running = false;
    }
}
