package io.github.ender121.smpsplayer;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Menú de convertidores y compilador. */
public class ConvertersActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Convertidores");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(16, 16, 16, 16);
        add(root, "ASM → C (SGDK)", "Traduce un .asm de un disassembly (68000, sintaxis AS) a funciones C.", AsmToCActivity.class);
        add(root, "C → ASM (AS)", "Convierte el .s que genera m68k-elf-gcc a la sintaxis de AS.", GnuToAsActivity.class);
        add(root, "Compilar C (SGDK) → ROM / ASM", "Compila tu proyecto C con SGDK en el teléfono, o genera el assembly directamente.", CompileActivity.class);
        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);
    }

    private void add(LinearLayout root, String title, String desc, final Class<?> c) {
        Button x = new Button(this);
        x.setText(title);
        x.setAllCaps(false);
        x.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { startActivity(new Intent(ConvertersActivity.this, c)); } });
        root.addView(x);
        TextView t = new TextView(this);
        t.setText(desc);
        t.setPadding(8, 0, 8, 24);
        root.addView(t);
    }
}
