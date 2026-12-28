"""Ejecuta un script .py dentro de la app (Android no tiene un programa "python")."""
import io
import os
import runpy
import sys
import traceback


class _Registro(io.TextIOBase):
    """Manda stdout/stderr, línea por línea, al registro de la pantalla."""

    def __init__(self, sink):
        self.sink, self.resto = sink, ""

    def writable(self):
        return True

    def write(self, texto):
        lineas = (self.resto + texto).split("\n")
        self.resto = lineas.pop()
        for linea in lineas:
            self.sink.line(linea)
        return len(texto)

    def fin(self):
        if self.resto:
            self.sink.line(self.resto)
            self.resto = ""


def run(script, args, cwd, sink):
    guardado = (sys.argv, sys.stdout, sys.stderr, list(sys.path), os.getcwd(), set(sys.modules))
    salida = _Registro(sink)
    carpeta = os.path.dirname(os.path.abspath(script))
    codigo = 0
    try:
        sys.stdout = sys.stderr = salida
        os.chdir(cwd)
        sys.argv = [script] + [str(a) for a in args]
        sys.path.insert(0, carpeta)
        runpy.run_path(script, run_name="__main__")
    except SystemExit as e:
        if isinstance(e.code, int):
            codigo = e.code
        elif e.code is not None:
            print(e.code)
            codigo = 1
    except BaseException:
        traceback.print_exc()
        codigo = 1
    finally:
        salida.fin()
        sys.argv, sys.stdout, sys.stderr, sys.path[:] = guardado[:4]
        os.chdir(guardado[4])
        # los módulos de la carpeta del usuario se vuelven a leer la próxima vez
        for nombre in set(sys.modules) - guardado[5]:
            archivo = getattr(sys.modules.get(nombre), "__file__", None)
            if archivo and archivo.startswith(carpeta):
                del sys.modules[nombre]
    return codigo
