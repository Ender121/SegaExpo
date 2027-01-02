cmake_minimum_required(VERSION 3.18)
project(smpsjni C CXX)

set(CMAKE_C_STANDARD 99)
set(CMAKE_CXX_STANDARD 14)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
# Siempre optimizado (también en depuración): el audio en tiempo real lo necesita.
set(CMAKE_C_FLAGS_DEBUG "-O2")
set(CMAKE_C_FLAGS_RELEASE "-O3 -DNDEBUG")
set(CMAKE_CXX_FLAGS_DEBUG "-O2")
set(CMAKE_CXX_FLAGS_RELEASE "-O3 -DNDEBUG -fno-exceptions -fno-rtti")

# Motor exacto Nuked (opcional; el motor por defecto es ymfm). -DWITH_NUKED=OFF lo quita.
option(WITH_NUKED "Incluir el motor exacto Nuked" ON)

set(S ${CMAKE_CURRENT_SOURCE_DIR}/../../../../../src)           # smps-player/src
set(T ${CMAKE_CURRENT_SOURCE_DIR}/../../../../../third_party)   # smps-player/third_party

add_library(smpsjni SHARED
  smpsjni.c
  ${S}/picodrv.c ${S}/pico_songs.c ${S}/player.c ${S}/smps.c ${S}/chips.c ${S}/psg_lite.c ${S}/rom.c
  ${S}/ymfm_c.cpp
  ${T}/ymfm/ymfm_adpcm.cpp ${T}/ymfm/ymfm_ssg.cpp)
target_include_directories(smpsjni PRIVATE ${S} ${T}/ymfm)
if(WITH_NUKED)
  target_sources(smpsjni PRIVATE ${T}/nuked-opn2/ym3438.c ${T}/nuked-psg/ympsg.c)
  target_include_directories(smpsjni PRIVATE ${T}/nuked-opn2 ${T}/nuked-psg)
  target_compile_definitions(smpsjni PRIVATE WITH_NUKED)
endif()
target_compile_options(smpsjni PRIVATE -ffunction-sections -fdata-sections)
target_link_libraries(smpsjni PRIVATE m log ${CMAKE_DL_LIBS})

# Modo PicoDrive (opcional): -DPICODRIVE_DIR=<carpeta de notaz/picodrive> compila libsmpspico y la mete en el APK.
# Su licencia es de uso no comercial: no se incluye en el repositorio, el CI la descarga.
set(PICODRIVE_DIR "" CACHE PATH "Carpeta de notaz/picodrive")
if(PICODRIVE_DIR)
  add_subdirectory(${S}/../pico ${CMAKE_BINARY_DIR}/pico)
endif()
target_link_options(smpsjni PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections)

# "Compilar disassembly": lua, asl y p2bin como ejecutables (libX.so). Solo si hay -DBUILDTOOLS_SRC.
set(BUILDTOOLS_SRC "" CACHE PATH "Carpeta creada por smps-player/buildtools/prepare.sh")
if(BUILDTOOLS_SRC)
  add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../../../../../buildtools ${CMAKE_BINARY_DIR}/buildtools)
endif()
