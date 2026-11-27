# smps-player

Reproductor y extractor de música **SMPS 68k** (la variante de Sonic the Hedgehog 1 de Mega Drive) en C99.
El driver corre cuadro a cuadro como en la consola y el sonido sale de **Nuked-OPN2** (YM2612, a nivel de ciclo)
y **Nuked-PSG** (SN76489), con efecto escalera del DAC incluido.

## Compilar

```sh
cmake -S . -B build -G Ninja      # o sin -G Ninja para usar tu generador por defecto
cmake --build build
ctest --test-dir build
```

Requisitos: CMake ≥ 3.14, un compilador C99 y, opcionalmente, SDL2 (`libsdl2-dev`, `brew install sdl2`,
`mingw-w64-ucrt-x86_64-SDL2` en MSYS2). Sin SDL2 se compila igual y queda disponible `--wav`.
Para no usar SDL2: `-DWITH_SDL2=OFF`.

El workflow de GitHub Actions (`.github/workflows/smps-player.yml` en la raíz del repo) compila en Linux, macOS y Windows, corre las pruebas
y sube los binarios como artefactos; al empujar una etiqueta `smps-player-vX.Y.Z` crea además un release con los archivos.

## Uso

```sh
smps-player cancion.bin                          # reproduce un .bin suelto
smps-player cancion.bin --wav salida.wav         # renderiza a WAV (60 s por defecto, --seconds N)
smps-player --rom sonic1.md --list               # canciones (con ID), envolventes PSG y candidatos PCM
smps-player --rom sonic1.md --song 85            # reproduce el ID 0x85 usando las envolventes PSG de la ROM
smps-player --rom sonic1.md --extract out/       # escribe IDxx.bin, psg_envelopes.txt y pcm_*.wav
smps-player cancion.bin --mute fm2,psg3 --pal --filter 1
smps-player --rom sonic1.md --song 81 --dac-rom 81=060000:2560:pcm:16000 --dac 82=caja.wav
```

Las muestras DAC no están dentro del `.bin` de cada canción: viven en la ROM o en el driver. Por defecto se usan
muestras sintéticas (bombo, caja, toms); puedes sustituirlas con `--dac` (WAV o PCM crudo de 8 bits) o
`--dac-rom` (offset hexadecimal, largo, `pcm`/`dpcm`, Hz). `--extract` vuelca los candidatos PCM detectados
para que los escuches y compruebes cuál es cuál.

Se detectan ROMs `.bin/.md/.gen` y `.smd` (se desentrelazan). Es para SMPS 68k; los juegos con driver Z80 (Sonic 2/3)
usan otro formato.

## Android (minSdk 21, armeabi-v7a y arm64-v8a)

`android/` es un proyecto Gradle con una app mínima (Java + NDK) que reutiliza el mismo núcleo en C:
abre un `.bin` o una ROM, lista las canciones, reproduce, silencia canales, guarda `IDxx.bin` (mantén pulsada
una canción) y asigna muestras DAC desde la ROM. No pide permisos (usa el selector de archivos del sistema).

```sh
cd smps-player/android
gradle assembleRelease      # necesita Android SDK + NDK 26.3 + CMake 3.22; Gradle 8.7+ y JDK 17
```

El workflow `smps-player-android.yml` lo compila y publica `smps-player-android.apk` como artefacto
(y lo adjunta al release de las etiquetas `smps-player-v*`). El APK va firmado con la clave de depuración.

## Licencias

Nuked-OPN2 es LGPL-2.1+ y Nuked-PSG es GPL-2.0+ (Nuke.YKT). Como se enlazan juntos, el conjunto se distribuye
bajo **GPL-2.0-or-later** (ver `COPYING`). Los textos originales están en `third_party/*/LICENSE`.
`tests/beep.bin` es una canción de prueba propia, no contiene datos de ningún juego.
