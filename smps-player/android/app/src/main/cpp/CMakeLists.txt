cmake_minimum_required(VERSION 3.18)
project(smpsjni C)

set(CMAKE_C_STANDARD 99)
# El emulador a nivel de ciclo es pesado: siempre optimizado, también en depuración.
set(CMAKE_C_FLAGS_DEBUG "-O2")
set(CMAKE_C_FLAGS_RELEASE "-O2 -DNDEBUG")

set(ROOT ${CMAKE_CURRENT_SOURCE_DIR}/../../../..)   # carpeta android/ (el código común está en ../src y ../third_party)

add_library(smpsjni SHARED
  smpsjni.c
  ${ROOT}/../src/player.c
  ${ROOT}/../src/smps.c
  ${ROOT}/../src/chips.c
  ${ROOT}/../src/rom.c
  ${ROOT}/../third_party/nuked-opn2/ym3438.c
  ${ROOT}/../third_party/nuked-psg/ympsg.c)
target_include_directories(smpsjni PRIVATE
  ${ROOT}/../src
  ${ROOT}/../third_party/nuked-opn2
  ${ROOT}/../third_party/nuked-psg)
target_link_libraries(smpsjni PRIVATE m log)
target_link_options(smpsjni PRIVATE -Wl,-z,max-page-size=16384)
