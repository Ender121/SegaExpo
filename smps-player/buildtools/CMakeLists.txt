# Herramientas de compilación que corren en el teléfono: lua (para los scripts build*.lua),
# asl (AS Macro Assembler, de Clownacy) y p2bin. Se compilan como ejecutables pero se llaman
# libX.so para que Gradle los empaquete en nativeLibraryDir (desde donde Android los deja ejecutar).
# BUILDTOOLS_SRC = carpeta generada por prepare.sh
if(NOT BUILDTOOLS_SRC)
  return()
endif()
set(B ${CMAKE_CURRENT_LIST_DIR})
if(ANDROID)
  set(CMAKE_EXE_LINKER_FLAGS "${CMAKE_EXE_LINKER_FLAGS} -Wl,-z,max-page-size=16384")
endif()
include(${B}/asl_sources.cmake)

# --- Lua ---
set(LUA_SRC ${BUILDTOOLS_SRC}/lua)
file(GLOB LUA_ALL ${LUA_SRC}/*.c)
list(FILTER LUA_ALL EXCLUDE REGEX "(luac|onelua|ltests)\\.c$")
add_executable(bt_lua ${LUA_ALL})
target_compile_definitions(bt_lua PRIVATE LUA_USE_POSIX)
target_compile_options(bt_lua PRIVATE -w)
if(ANDROID)
  target_compile_options(bt_lua PRIVATE -include ${B}/shim/lua_android.h)
endif()
target_link_libraries(bt_lua PRIVATE m)
set_target_properties(bt_lua PROPERTIES OUTPUT_NAME "liblua.so")

# --- asl ---
set(ASL_DIR ${BUILDTOOLS_SRC}/asl)
set(ASL_FILES "")
foreach(f ${ASL_SOURCES})
  list(APPEND ASL_FILES ${ASL_DIR}/${f})
endforeach()
add_executable(bt_asl ${ASL_FILES})
target_include_directories(bt_asl BEFORE PRIVATE ${B}/shim ${ASL_DIR})
target_compile_definitions(bt_asl PRIVATE INCDIR="/nonexistent" LIBDIR="/nonexistent")
target_compile_options(bt_asl PRIVATE -w -O2)
target_link_libraries(bt_asl PRIVATE m)
set_target_properties(bt_asl PROPERTIES OUTPUT_NAME "libasl.so")

# --- p2bin (Clownacy) ---
add_subdirectory(${BUILDTOOLS_SRC}/p2bin ${CMAKE_BINARY_DIR}/bt_p2bin)
set_target_properties(p2bin PROPERTIES OUTPUT_NAME "libp2bin.so")
