#!/bin/sh
# Descarga las fuentes de las herramientas de compilación (AS, p2bin, Lua) y genera los
# mensajes de AS. Uso: prepare.sh <carpeta de salida>   -> luego -DBUILDTOOLS_SRC=<carpeta>
# (Gradle: variable de entorno BUILDTOOLS_SRC). Necesita git y un compilador de C del sistema.
set -e
OUT=${1:?uso: prepare.sh <carpeta>}
mkdir -p "$OUT" && cd "$OUT"
get() { # nombre url commit_o_tag
  if [ ! -d "$1/.git" ]; then
    git init -q "$1"; git -C "$1" remote add origin "$2"
  fi
  git -C "$1" fetch -q --depth 1 origin "$3"
  git -C "$1" checkout -q FETCH_HEAD
}
get asl https://github.com/Clownacy/asl-releases c09c45a09c2bb043c43c327aa83016bdd184218f
get p2bin https://github.com/Clownacy/p2bin 396d050fb0d127fe9fcac9801598543b4a5d8930
git -C p2bin submodule update --init --recursive --depth 1 -q
get lua https://github.com/lua/lua v5.4.7
# Mensajes de AS: rescomp (que corre en este equipo) genera las cabeceras *.rsc que usa el
# código de AS y los *.msg que lee en ejecución.
mkdir -p msg
( cd asl
  cc -O1 -w -o rescomp rescomp.c endian.c strutil.c dynstr.c bpemu.c
  for m in as cmdarg ioerrs; do ./rescomp $m.res -h $m.rsc; ./rescomp $m.res -m ../msg/$m.msg; done )
mkdir -p assets/bt/msg && cp msg/* assets/bt/msg/
ls msg
