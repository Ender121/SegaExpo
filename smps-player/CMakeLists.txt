cmake_minimum_required(VERSION 3.14)
project(smps-player VERSION 1.1.0 LANGUAGES C CXX)

set(CMAKE_C_STANDARD 99)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_STANDARD 14)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
if(NOT CMAKE_BUILD_TYPE AND NOT CMAKE_CONFIGURATION_TYPES)
  set(CMAKE_BUILD_TYPE Release)
endif()

option(WITH_SDL2 "Salida de audio en vivo con SDL2" ON)
option(WITH_NUKED "Incluir el motor exacto Nuked (ciclo a ciclo, mas lento)" ON)

# --- ymfm (motor rapido, BSD-3-Clause) ---
add_library(ymfm STATIC
  third_party/ymfm/ymfm_adpcm.cpp
  third_party/ymfm/ymfm_ssg.cpp)
target_include_directories(ymfm PUBLIC third_party/ymfm)
if(NOT MSVC)
  target_compile_options(ymfm PRIVATE -O2 -ffunction-sections -fdata-sections)
endif()

# --- Nuked (motor exacto) ---
if(WITH_NUKED)
  add_library(nuked STATIC
    third_party/nuked-opn2/ym3438.c
    third_party/nuked-psg/ympsg.c)
  target_include_directories(nuked PUBLIC third_party/nuked-opn2 third_party/nuked-psg)
  if(NOT MSVC)
    target_compile_options(nuked PRIVATE -O2)
  endif()
endif()

add_executable(smps-player
  src/main.c src/picodrv.c src/pico_songs.c src/player.c src/smps.c src/chips.c src/psg_lite.c src/ymfm_c.cpp
  src/rom.c src/wav.c)
target_include_directories(smps-player PRIVATE src)
target_link_libraries(smps-player PRIVATE ymfm ${CMAKE_DL_LIBS})
if(WITH_NUKED)
  target_link_libraries(smps-player PRIVATE nuked)
  target_compile_definitions(smps-player PRIVATE WITH_NUKED)
endif()
target_compile_definitions(smps-player PRIVATE SMPS_VERSION="${PROJECT_VERSION}")
if(NOT WIN32)
  target_link_libraries(smps-player PRIVATE m)
endif()
if(NOT MSVC)
  target_compile_options(smps-player PRIVATE $<$<COMPILE_LANGUAGE:C>:-Wall -Wextra> -ffunction-sections -fdata-sections)
  if(NOT APPLE)
    target_link_options(smps-player PRIVATE -Wl,--gc-sections)
  endif()
endif()

if(WITH_SDL2)
  find_package(SDL2 CONFIG QUIET)
  if(NOT SDL2_FOUND)
    find_package(PkgConfig QUIET)
    if(PKG_CONFIG_FOUND)
      pkg_check_modules(SDL2PC QUIET IMPORTED_TARGET sdl2)
    endif()
  endif()
  if(TARGET SDL2::SDL2)
    target_link_libraries(smps-player PRIVATE SDL2::SDL2)
    target_compile_definitions(smps-player PRIVATE HAVE_SDL2)
    message(STATUS "SDL2: encontrado (CMake)")
  elseif(TARGET PkgConfig::SDL2PC)
    target_link_libraries(smps-player PRIVATE PkgConfig::SDL2PC)
    target_compile_definitions(smps-player PRIVATE HAVE_SDL2)
    message(STATUS "SDL2: encontrado (pkg-config)")
  else()
    message(WARNING "SDL2 no encontrado: se compila sin audio en vivo (solo --wav)")
  endif()
endif()

enable_testing()
add_test(NAME render-wav
  COMMAND ${CMAKE_COMMAND}
    -DEXE=$<TARGET_FILE:smps-player>
    -DSRC=${CMAKE_SOURCE_DIR}/tests/beep.bin
    -DOUT=${CMAKE_BINARY_DIR}/test-beep.wav
    -P ${CMAKE_SOURCE_DIR}/tests/run_render.cmake)
add_test(NAME render-wav-z80
  COMMAND ${CMAKE_COMMAND}
    -DEXE=$<TARGET_FILE:smps-player>
    -DSRC=${CMAKE_SOURCE_DIR}/tests/beep_z80.bin
    -DOUT=${CMAKE_BINARY_DIR}/test-beep-z80.wav
    -P ${CMAKE_SOURCE_DIR}/tests/run_render.cmake)
if(WITH_NUKED)
  add_test(NAME render-wav-exact
    COMMAND ${CMAKE_COMMAND}
      -DEXE=$<TARGET_FILE:smps-player>
      -DSRC=${CMAKE_SOURCE_DIR}/tests/beep.bin
      -DOUT=${CMAKE_BINARY_DIR}/test-beep-exact.wav
      -DEXTRA=--exact
      -P ${CMAKE_SOURCE_DIR}/tests/run_render.cmake)
endif()
# Modo PicoDrive (opcional): -DPICODRIVE_DIR=<carpeta de notaz/picodrive> compila libsmpspico y su prueba.
set(PICODRIVE_DIR "" CACHE PATH "Carpeta de notaz/picodrive (clonada con --recurse-submodules) para el modo --pico")
if(PICODRIVE_DIR AND NOT WIN32)
  add_subdirectory(pico)
  add_test(NAME render-pico
    COMMAND ${CMAKE_COMMAND}
      -DEXE=$<TARGET_FILE:smps-player>
      -DSRC=--pico
      "-DEXTRA=--rom|${CMAKE_SOURCE_DIR}/tests/pico_test.bin|--song|05|--pico-boot|30|--pico-lib|$<TARGET_FILE:smpspico>"
      -DOUT=${CMAKE_BINARY_DIR}/test-pico.wav
      -P ${CMAKE_SOURCE_DIR}/tests/run_render.cmake)
  # Los chips de PicoDrive (YM2612 + SN76489) como salida del secuenciador SMPS propio.
  add_test(NAME render-pico-chips
    COMMAND ${CMAKE_COMMAND}
      -DEXE=$<TARGET_FILE:smps-player>
      -DSRC=${CMAKE_SOURCE_DIR}/tests/beep.bin
      "-DEXTRA=--pico-chips|--pico-lib|$<TARGET_FILE:smpspico>"
      -DOUT=${CMAKE_BINARY_DIR}/test-pico-chips.wav
      -P ${CMAKE_SOURCE_DIR}/tests/run_render.cmake)
endif()
install(TARGETS smps-player RUNTIME DESTINATION bin)
