#!/usr/bin/env bash
# traer.sh - trae al PC los videos de CamFerL por USB usando adb pull.
# adb pull va 5-10x mas rapido que arrastrar con el Explorador (MTP).
#
# uso:
#   ./traer.sh            trae lo nuevo y termina
#   ./traer.sh --watch    se queda mirando el movil y trae cada video nuevo solo
#   ./traer.sh --borrar   trae lo nuevo y borra del movil lo ya copiado
#
# variables opcionales: ADB (ruta de adb), DEST (carpeta destino en el PC)

set -u

# Git Bash convierte las rutas /sdcard/... en rutas de Windows antes de llamar a
# adb, y adb acaba buscando el fichero en C:/... Hay que desactivar esa conversion.
export MSYS2_ARG_CONV_EXCL='*'

# Sin ruta propia: adb del PATH (o la de $ADB) y destino en $HOME/Videos
# (o el de $DEST). En Windows/Git Bash: /c/Users/<tu-usuario>/Videos/CamFerL
ADB="${ADB:-adb}"
DEST="${DEST:-$HOME/Videos/CamFerL}"
REMOTE_VID="/sdcard/Movies/CamFerL"
REMOTE_GYRO="/sdcard/Download/CamFerL"

WATCH=0
BORRAR=0
for a in "$@"; do
  case "$a" in
    --watch|--vigilar) WATCH=1 ;;
    --borrar) BORRAR=1 ;;
    -h|--help) sed -n '2,10p' "$0"; exit 0 ;;
    *) echo "opcion no conocida: $a"; exit 2 ;;
  esac
done

if [ ! -x "$ADB" ] && ! command -v adb >/dev/null 2>&1; then
  echo "ERROR: no encuentro adb en $ADB"
  exit 1
fi

# si no hay USB pero si hay un solo dispositivo, adb -d falla: avisamos claro
if ! "$ADB" -d get-state >/dev/null 2>&1; then
  echo "ERROR: el movil no esta conectado por USB (revisa cable y depuracion USB)."
  exit 1
fi

mkdir -p "$DEST" 2>/dev/null

# tamano en bytes de un fichero que ya tenemos en el PC (0 si no existe)
tam_local() {
  local f="$DEST/$1"
  if [ -f "$f" ]; then stat -c%s "$f" 2>/dev/null; else echo 0; fi
}

# lista "tamano nombre" de una carpeta remota
lista_remota() {
  # ls -l en Android: permisos enlaces dueno grupo tamano fecha hora nombre
  "$ADB" -d shell "ls -l '$1' 2>/dev/null" 2>/dev/null | awk 'NF>=8 && $5+0>0 && $1 !~ /^d/ {print $5, $8}'
}

# copia un fichero remoto si falta o cambia de tamano
# devuelve 0 si lo ha copiado, 1 si ya estaba
traer_uno() {
  local dir="$1" nombre="$2" tam="$3"
  local ya puerto
  ya="$(tam_local "$nombre")"
  if [ "$ya" = "$tam" ]; then
    return 1
  fi
  local t0 t1 segs mb
  t0=$(date +%s)
  if ! "$ADB" -d pull "$dir/$nombre" "$DEST/$nombre" >/dev/null 2>&1; then
    echo "  fallo: $nombre"
    return 1
  fi
  t1=$(date +%s)
  segs=$((t1 - t0)); [ "$segs" -lt 1 ] && segs=1
  mb=$(awk -v b="$tam" -v s="$segs" 'BEGIN{printf "%.0f", b/1048576}')
  printf "  %s  (%s MB en %ss, %s MB/s)\n" "$nombre" "$mb" "$segs" "$((mb / segs))"
  if [ "$BORRAR" -eq 1 ]; then
    "$ADB" -d shell "rm -f '$dir/$nombre'" >/dev/null 2>&1
    echo "    borrado del movil"
  fi
  return 0
}

# una pasada completa: videos y luego los datos de gyro
COPIA=0
pasada() {
  local tam nombre
  while read -r tam nombre; do
    [ -z "${nombre:-}" ] && continue
    traer_uno "$REMOTE_VID" "$nombre" "$tam" && COPIA=$((COPIA + 1))
  done <<< "$(lista_remota "$REMOTE_VID")"

  while read -r tam nombre; do
    [ -z "${nombre:-}" ] && continue
    traer_uno "$REMOTE_GYRO" "$nombre" "$tam" && COPIA=$((COPIA + 1))
  done <<< "$(lista_remota "$REMOTE_GYRO")"
}

echo "destino: $DEST"

if [ "$WATCH" -eq 0 ]; then
  pasada
  n="$COPIA"
  if [ "$n" = "0" ]; then
    echo "nada nuevo: ya tienes todo en el PC"
  else
    echo "listo: $n fichero(s) copiado(s)"
  fi
  exit 0
fi

# modo vigilante: copia cuando el tamano deja de crecer (grabacion terminada)
declare -A visto
echo "vigilando... (Ctrl+C para parar)"
while true; do
  while read -r tam nombre; do
    [ -z "${nombre:-}" ] && continue
    [ "$(tam_local "$nombre")" = "$tam" ] && continue
    if [ "${visto[$nombre]:-x}" = "$tam" ]; then
      traer_uno "$REMOTE_VID" "$nombre" "$tam" >/dev/null
    fi
    visto[$nombre]="$tam"
  done <<< "$(lista_remota "$REMOTE_VID")"

  while read -r tam nombre; do
    [ -z "${nombre:-}" ] && continue
    [ "$(tam_local "$nombre")" = "$tam" ] && continue
    if [ "${visto[$nombre]:-x}" = "$tam" ]; then
      traer_uno "$REMOTE_GYRO" "$nombre" "$tam" >/dev/null
    fi
    visto[$nombre]="$tam"
  done <<< "$(lista_remota "$REMOTE_GYRO")"

  sleep 4
done
