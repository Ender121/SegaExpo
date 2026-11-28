# smps-player

Reproductor de música **SMPS** de Mega Drive en C99. Soporta canciones **SMPS 68k** (Sonic 1) y **SMPS Z80**
(Sonic 2: punteros little-endian, tempo por acumulador, tabla de flags del Z80) sin emular la CPU Z80: el driver
está portado a C.

## Motores de sonido

- **Rápido (por defecto)**: [ymfm](https://github.com/aaronsgiles/ymfm) para el YM2612 + un SN76489 propio y ligero.
  No es exacto a nivel de ciclo, pero suena muy parecido y es ~10x más rápido (≈100x tiempo real en un PC; apto
  para móviles modestos).
- **Exacto** (`--exact`): Nuked-OPN2 / Nuked-PSG, ciclo a ciclo y más pesado. Se puede quitar con `-DWITH_NUKED=OFF`.

## Formato

`--format auto|68k|z80` (por defecto `auto`) y `--z80-base HEX` para un .bin suelto de Z80 con base distinta
(se prueba 0x1380, la de Sonic 2 descomprimido, y se deduce de los punteros). Con ROM, el escáner busca
canciones 68k y Z80 (`[Z80]` en la lista) y usa la ventana de banco 0x8000.

Limitaciones del Z80: solo el driver de Sonic 2; no está soportada la variante de S3K ni las canciones
comprimidas con Saxman (descomprímelas antes). El DAC de ROM usa las muestras de la ROM igual que en 68k.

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

ymfm es BSD-3-Clause (Aaron Giles). Nuked-OPN2 es LGPL-2.1+ y Nuked-PSG es GPL-2.0+ (Nuke.YKT). Como se enlazan juntos, el conjunto se distribuye
bajo **GPL-2.0-or-later** (ver `COPYING`). Los textos originales están en `third_party/*/LICENSE`.
`tests/beep.bin` es una canción de prueba propia, no contiene datos de ningún juego.
