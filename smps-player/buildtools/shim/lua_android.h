/* bionic < API 24 no declara fseeko/ftello: Lua usa fseek/ftell (ROMs < 2 GB, de sobra). */
#ifndef LUA_ANDROID_SHIM_H
#define LUA_ANDROID_SHIM_H
#define l_fseek(f,o,w)  fseek(f,o,w)
#define l_ftell(f)      ftell(f)
#define l_seeknum       long
#endif
