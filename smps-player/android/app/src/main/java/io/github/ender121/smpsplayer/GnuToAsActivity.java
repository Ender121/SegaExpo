package io.github.ender121.smpsplayer;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Convierte el .s que genera m68k-elf-gcc (C -> assembly) a la sintaxis de AS. */
public class GnuToAsActivity extends Activity {
    static final int REQ_OPEN = 1, REQ_SAVE = 2;
    TextView info, code;
    String result = "", baseName = "salida";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Convertidor C → ASM (AS)");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(this);
        row.addView(btn("Abrir .s de gcc", new View.OnClickListener() { public void onClick(View v) {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("*/*");
            startActivityForResult(i, REQ_OPEN);
        } }), new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(btn("Guardar .asm", new View.OnClickListener() { public void onClick(View v) {
            if (result.isEmpty()) { Toast.makeText(GnuToAsActivity.this, "Primero convertí un archivo", Toast.LENGTH_SHORT).show(); return; }
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("text/plain");
            i.putExtra(Intent.EXTRA_TITLE, baseName + ".asm");
            startActivityForResult(i, REQ_SAVE);
        } }), new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(btn("Copiar", new View.OnClickListener() { public void onClick(View v) {
            ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("asm", result));
            Toast.makeText(GnuToAsActivity.this, "Copiado", Toast.LENGTH_SHORT).show();
        } }), new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(row);
        info = new TextView(this);
        info.setPadding(16, 8, 16, 8);
        info.setText("Abrí el .s que genera m68k-elf-gcc -S (assembly 68000 en sintaxis GNU). Se convierte a sintaxis AS (la de los disasm de Sonic): registros sin %, jXX→bXX, dc.w/dc.l, secciones ordenadas. Los símbolos externos (libgcc, SGDK) se listan arriba.");
        root.addView(info);
        code = new TextView(this);
        code.setTypeface(android.graphics.Typeface.MONOSPACE);
        code.setTextSize(11);
        code.setTextIsSelectable(true);
        code.setHorizontallyScrolling(true);
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.addView(code);
        ScrollView sv = new ScrollView(this);
        sv.addView(hs);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);
    }

    private Button btn(String t, View.OnClickListener l) {
        Button x = new Button(this); x.setText(t); x.setAllCaps(false); x.setOnClickListener(l); return x;
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri u = data.getData();
        if (req == REQ_OPEN) {
            baseName = name(u).replaceAll("\\.[^.]*$", "").replaceAll("[^A-Za-z0-9_]", "_");
            info.setText("Convirtiendo…");
            new Thread(new Runnable() { public void run() {
                try {
                    InputStream in = getContentResolver().openInputStream(u);
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                    in.close();
                    final String r = GnuToAs.convert(new String(bo.toByteArray(), "ISO-8859-1"));
                    runOnUiThread(new Runnable() { public void run() { show(r); } });
                } catch (final Throwable e) {
                    runOnUiThread(new Runnable() { public void run() { info.setText("Error: " + e); } });
                }
            } }).start();
        } else if (req == REQ_SAVE) {
            try {
                OutputStream os = getContentResolver().openOutputStream(u, "wt");
                os.write(result.getBytes("UTF-8")); os.close();
                Toast.makeText(this, "Guardado", Toast.LENGTH_SHORT).show();
            } catch (Exception e) { Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
        }
    }

    private void show(String r) {
        result = r;
        int lines = 1; for (int i = 0; i < r.length(); i++) if (r.charAt(i) == '\n') lines++;
        info.setText("Convertido: " + lines + " líneas. Los comentarios '; TODO' marcan lo que hay que revisar a mano.");
        code.setText(result.length() > 400000 ? result.substring(0, 400000) + "\n; … vista recortada; Guardar escribe todo el archivo" : result);
    }

    private String name(Uri u) {
        Cursor c = getContentResolver().query(u, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null);
        try { if (c != null && c.moveToFirst()) return c.getString(0); } finally { if (c != null) c.close(); }
        return "salida";
    }
}
