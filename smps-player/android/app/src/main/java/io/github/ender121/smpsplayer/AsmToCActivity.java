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

/** Convierte un .asm (68000, sintaxis AS) a C para SGDK. */
public class AsmToCActivity extends Activity {
    static final int REQ_OPEN = 1, REQ_SAVE = 2;
    TextView info, code;
    String result = "", baseName = "salida";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Convertidor ASM → C");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(this);
        row.addView(btn("Abrir .asm", new View.OnClickListener() { public void onClick(View v) {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("*/*");
            startActivityForResult(i, REQ_OPEN);
        } }), new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(btn("Guardar .c", new View.OnClickListener() { public void onClick(View v) {
            if (result.isEmpty()) { Toast.makeText(AsmToCActivity.this, "Primero convertí un archivo", Toast.LENGTH_SHORT).show(); return; }
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("text/x-csrc");
            i.putExtra(Intent.EXTRA_TITLE, baseName + ".c");
            startActivityForResult(i, REQ_SAVE);
        } }), new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(btn("Copiar", new View.OnClickListener() { public void onClick(View v) {
            ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("c", result));
            Toast.makeText(AsmToCActivity.this, "Copiado", Toast.LENGTH_SHORT).show();
        } }), new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(row);
        info = new TextView(this);
        info.setPadding(16, 8, 16, 8);
        info.setText("Abrí un .asm de un disassembly (por ejemplo un objeto de _incObj). Se traduce cada rutina a una función C que se comporta igual; lo que no se pueda traducir queda marcado con TODO.");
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
                    final AsmToC.Result r = AsmToC.convert(new String(bo.toByteArray(), "ISO-8859-1"));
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

    private void show(AsmToC.Result r) {
        result = r.code;
        StringBuilder s = new StringBuilder();
        s.append(r.ins).append(" instrucciones: ").append(r.ok).append(" traducidas, ").append(r.todo).append(" pendientes (TODO)");
        if (r.flagTodo > 0) s.append(", ").append(r.flagTodo).append(" condiciones sin flags conocidos");
        if (!r.unsupported.isEmpty()) s.append("\nSin traducir: ").append(r.unsupported);
        info.setText(s);
        code.setText(result.length() > 400000 ? result.substring(0, 400000) + "\n/* … vista recortada; Guardar escribe todo el archivo */" : result);
    }

    private String name(Uri u) {
        Cursor c = getContentResolver().query(u, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null);
        try { if (c != null && c.moveToFirst()) return c.getString(0); } finally { if (c != null) c.close(); }
        return "salida";
    }
}
