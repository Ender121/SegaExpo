package io.github.ender121.smpsplayer;

import android.content.Context;

import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import java.io.File;
import java.util.List;

/** Python 3 con Pillow incluido en la APK (Chaquopy). */
public final class PyRunner {
    /** Pública: Python llama a line() por reflexión. */
    public interface Sink { void line(String s); }

    private PyRunner() { }

    /** Ejecuta el script en este proceso, con cwd como carpeta actual. Devuelve el código de salida. */
    public static synchronized int run(Context c, File script, List<String> args, File cwd, Sink log) {
        try {
            if (!Python.isStarted()) Python.start(new AndroidPlatform(c.getApplicationContext()));
            return Python.getInstance().getModule("ender_run")
                .callAttr("run", script.getAbsolutePath(), args.toArray(new String[0]), cwd.getAbsolutePath(), log)
                .toInt();
        } catch (Throwable e) {
            log.line("Python: " + e.getMessage());
            return 1;
        }
    }
}
