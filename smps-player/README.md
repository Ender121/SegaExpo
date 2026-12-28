# smps-player — Ender Drive Tool Hack (EndMD TH)

> La app de Android se llama **Ender Drive Tool Hack** (abreviado **EndMD TH**): reproductor SMPS, emulador, visor/editor de VRAM y compositor.

Reproductor de música **SMPS** de Mega Drive en C99. Soporta canciones **SMPS 68k** (Sonic 1) y **SMPS Z80**
(Sonic 2: punteros little-endian, tempo por acumulador, tabla de flags del Z80) sin emular la CPU Z80: el driver
está portado a C.

## Motores de sonido

- **Rápido (por defecto)**: [ymfm](https://github.com/aaronsgiles/ymfm) para el YM2612 + un SN76489 propio y ligero.
  No es exacto a nivel de ciclo, pero suena muy parecido y es ~10x más rápido (≈100x tiempo real en un PC; apto
  para móviles modestos).
- **Exacto** (`--exact`): Nuked-OPN2 / Nuked-PSG, ciclo a ciclo y más pesado. Se puede quitar con `-DWITH_NUKED=OFF`.

## Modo PicoDrive: Sonic 3, Sonic & Knuckles, Sonic 3D Blast y cualquier juego

Para los juegos cuyo driver no está portado a C (S3, S&K, S3D Blast, Chaotix…), `--pico` emula **la consola entera**
con el núcleo de [PicoDrive](https://github.com/notaz/picodrive) (68000, Z80, YM2612, SN76489, 32X): el juego carga su
propio driver de sonido desde la ROM y el reproductor le pide la canción. Sin vídeo ni controles, así que va muy rápido
(≈400x tiempo real en un PC) y suena como en la consola. Hace falta la ROM.

```sh
smps-player --rom sonic3k.md --pico --list                      # escanea la ROM: juego detectado + lista de canciones (ID y nombre)
smps-player --rom sonic3k.md --pico --song 01                   # reproduce el ID 01 (AIZ 1 en S3&K)
smps-player --rom sonic2.md  --pico --song 82 --wav ehz.wav     # Sonic 2: 0x81.. = canciones
smps-player --rom otro.md --pico --mailbox z:1C0A --song 03     # juego sin preajuste: buzon en la RAM del Z80
```

- El juego se reconoce por la cabecera de la ROM (`--game s2|s3|sk|s3d` para forzarlo). Preajustes del buzón:
  **S2** (RAM Z80 `1B88`, comprobado con el código fuente), **S3 / S&K** (RAM Z80 `1C0A`, `zMusicNumber`, comprobado con el
  desensamblado), **S3D Blast** (se asume el mismo que S3K, **sin verificar**: si no suena, usa `--mailbox`).
  Sonic 1 usa un driver de 68k dentro del propio juego: para S1 sigue usándose el modo normal (`--rom`/`--song`).
- En la app Android, «Abrir .bin / ROM» usa PicoDrive con las ROM (S1 y ROM sin juego reconocido con SMPS 68k siguen por el motor nativo): se detecta el juego y aparece la lista de canciones: tocas una y el driver
  del propio juego la reproduce. Los nombres vienen de los desensamblados de S2 y S3K; S3 (mismo mapa que S&K) y S3D (lista
  genérica de IDs 01–40) están sin verificar con ROM real.
- «Cargar ROM (emulador)» abre una pantalla de emulador tradicional (video, audio y mando táctil) y «Inspeccionar VRAM» muestra los sprites cargados y la hoja de baldosas.
- En el visor de VRAM, tocar un sprite o una baldosa abre un editor de píxeles. Las ediciones se mantienen toda la sesión (se reescriben en la VRAM tras cada cuadro) y «Guardar ROM modificada» busca el dibujo original en la ROM (arte sin comprimir) y lo sustituye; si el dibujo está comprimido con Nemesis, localiza el bloque, lo recomprime (compresor propio, validado con los .nem de skdisasm) y, si no cabe en su sitio, lo añade al final de la ROM y redirige los punteros de 32 bits; se actualizan fin de ROM y checksum. Otras compresiones (Kosinski, Enigma…) solo se editan en la sesión y se avisa.
- «Compositor SMPS» (app): piano roll tipo FL Studio con 5 canales FM y 3 PSG, rejilla de pasos de 1/16, BPM, zoom, instrumentos FM y envolventes PSG. Reproduce con el motor SMPS y exporta `.bin` (SMPS 68k, reproducible con el CLI) y `.asm` con las macros de smps2asm (`smpsHeaderStartSong`, `smpsHeaderFM`, `smpsSetvoice`, `smpsVc*`…). «Cargar driver .asm» admite varios archivos a la vez y acepta: el driver Z80 de skdisasm (`Sound/Z80 Sound Driver.asm`, trae 35 instrumentos con sintaxis Z80 `04h`), `_smps2asm_inc.asm` / `sonic3k.asm` (solo dialecto) y cualquier canción `.asm` (instrumentos `smpsVc*` y dialecto de su `smpsHeaderStartSong`). Muestra un informe de lo que entendió. Las notas se arrastran por el borde derecho para cambiar su duración. **«SFX Sonic CD (.asm)»** exporta la canción como efecto de sonido para el driver de la parte Mega Drive de Sonic CD (SMPS Z80 tipo 1, solo FM): cabecera `smpsHeaderTempoSFX/ChanSFX/SFXChannel`, canales FM1–FM6 con notas, sin PSG, ruido ni DAC, sin bucle y sin rellenar con silencio al final. (La música de Sonic CD en sí es audio de CD, no SMPS; sin verificar contra un ensamblado real del desensamblado de SCD.) «Cargar canción» importa `.bin` SMPS 68k (los exportados por la app o los extraídos de ROM) y `.asm` de canciones smps2asm (ejecuta smpsCall/smpsLoop/smpsJump, ignora el resto de macros y lo avisa), eligiendo el paso como MCD de las duraciones y deduciendo el BPM; ida y vuelta exacta con lo que exporta la app. **Canciones largas:** el compositor admite hasta 2048 pasos; al cargar una canción se elige la rejilla más fina que quepa (y que no pase de 400 BPM) y las notas de pistas monofónicas se recortan en vez de solaparse, así que cargar créditos o finales de S3/S&K no genera «notas que no caben».

**MIDI:** «Importar MIDI» lee `.mid` (SMF 0 o 1, multipista): las pistas con nombre FM1…FM6, PSG1…PSG3, Ruido o Batería van a ese canal; el canal 10 es la batería (teclas GM → bombo, caja, toms, hi-hats, palmas, platillo); el resto se reparte por número de notas en FM1–FM5, PSG1–PSG3 y FM6, ajustando la octava al rango del canal. Cuantiza a 1/16 (hasta 2048 pasos), usa el primer tempo y avisa de lo que se pierde (pistas sin canal, cambios de tempo, golpes de batería simultáneos). «Exportar MIDI» escribe un SMF formato 1 (96 ppq) con una pista por canal usado, con el nombre del canal, de modo que la ida y vuelta conserva las notas. **Acordes:** en los canales melódicos puedes poner varias notas a la vez (una debajo de otra) sin que se borren; solo se sustituye una nota si es del mismo tono. Al reproducir/exportar, las notas simultáneas se reparten en canales vacíos de la misma familia (FM o PSG) copiando el instrumento, el volumen y la envolvente del canal de origen; si no hay canales libres suficientes se avisa. En batería y ruido sigue siendo monofónico. Canales extra: **FM6** (6.º FM melódico; en cabecera es la 7.ª entrada) y **Batería** (el DAC, que usa el mismo chip FM6: si hay notas en la batería, FM6 se ignora). En la batería las filas del piano roll no son notas sino instrumentos: bombo, caja, timbal, toms (suelo/grave/medio/agudo), palmas, hi-hat cerrado/abierto y platillo (muestras sintéticas 0x81–0x8B del motor; en `.asm` se exportan como bytes `$81`… y al importar se reconocen también `dKick`, `dSnare`, `dClap`, `dTimpani`…). **Ruido** es el canal de ruido del PSG con 6 filas (blanco/periódico × agudo/medio/grave, flag F3). Se exporta como una 4.ª pista PSG (`npsg = 4`, extensión de este motor, no estándar: en un driver real, pásalo a `smpsPSGform` sobre PSG3). Las canciones Z80 solo se leen desde su `.asm`.
- Tras arrancar el juego (`--pico-boot` cuadros, 240 por defecto) se **congela el 68000** para que el juego no pise la
  canción con sus propios sonidos; solo corre el Z80 con el driver.
- Los IDs de canción son los del juego (S3&K: `01`=AIZ1 … `2A`=1UP; S2: `81`…`9F`).
- `libsmpspico` se compila **aparte** y se carga en tiempo de ejecución: `cmake -S smps-player -B build -DPICODRIVE_DIR=RUTA`
  (carpeta de PicoDrive clonada con `--recurse-submodules`) o `cmake -S pico -B build-pico -DPICODRIVE_DIR=RUTA`. Linux, macOS y Android;
  en Windows de momento no. En Android la app tiene el botón «Abrir ROM con PicoDrive».
- La prueba `render-pico` usa una «ROM» sintética propia (`tests/make_test_rom.py`), sin datos de ningún juego. Los preajustes
  de S2/S3K están sacados del código fuente de los drivers, pero **no se han probado con ROMs reales** (aquí no las hay).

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

El código propio, ymfm (BSD-3-Clause, Aaron Giles), Nuked-OPN2 (LGPL-2.1+) y Nuked-PSG (GPL-2.0+) van en este repositorio.
**PicoDrive no se incluye**: tiene licencia propia que prohíbe la venta y el uso comercial, y no es compatible con la GPL. Por eso
vive en una biblioteca separada (`libsmpspico`) que se descarga y compila aparte y se carga con `dlopen`; el CI la descarga de
su repositorio y la distribuye junto al binario con su licencia (`LICENSE-picodrive`). Úsala solo de forma no comercial.


## Niveles de mezcla

La mezcla FM/PSG sigue los niveles de PicoDrive, los mismos que usa ChaotixRecompiled (`docs/AUDIO_MIX.md` de ese repo): un canal FM al máximo llega a ±8191 y una voz PSG a ±2304, es decir PSG/FM ≈ 0,28. La salida va a la tasa nativa del YM2612 (MCLK/144 ≈ 53 267 Hz). Medido con el motor rápido: voz PSG/FM = 0,29, y con `--exact` (Nuked) 0,36. Antes la voz PSG sonaba 1,65 veces más fuerte que un FM al máximo; si prefieres ese balance, usa `--psg-gain 6.9` (en la app el balance está fijo).

## Chips de PicoDrive en el compositor

El botón «Chips: ymfm / PicoDrive» del compositor cambia el sonido FM/PSG al YM2612 y al SN76489 del núcleo de PicoDrive (`libsmpspico`), manteniendo mi secuenciador SMPS: la canción suena como la reproduciría PicoDrive, sin necesitar una ROM. El DAC (batería) se suma aparte, como hace PicoDrive. En PC: `smps-player cancion.bin --pico-chips --pico-lib RUTA/libsmpspico.so`. Límites: el FM de PicoDrive no se puede silenciar por canal (el PSG sí), y comparte el chip FM con la consola emulada, así que al activarlo se cierra la sesión de ROM de la pantalla principal. Medido con la batería de una canción: la energía por ventana coincide con ymfm dentro del 2 %.

## Compilar disassembly (.bat) en el teléfono

El botón **Compilar disassembly (.bat)** de la app principal construye una ROM desde un disassembly
(p. ej. `skdisasm`) sin Windows:

1. *Elegir script*: el `.bat` (p. ej. `buildSK.bat`) o el `.lua` (`buildSK.lua`) que construye la ROM.
2. *Elegir carpeta del disassembly*: se copia al almacenamiento de la app (la primera vez tarda; luego solo
   lo que cambió; se omiten `.git` y los binarios de otras plataformas de `build_tools`).
3. **Iniciar**: el script se busca dentro de la carpeta y se ejecuta desde su directorio; el registro sale en
   pantalla. Lo generado (ROM, `.lst`, `.log`...) vuelve a la carpeta original y se puede abrir en el emulador.

Cómo funciona: un intérprete mínimo de `.bat` (`BatRunner`: ECHO, SET, CD, IF, GOTO, CALL, `&&`/`||`,
DEL/COPY/MOVE...) traduce `lua.exe`, `asw.exe`/`asl` y `p2bin.exe` a ejecutables propios compilados para
Android (armeabi-v7a y arm64) desde el código fuente: Lua 5.4, AS de Clownacy (`asl-releases`, GPL-2) y
`p2bin` de Clownacy. `skdisasm` trae solo binarios aarch64, por eso hace falta compilarlos también para
armeabi-v7a. Los scripts `build*.lua` buscan las herramientas por sistema/arquitectura; la app les da
`BUILD_TOOLS_DIR` y un `uname` que responde "Android".

Las herramientas se descargan y generan con `buildtools/prepare.sh <carpeta>`; el CI lo hace solo
(`BUILDTOOLS_SRC=<carpeta>` para compilar la APK a mano). Verificado en PC: `buildSK.bat` de skdisasm
produce la ROM de S&K idéntica a la del build directo. **Sin verificar en el teléfono**: ejecución de los
binarios desde `nativeLibraryDir`, tiempo y memoria del ensamblado en un Moto C, y programas de PC que no
sean esos tres (se avisa de que no están disponibles).

Nota: las etiquetas del `.asm` exportado (`<nombre>_Header`, `<nombre>_FM1`, `<nombre>_Voices`...) usan el
nombre del archivo guardado. Si metes varias canciones en el mismo disassembly, cada una debe tener un nombre
distinto; si no, AS da "symbol double defined".

## Editor de sprites .nem y crudos

Botón **Editor de sprites (.nem / crudos)** de la pantalla principal: abre un `.nem` (Nemesis, el de
Sonic 1/2/3&K) o un archivo crudo de baldosas (4 bits, 32 bytes por baldosa de 8x8) y lo muestra como hoja
de baldosas (8–40 columnas). Se detecta el formato solo y se puede forzar con el botón *Formato*.
Tocar una baldosa abre el editor de píxeles (bloques de 1×1 hasta 4×4 baldosas tal como se ven en la hoja).
Paleta: gris, colores o la de un archivo (CRAM de Mega Drive de 32 bytes por línea; se cambia de línea
tocando *Paleta*). *+ baldosa* / *− baldosa* añaden o quitan baldosas al final. **Guardar** escribe el mismo
formato (Nemesis recomprimido, o crudo). Comprobado en PC: los 152 `.nem` de skdisasm se descomprimen, se
recomprimen y vuelven a dar exactamente los mismos datos.

**Importar PNG → baldosas**: convierte una imagen en baldosas de 4 bits (basado en `BitmapToTiles` de SonLVL), con
vista previa. Colores: conservar los índices de un PNG indexado, crear una paleta nueva de 15 colores de Mega Drive,
o ajustar a la paleta cargada (línea actual, o la mejor línea por baldosa si se crea mapa). Orden por filas o por
columnas (sprites). Siempre se crea el mapa Enigma que rearma la imagen con esas baldosas (*Guardar mapa*); *Quitar baldosas repetidas* además detecta las espejadas.
Se pueden reemplazar las baldosas abiertas o añadir al final. *Guardar paleta* escribe la paleta creada.

**Mapas Enigma (.eni)**: en el mismo editor, *Cargar mapa Enigma* descomprime un mapa de baldosas
(`Enigma.java`, traducción del `EniDec` de s2disasm; comprobado con los 35 `.eni` de skdisasm: todos terminan
justo donde acaba el archivo) y *Ver: hoja/mapa* alterna entre la hoja de baldosas y el mapa dibujado con las
baldosas y la paleta cargadas (flips y línea de paleta incluidos; las baldosas que faltan salen en magenta).
Pide la «baldosa inicial» (la que el juego suma al cargarlo) y el ancho se elige con el selector (se
adivina: 1120 entradas → 40 de ancho). Tocar una celda muestra su baldosa, paleta y flips. Solo lectura: de
momento no se recomprime a Enigma.

**Kosinski y KosinskiM**: el editor también abre `.kos` (Kosinski) y `.kosm` (Kosinski con módulos de 0x1000
bytes, el de Sonic 3&K) y los guarda en el mismo formato (`Kosinski.java`: descompresor según `KosDec` de
s2disasm, compresor propio). Se detecta por la extensión o por el contenido y el botón *Formato* alterna
Crudo → Nemesis → Kosinski → KosinskiM. Si los datos no son múltiplo de 32 bytes (p. ej. bloques o
chunks en `.kos`) los bytes sobrantes se conservan al guardar. Comprobado con skdisasm: los 129 `.kos` y los
211 `.kosm` se descomprimen terminando justo al final del archivo y al recomprimir dan los mismos datos
(el compresor ocupa ~0,3 % más que el original). En los `.kosm` el último módulo puede traer más datos que
los de la cabecera (`Starpost Stars`): se recortan a lo que declara.

**Editar desde el mapa Enigma**: en la vista de mapa, tocar una celda abre un menú:
- *Editar los gráficos*: abre el editor de píxeles con el bloque de celdas que ves (1×1 … 4×4, el selector
  «Editar» de arriba), con flips y paleta de la celda aplicados. Al aplicar, los píxeles vuelven a las
  baldosas deshaciendo el flip, así que los cambios quedan en el `.nem/.kos/.kosm/crudo` cargado (se guarda
  con *Guardar*). Si una misma baldosa sale varias veces en el bloque, gana la última celda editada.
- *Cambiar la entrada del mapa*: baldosa, línea de paleta, prioridad y flips de esa celda.
- **Guardar mapa**: recomprime a Enigma (`Enigma.encode`). Comprobado con los 35 `.eni` de skdisasm: al
  recomprimir y descomprimir dan las mismas entradas (el resultado ocupa ~13 % más que el original, no usa
  la copia incremental de 6 bits).

**Pintar en el mapa**: con un mapa Enigma cargado, *Pintar en el mapa (todo el mapa)* abre a pantalla
completa todo el mapa compuesto como un solo lienzo (baldosas, flips y líneas de paleta ya aplicados) para
pintar sin ir baldosa por baldosa. Herramientas: lápiz, cuentagotas y relleno; *Pintar/Mover* para
desplazarse, zoom y *Colores: paleta N* para ver los colores de cada línea de paleta. Al *Aplicar*, solo las
celdas modificadas se escriben en sus baldosas deshaciendo el flip; las copias de una misma baldosa se
actualizan juntas (si dos copias se editaron distinto, gana la última y se avisa). Luego *Guardar* escribe
el archivo de gráficos. El editor de píxeles usa ahora un bitmap en caché, así que también va más fluido.

## Editor de levels (S1 / S2 / S3K)

Botón **Editor de levels** en la pantalla principal. Se elige el juego arriba y se abren los archivos del disassembly
(cada ranura tiene su formato por defecto —se puede cambiar—: S1 baldosas Nemesis, bloques Enigma, chunks Kosinski;
S2 baldosas Nemesis, bloques/chunks/layout Kosinski; S3K baldosas KosinskiM, bloques/chunks Kosinski, layout crudo).

- **Layout**: Mover (arrastrar, pellizcar para zoom), Pintar (arrastrando), Gotero, Goma (vacía celdas del layout); botón Plano FG/BG. La tira inferior elige el chunk.
- **Chunks / bloques / baldosas**: *Editar chunk* → tocar un bloque (índice, flips, solidez; desde ahí se edita el bloque y sus baldosas con paleta, flips y editor de píxeles). *Duplicar chunk*.
- **Primario + secundario**: en baldosas, bloques y chunks, el botón **+** de la fila añade otro archivo (por ejemplo el secundario de la zona) y pide la posición donde se coloca (por defecto, a continuación). Los índices de bloques, chunks y layout cuentan todos los archivos juntos. *Guardar* escribe cada archivo por separado.
- **Borrar chunk** (renumera el layout: las celdas que lo usaban quedan vacías) y **Loop** (S1: marca/desmarca el flag de loop del layout, se ve como un cuadro amarillo).
- **Entidades**: *Entidad* (seleccionar y arrastrar), *+Objeto*, *+Anillo*, *Editar* (id/subtipo hex, flips, respawn) y *Borrar*.
- **ROMs sin disassembly**: **Abrir ROM** busca en la ROM todos los bloques comprimidos (Nemesis, Kosinski, KosinskiM; unos 0,4 s en una ROM de 2 MB, con casi todos los bloques reales encontrados). Después, en cada ranura, *Desde la ROM: elegir de la lista* muestra los bloques (posición, formato, tamaños y una pista de qué pueden ser) con vista previa como hoja de baldosas; los datos sin comprimir (layout, objetos, anillos, paleta) se cargan por posición en hexadecimal. Elegí antes el juego (S1/S2/S3K) según el formato de la ROM. **Guardar todo en carpeta** escribe un archivo por cada cosa cargada, ya recomprimida, y un `LEEME.txt` con la posición de origen de cada uno en la ROM. Al pulsarlo elegís el **formato de destino** (S1, S2, S3K, CD o Chaotix): si es otro distinto del abierto, el nivel se convierte (chunks de 256 px ↔ 128 px con el layout reescalado, bits de flip y colisión, formato de layout, objetos y anillos) y se guarda con las compresiones de ese juego. Lo que no tiene equivalente se explica en el `LEEME.txt`. Al pasar de chunks de 128 px (S2/S3K/Chaotix/Nick Arcade) a 256 px (S1/CD), los chunks se juntan **según cómo están colocados en el layout** (2×2 vecinos → un chunk de 256 px, repetidos unificados); se prueba la alineación del 2×2 que menos chunks distintos da (y si hace falta se desplazan 128 px el layout, los objetos, los anillos, el inicio y los límites). Si aun así salen más de 128, se **funden de a pares** los chunks más parecidos entre sí (el de menos uso × diferencia, así los casi idénticos se unifican primero), dando al FG 3 veces más peso que al BG, hasta llegar a 128 (probado con Botanic Base 1 de Chaotix: 23 chunks fundidos). No se renumeran bloques ni baldosas sin uso para no desincronizar la colisión.
  **Tope propio de chunks:** en «Guardar todo en carpeta» el botón «Límite de chunks…» fija el máximo de chunks de 256 px (incluido el 0 en blanco) para convertir a S1/CD, por ejemplo 84 si el hack no tiene RAM para más; se recuerda entre sesiones. 0 = el máximo del juego (128).
- **Guardar**: cada ranura tiene su botón y se vuelve a comprimir con el formato elegido.

Verificado en servidor con ida y vuelta byte a byte de los archivos reales del disassembly (layout, objetos, anillos, compresiones);
en el teléfono aún no está probado. Los formatos de chunk, bloque, objeto y layout se contrastaron con el código fuente de SonLVL.

## Convertidor ASM → C (SGDK)

Botón **Convertidor ASM → C (SGDK)**: abrís un `.asm` de 68000 en sintaxis AS (por ejemplo un objeto de `_incObj` de s1disasm) y genera un `.c` para SGDK.

Es una **traducción fiel**, no una decompilación "bonita": cada rutina (etiqueta global) pasa a una función C; los registros `d0–d7/a0–a7` son variables globales; las etiquetas locales son `goto`; `bsr/jsr` son llamadas; las condiciones se arman a partir de la última instrucción que tocó los flags (`cmp`, `tst`, `add`…); las tablas de saltos (`dc.w Rutina-Tabla`) pasan a un arreglo de punteros a función; los `dc.b/w/l` pasan a arreglos; `if/else/endif` pasan a `#if`. Cada instrucción lleva su línea original como comentario.

Lo que no sabe traducir (flags que vienen de otra rutina, `bsr` a etiquetas locales, datos mezclados con código, instrucciones de supervisor) queda como comentario `TODO`. Las constantes (`equ`) pasan a `#define`; los símbolos que vienen de otros archivos hay que definirlos.

Probado con los 127 archivos de `_incObj` de s1disasm (16 391 instrucciones, 111 pendientes): 126 compilan como C sin errores. Se comprobó el comportamiento con un caso de prueba (bucle, flags, `ext`, `swap`, `neg`).

### Detección automática de niveles en una ROM

Tras *Abrir ROM*, el botón **Niveles** busca tablas de punteros a datos comprimidos (Nemesis/Kosinski/KosinskiM) y los agrupa por nivel (baldosas, bloques, chunks); al elegir uno se cargan los tres de un toque. Para el layout, en los slots de layout aparece **detectar layouts**. Funciona solo si la ROM mantiene tablas de punteros estilo S1/S2/S3K; los roles se deducen por tamaño, así que conviene revisar y corregir con *por posición (hex)*.

### Convertidor C → ASM (sintaxis AS)

Botón **Convertidor C → ASM (AS)**: abrís el `.s` que genera `m68k-elf-gcc -S` y lo convierte a la sintaxis de AS (la de los disasm de Sonic): registros sin `%`, `jXX`→`bXX`, `dc.b/dc.w/dc.l`, `align`, secciones ordenadas (.text, .rodata, .data, .bss), etiquetas `.L3`→`_L3`, pc-relativo y MIT (`a0@+`). Lista los símbolos externos (libgcc/SGDK). Verificado ensamblando la salida con `asl` en tres niveles de optimización (-O0/-O2/-Os). Los `.s` se generan con el toolchain de `smps-player-toolchain.yml` (todavía no integrado en la app).

### Compilar C con SGDK en el teléfono

Botón **Compilar C (SGDK) → ROM / ASM**. El workflow `smps-player-toolchain` compila `m68k-elf-gcc` 13.2 + binutils 2.42 (68000) para Android armv7 y la librería `libmd.a` de SGDK; el workflow del APK lo mete como asset (`m68k-sgdk.zip`, ~28 MB). La primera vez la app lo descomprime en su carpeta y corre gcc/ld directamente.

- **Carpeta → ROM**: elegís la carpeta del proyecto (`.c`, `.h`, `.s`, recursivo); compila, enlaza con `md.ld` + `libmd.a`, aplica el equivalente de `sizebnd` (relleno a 128 KB + checksum) y guarda el `.bin`.
- **Carpeta → ASM (AS)**: `gcc -S` + conversor GnuToAs.
- **Ejemplo hola mundo**: el sample de SGDK.
- Limitaciones: sin recursos `.res` (rescomp es Java), sin Z80 propio (`.s80`), sin LTO. En Android 10+ ejecutar binarios de la carpeta de la app puede estar bloqueado; en Android 7 funciona.

### Editor de paletas

Botón **Editor de paletas**: 4 líneas x 16 colores de Mega Drive (9 bits, 3 por canal). Tocás un color y lo ajustás con sliders R/G/B o escribiendo el hex 0BGR. Abre `.bin` crudo (big-endian) o texto `.asm`/`.c` con `$XXXX`/`0xXXXX`; guarda `.bin`; exporta a `dc.w` o a C de SGDK (`PAL_setPalette`). Incluye degradé entre dos colores, copiar/pegar color y línea, invertir, aclarar/oscurecer, fundido a negro, grises y deshacer.

**Imágenes de objetos de SonED2** (menú *Objetos → Importar imágenes SonED2…*): el desensamblado de S1/S2 trae en `Utility Project Files/Legacy Utility Project Files.zip` las definiciones de objetos de SonED2 (`objdef/s1obj.lst` + hojas `.pcx`). Elegí ese `.zip` directamente (o el `.lst` y los `.pcx` sueltos, seleccionándolos juntos): la app lee el listado, recorta de las hojas el primer sprite de cada objeto y lo dibuja en el mapa en vez del cuadro de color. Se guardan por juego en el almacenamiento de la app; «Quitar imágenes SonED2» las borra. Un gráfico definido desde la ROM («Gráficos de objetos») tiene prioridad. Probado con los zips de s1disasm (47 objetos) y s2disasm (15 objetos).

## Colisión al convertir de juego

En «Colisión ▸» hay una opción nueva: **Abrir colisión de Chaotix (tipo por bloque)** (archivo de 2048 bytes del disasm, p. ej. `Collision (1, 2).bin`). Al usar «Guardar todo en carpeta» con otro juego de destino, además de convertir el nivel se escriben los archivos de colisión:
- **Chaotix → S1/S2/S3K/CD:** el byte por bloque de Chaotix es un índice a una tabla de baldosas de colisión (**1 = sólido, 0 = sin colisión**, 2 o más = pendientes, como usan los niveles reales; la entrada 0 de la tabla es un bloque lleno y la 1 el vacío, por eso al convertir se intercambian; la colisión solo cuenta donde la palabra del chunk tiene bits de solidez). Las tablas son `HMaps.bin` (alturas, 4096 B), `HMapsR.bin` (alturas rotadas, 4096 B) y `Angles.bin` (256 B), que vienen en la carpeta `Collisn` del proyecto SonED2 de Chaotix (y están en la ROM a partir de `$92C000`). Cargalas con «Colisión ▸ Abrir alturas», «Abrir ángulos» y «Abrir alturas rotadas de Chaotix»: al convertir se usan tal cual (intercambiando las baldosas 0 y 1 para que 0 sea vacío como en Sonic), así se conservan las pendientes. Sin tablas, todo índice distinto de 0 pasa a bloque sólido completo. Solo se convierte el primer plano de colisión (1024 bloques); los índices ≥ `$F0` (giro/espejo en Chaotix) se avisan.
  **Sin tocar las tablas del hack (recomendado para S1):** en S1 las tablas de colisión son una sola para todo el juego, y reemplazarlas rompe los niveles que ya existen. En «Colisión» cargá también las tablas de **destino** («Destino Sonic: alturas / rotadas / ángulos», p. ej. `Collision Array (Normal)`, `(Rotated)` y `Angle Map` de tu hack): al convertir, cada baldosa de Chaotix se reemplaza por la más parecida de esas tablas (el vacío va a la 0, los bloques llenos a una baldosa llena) y solo se escribe el índice del nivel. Las baldosas poco parecidas (error medio ≥ 2 de altura) se **agregan** a los huecos libres de las tablas de destino (baldosas vacías distintas de la 0, empezando por las más usadas; en S1 original quedan 247–250), sin tocar ninguna existente; en ese caso la conversión también escribe `Collision array 1/2.bin` y `Collision angles.bin` con las baldosas nuevas, que hay que usar en el hack. Las que no entran quedan con la más parecida y el aviso las lista.
- **S1/S2/S3K/CD → Chaotix:** el índice cargado se reduce a vacío/sólido (`Collision types.bin`).
- **Entre juegos de Sonic:** se copian alturas, ángulos e índice cargados tal cual (el array 2 rotado no se genera).
Probado con los archivos de Botanic Base; no con el juego corriendo.

## Sonic Spinball (parcial)

Compresión **SSC** de Spinball (LZSS con ventana de 4096 bytes, formato de SpinTool de Eggplant891) disponible como formato más en todos los selectores de compresión (extensión `.ssc`): se pueden abrir y guardar los tilesets de los niveles de Spinball como baldosas. El compresor busca repeticiones (SpinTool solo escribe literales), así que lo guardado ocupa menos y lo lee igual; pasa pruebas de ida y vuelta, pero **no está probado con una ROM real de Spinball**. **Modo «Sonic Spinball» en el editor de niveles** (nuevo, sin probar con ROM real): elegilo en la lista de juegos. Baldosas = SSC; «Pinceles 4×4» = los pinceles crudos (32 bytes cada uno), que el editor convierte a bloques de 2×2 baldosas (sin repetidos) y chunks de 2×2 bloques; el layout son palabras sin cabecera (pincel 10 bits, flip H `0x800`, flip V `0x1000`) y, como el ancho no está en el archivo, se pregunta al abrirlo (se propone uno). Se edita un plano por vez (el FG y el BG de Spinball son archivos distintos). Los botones «Flip H/V» eligen con qué flips se pinta, el gotero los copia y «Voltear» alterna los flips de las celdas. No hay objetos, colisión ni paleta de Spinball, y no se puede convertir de/hacia otros juegos (el aviso lo dice).

## Sonic 3D Blast (parcial)

Compresión **RNC método 1** (Rob Northen, Huffman + LZ) de Sonic 3D Blast como formato más de los selectores (extensión `.rnc`). El descompresor está verificado con el CRC16 que lleva cada bloque: los 66 bloques RNC de las cabeceras de nivel de la ROM europea/mundial (objetos, colisión y gráficos de los 22 niveles, cabeceras en `$1AB62` según sonicretro/s3ddisasm) salen con el CRC correcto, y los gráficos son múltiplos de 32 bytes (baldosas). El compresor solo escribe literales (válido para el formato, pero no reduce el tamaño) y **no está probado con el cargador del propio juego**. No hay modo «Sonic 3D Blast» en el editor de niveles: los niveles son isométricos (mapa de 128×128 celdas con altura, mapeos de 32×32, objetos con coordenadas 16.16) y no encajan en el modelo bloque/chunk de este editor; además el formato del layout está sin documentar en s3ddisasm.

## Niveles de Sonic CD y Knuckles' Chaotix

El editor de niveles tiene dos juegos más en el selector:

- **Sonic CD**: baldosas y bloques en Nemesis, chunks 256x256 sin comprimir (como Sonic 1, con el chunk 0 en blanco), layouts FG/BG con cabecera `[ancho-1, alto-1]` y flag de loop. Los objetos son de 8 bytes (flip X/Y, "recordar", subtipo, subtipo 2 y las zonas de tiempo Presente/Pasado/Futuro); los anillos son objetos normales (ID 0x10), así que no hay archivo de anillos. Basado en el código de SonLVL.
- **Sonic 2 Nick Arcade (prototipo)**: baldosas en Nemesis; bloques 16x16 y chunks 128x128 (estilo S2) sin comprimir; layouts FG/BG en archivos separados con cabecera `[ancho-1, alto-1]`, 1 byte por chunk, sin flag de loop (máximo 128×16); objetos de 6 bytes con el formato de Sonic 1 (id de 7 bits + bit de recordar) y anillos como Sonic 2. Basado en el código de SonLVL (`S2NA`); no probado contra una ROM real del prototipo. Disponible también como destino de «Guardar todo en carpeta».
- **Knuckles' Chaotix**: formatos confirmados con el desensamblado de sonicretro/chaotix (probado renderizando Botanic Base 1 completo): baldosas en Nemesis; bloques 16x16 (4 palabras) y chunks 128x128 (8x8 palabras, estilo S2: bloque 0x3FF, flip X 0x400, flip Y 0x800, solidez en los 4 bits altos) en Enigma; layout en Enigma, sin cabecera, 1 byte por chunk (índice directo, el ancho sale de la tabla de límites del nivel: al abrir el layout el editor lo adivina y te deja cambiarlo). Los archivos "Primary" y "Secondary" se cargan uno tras otro con el botón "+" de cada ranura. Objetos de 8 bytes (X, Y de 16 bits, ID×4, subtipo + subtipo 2 + flags). Sin archivo de anillos. Pendiente: paletas (están en la parte 32X) y colisión.

## Paletas de la ROM

Tras *Abrir ROM*, el botón **Paletas** busca la tabla de paletas de Sonic 1/2 (entradas de 8 bytes: puntero, destino en CRAM, nº de palabras largas) en cualquier ROM, lista las paletas con sus colores y, al tocar una, la aplica en su línea del editor (p. ej. la de Sonic en la línea 0 y la del nivel en las líneas 1–3). Las ROMs de S3&K usan otra tabla y por ahora no se detectan.

## Editor de niveles: layout, datos del nivel y colisión

- **Herramientas del layout**: *Selección* (arrastrar un rectángulo), *Balde* (rellena una zona de celdas iguales), *Copiar / Cortar / Pegar* (tocá la celda de destino = esquina superior izquierda), *Rellenar sel.*, *Vaciar sel.*, *Voltear ↔ / ↕* de la selección, *Deshacer / Rehacer* (hasta 300 pasos, cada trazo cuenta como uno) y *Rejilla*.
- **Datos del nivel**: botón *Inicio* (tocá o arrastrá en el mapa para fijar la posición inicial) y *Datos del nivel*: abre un registro de un archivo o de la ROM (dirección en hex) en formato inicio X/Y (4 bytes), tamaño S1 (12 bytes), límites (8 bytes) o Chaotix (14 bytes: cámara X/Y, ancho y alto en chunks de 128 px, 4 palabras extra). Al aplicar se dibujan los límites (rectángulo celeste) y el inicio (cruz verde); se puede guardar el registro editado.
- **Colisión** (botón *Colisión*): 256 baldosas de 16 columnas (altura con signo: positivo desde abajo, negativo desde arriba), pintadas con el dedo; ángulo por baldosa (a mano o automático para suelos); índice bloque → baldosa; voltear, copiar/pegar y deshacer. Guarda *alturas* (array 1), *rotado* (array 2, generado con el mismo algoritmo que SonLVL), *ángulos* e *índice*. Los formatos son los de S1/S2/S3&K (4096 + 4096 + 256 bytes).

### Colisión dentro del editor de niveles

El botón **Colisión ▸** del editor de niveles carga los datos de colisión (alturas, ángulos e índice bloque → baldosa, desde archivos o desde direcciones de la ROM) y **Ver colisión** los dibuja sobre el mapa: cian = sólido completo, verde = solo la parte de arriba, naranja = solo laterales/techo, respetando los flips del bloque. Con **Col. gotero** tocás un bloque del mapa y se elige su baldosa de colisión; con **Col. pincel** asignás la baldosa elegida a los bloques que toques (cambia el índice, así que afecta a todos los lugares donde se use ese bloque). La pantalla de edición de baldosas (*Colisión ▸ Editor de baldosas*) comparte los mismos datos. Por ahora se muestra solo el camino de colisión 1.

## Visualizador de objetos

El botón **Objetos ▸** del editor de niveles muestra los objetos con su nombre (el catálogo sale de las definiciones de objetos de SonLVL, por juego y por zona, porque una misma ID significa cosas distintas según la zona):

- **Mostrar nombres en el mapa** y color distinto por tipo de objeto.
- **Objetos de este nivel**: lista agrupada por tipo con la cantidad; tocás uno y el mapa se centra en él.
- **Catálogo**: elegís un objeto por nombre y se añade con la herramienta *+Objeto*; el editor de un objeto también tiene «Elegir del catálogo».
- **Zona de nombres**: se cambia a mano (en Sonic 1 se pone sola al elegir un nivel de la lista *Niveles*).

Juegos con catálogo: Sonic 1, Sonic 2, Sonic 3&K (las IDs de S3 y de S&K pueden no coincidir en algunas zonas; elegí la zona), Sonic CD (solo los 11 objetos de las definiciones de Palmtree Panic 1 de SonLVL). (No dibuja los sprites del objeto, solo cuadro de color con nombre.)

### Gráficos de objetos
En «Objetos ▸ → Gráficos de objetos…» se define, por ID de objeto, dónde está su arte en la ROM (dirección + formato), la tabla de mapeos y el cuadro (mapeos de S1, S2 o S3&K). El mapa dibuja entonces el sprite real (con la paleta del editor) en vez de la caja de color. Las definiciones se guardan por juego. Requiere abrir la ROM.

### Mapeos y animación de sprites
Pintar sobre los mapeos: con «Pintar: sí» el dedo pinta píxeles directamente sobre el sprite armado (con el contorno de cada pieza encima), con el color elegido de la tira de 16 colores de la paleta de la pieza; respeta flips y DPLC y escribe en el arte. «Deshacer» guarda hasta 40 pasos. Al volver a la pantalla de baldosas, el arte pintado se aplica solo.

Zoom: pellizco con dos dedos (que también mueven la vista), botones Zoom −/+ y Ajustar; con zoom alto aparece la cuadrícula de baldosas y de píxeles.

En el editor de baldosas, «Mapeos y animación de sprites» (acepta también los `.asm` de `_maps` y `_anim` del desensamblado de S1; guarda en binario o en ASM): abrís (o traés de la pantalla anterior) el arte y la paleta, cargás un archivo de mapeos (S1, S2 o S3&K), opcionalmente su DPLC, y ves cada cuadro. Tocá una pieza y arrastrala para moverla; «Editar pieza» cambia posición, tamaño, baldosa, paleta y flips; podés agregar, duplicar y quitar piezas y cuadros, y «Guardar mapeos» reescribe el binario. Para animar: «Secuencia…» (lista de cuadros + velocidad) o «Cargar animaciones» (guiones de animación de S1/S2). El DPLC solo se lee, no se edita.

### Reordenar chunks
En el editor de niveles, «Reordenar» (junto a Duplicar y Borrar chunk): subir o bajar una posición, mover a una posición, intercambiar con otro chunk u ordenar por uso. El layout se renumera solo para que el nivel se vea igual; el historial de deshacer del layout se vacía.

### Editor de colisión (novedades)

- **Col. editar** (herramienta del editor de niveles): tocás un bloque del mapa y se abre el editor de colisión en ese bloque; al volver, la capa roja se actualiza.
- **Modo Chaotix**: si el juego del editor es Chaotix, el editor trabaja con el tipo por bloque (0 sin colisión, 1 sólido, 2+ pendientes de HMaps). Las baldosas 0 y 1 son fijas; se guarda como `Collision.bin`, `HMaps.bin`, `HMapsR.bin`, `Angles.bin`.
- **Arte del bloque** (botón «Arte ◐»): el dibujo de 16×16 del bloque se ve detrás de las alturas.
- **Retocar el resultado de la conversión** (Colisión ▸): después de convertir Chaotix → Sonic se pueden abrir las tablas e índice resultantes (con las baldosas agregadas) para corregirlas y guardarlas.

### Jugar / Demos

El botón **▶ Jugar / Demos** del editor de niveles abre el nivel y lo deja jugar con la física de Sonic 1 (portada de `_incObj/01 Sonic.asm` y de los sensores `FindFloor`/`FindWall`): aceleración, frenado, salto de altura variable, bola, pendientes, caídas, paredes y techos. Usa el índice de colisión, las alturas y los ángulos que tengas cargados, y el sprite de Sonic de las imágenes de SonED2. Controles táctiles provisorios (cruceta y A/B/C).

- **● Grabar / ■ Parar**: graba cada cuadro como en el original (pares *botones, duración-1*).
- **▶ Reproducir**: vuelve a correr la demo grabada (o una abierta).
- **Guardar .bin**: la demo en el formato de S1; **Guardar .asm**: líneas `demoinput RC, $62` para pegar en `demodata/`.
- **Abrir demo**: carga un `.bin` de demo y lo reproduce.

Todavía no hay objetos, anillos, enemigos, loops (el cambio de chunks) ni spindash; la cámara es más simple que la de S1. Funciona con niveles de chunks de 256 px (S1/CD). Probado con GHZ1 del desensamblado: corre por el suelo, sube pendientes y choca con las paredes.

## Python en "Compilar disassembly"

La APK incluye Python 3.11 con Pillow (Chaquopy). Desde un `.bat` se puede usar `python script.py` (o `py`, `python3`), y también elegir un `.py` directamente. Si el disassembly tiene `32X/sh2/mars_bgs.py`, los fondos se convierten desde los PNG antes de compilar. Python se ejecuta dentro de la app: no hay `subprocess` ni un ejecutable `python`.

Para compilar la APK hace falta Python 3.11 en la máquina de compilación.
