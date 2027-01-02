# libsmpspico: nucleo de PicoDrive + smps_pico.c como biblioteca compartida.
# Uso:  cmake -S pico -B build-pico -DPICODRIVE_DIR=/ruta/a/picodrive   (clonado con --recurse-submodules)
# PicoDrive tiene licencia propia (uso NO comercial): no se incluye en este repositorio, se descarga aparte.
cmake_minimum_required(VERSION 3.14)
project(smpspico C)

set(PICODRIVE_DIR "" CACHE PATH "Carpeta de notaz/picodrive")
if(NOT EXISTS "${PICODRIVE_DIR}/pico/pico.c")
  message(FATAL_ERROR "Indica -DPICODRIVE_DIR=<carpeta de picodrive> (git clone https://github.com/notaz/picodrive)")
endif()
set(P ${PICODRIVE_DIR})

set(PICO_SRC
  pico/pico.c pico/cart.c pico/memory.c pico/state.c pico/sek.c pico/z80if.c pico/videoport.c
  pico/draw2.c pico/draw.c pico/mode4.c pico/misc.c pico/eeprom.c pico/patch.c pico/debug.c pico/media.c pico/sms.c
  pico/cd/mcd.c pico/cd/memory.c pico/cd/sek.c pico/cd/cdc.c pico/cd/cdd.c pico/cd/cd_image.c pico/cd/cd_parse.c
  pico/cd/gfx.c pico/cd/gfx_dma.c pico/cd/misc.c pico/cd/pcm.c pico/cd/megasd.c
  pico/32x/32x.c pico/32x/memory.c pico/32x/draw.c pico/32x/sh2soc.c pico/32x/pwm.c
  pico/pico/pico.c pico/pico/memory.c pico/pico/xpcm.c
  pico/carthw/carthw.c pico/carthw/eeprom_spi.c pico/carthw/svp/svp.c pico/carthw/svp/memory.c pico/carthw/svp/ssp16.c
  pico/sound/sound.c pico/sound/resampler.c pico/sound/sn76496.c pico/sound/ym2612.c pico/sound/ym2413.c pico/sound/mix.c
  cpu/fame/famec.c cpu/cz80/cz80.c cpu/drc/cmn.c cpu/sh2/sh2.c cpu/sh2/compiler.c cpu/sh2/mame/sh2pico.c
  unzip/unzip.c
  zlib/gzio.c zlib/inffast.c zlib/inflate.c zlib/inftrees.c zlib/trees.c zlib/deflate.c zlib/crc32.c zlib/adler32.c
  zlib/zutil.c zlib/compress.c zlib/uncompr.c)
list(TRANSFORM PICO_SRC PREPEND "${P}/")

add_library(smpspico SHARED ${PICO_SRC} smps_pico.c)
target_include_directories(smpspico PRIVATE ${P} ${P}/zlib ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_definitions(smpspico PRIVATE
  EMU_F68K _USE_CZ80 FAMEC_NO_GOTOS HAVE_ZLIB __LIBRETRO__ NO_ARM_ASM)
# PicoDrive guarda punteros a funcion como (dir >> 1) en sus tablas de memoria: exige codigo ARM (no Thumb) en ARM de 32 bits,
# porque en Thumb el bit 0 de la direccion vale 1 y se pierde (cuelgue/SIGSEGV al ejecutar el 68000).
if(CMAKE_SYSTEM_PROCESSOR MATCHES "^(arm|armv7|armv7-a|armv7l|armeabi-v7a)$" OR (ANDROID AND ANDROID_ABI STREQUAL "armeabi-v7a"))
  target_compile_options(smpspico PRIVATE -marm)
endif()
# DRC del SH2 (32X) solo donde PicoDrive lo soporta y lo hemos probado.
if(CMAKE_SYSTEM_PROCESSOR MATCHES "x86_64|AMD64")
  target_compile_definitions(smpspico PRIVATE DRC_SH2)
endif()
set_target_properties(smpspico PROPERTIES C_STANDARD 99 C_VISIBILITY_PRESET default)
target_compile_options(smpspico PRIVATE -O2 -fno-strict-aliasing -w)
# El interprete del 68000 (FAME) es una funcion gigantesca: -O1 evita compilaciones eternas en ARM.
set_source_files_properties(${P}/cpu/fame/famec.c PROPERTIES COMPILE_OPTIONS "-O1")
target_link_libraries(smpspico PRIVATE m)
if(ANDROID)
  target_link_options(smpspico PRIVATE -Wl,-z,max-page-size=16384)
endif()
if(UNIX AND NOT APPLE)
  target_link_options(smpspico PRIVATE -Wl,--gc-sections)
endif()
