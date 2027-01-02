/* bionic < API 26 no trae nl_langinfo: AS solo lo usa para el formato de fecha de los listados. */
#ifndef SHIM_LANGINFO_H
#define SHIM_LANGINFO_H
#define D_FMT 1
#define T_FMT 2
static inline char *nl_langinfo(int item) { (void)item; return (char *)""; }
#endif
