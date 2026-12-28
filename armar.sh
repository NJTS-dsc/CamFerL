#!/usr/bin/env bash
# armar.sh - compila CamFerL y deja el APK listo en la raiz como CamFerL.apk
#
# uso:
#   ./armar.sh              compila la version release firmada y copia CamFerL.apk
#   ./armar.sh --instalar   ademas lo instala en el movil por USB (adb install -r)
#   ./armar.sh --debug      compila la version debug (app-debug.apk)
#
# variables opcionales: JAVA_HOME, ANDROID_HOME, ADB

set -u

cd "$(dirname "$0")"

export MSYS2_ARG_CONV_EXCL='*'

INSTALAR=0
MODO=release
for a in "$@"; do
  case "$a" in
    --instalar|-i) INSTALAR=1 ;;
    --debug) MODO=debug ;;
    -h|--help) sed -n '2,10p' "$0"; exit 0 ;;
    *) echo "opcion no conocida: $a"; exit 2 ;;
  esac
done

# --- Java 17 ---
if [ -z "${JAVA_HOME:-}" ] && command -v java >/dev/null 2>&1; then
  JAVA_HOME="$(dirname "$(dirname "$(command -v java)")")"
fi
if [ -z "${JAVA_HOME:-}" ] && [ -d "/c/Program Files/Eclipse Adoptium" ]; then
  for d in "/c/Program Files/Eclipse Adoptium"/jdk-17*; do
    [ -d "$d" ] && JAVA_HOME="$d" && break
  done
fi
if [ -z "${JAVA_HOME:-}" ]; then
  echo "ERROR: no encuentro Java 17. Define JAVA_HOME."
  exit 1
fi
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"

# --- Android SDK ---
if [ -z "${ANDROID_HOME:-}" ] && [ -f local.properties ]; then
  ANDROID_HOME="$(sed -n 's/^sdk\.dir=//p' local.properties | tr -d '\r')"
fi
if [ -z "${ANDROID_HOME:-}" ] && [ -d "/c/Users/ferna/Tools/android-sdk" ]; then
  ANDROID_HOME="/c/Users/ferna/Tools/android-sdk"
fi
if [ -z "${ANDROID_HOME:-}" ] && [ -d "$HOME/Android/Sdk" ]; then
  ANDROID_HOME="$HOME/Android/Sdk"
fi
if [ -z "${ANDROID_HOME:-}" ]; then
  echo "ERROR: no encuentro el Android SDK. Define ANDROID_HOME."
  exit 1
fi
export ANDROID_HOME
export ANDROID_SDK_ROOT="$ANDROID_HOME"

echo "Java:   $JAVA_HOME"
echo "SDK:    $ANDROID_HOME"

# --- compilar ---
if [ "$MODO" = "debug" ]; then
  echo "Compilando debug..."
  ./gradlew assembleDebug --no-daemon || { echo "ERROR: fallo la compilacion"; exit 1; }
  ORIGEN="app/build/outputs/apk/debug/app-debug.apk"
  DESTINO="CamFerL-debug.apk"
else
  echo "Compilando release..."
  ./gradlew assembleRelease --no-daemon || { echo "ERROR: fallo la compilacion"; exit 1; }
  ORIGEN="app/build/outputs/apk/release/app-release.apk"
  DESTINO="CamFerL.apk"
fi

if [ ! -f "$ORIGEN" ]; then
  echo "ERROR: no se genero $ORIGEN"
  exit 1
fi

cp -f "$ORIGEN" "$DESTINO"
BYTES="$(stat -c%s "$DESTINO")"
HASH="$(sha256sum "$DESTINO" | cut -d' ' -f1)"
echo "Listo: $DESTINO ($BYTES bytes)"
echo "SHA-256: $HASH"

# --- instalar (opcional) ---
if [ "$INSTALAR" -eq 1 ]; then
  ADB="${ADB:-}"
  if [ -z "$ADB" ]; then
    if command -v adb >/dev/null 2>&1; then
      ADB="adb"
    elif [ -x "$ANDROID_HOME/platform-tools/adb.exe" ]; then
      ADB="$ANDROID_HOME/platform-tools/adb.exe"
    elif [ -x "$ANDROID_HOME/platform-tools/adb" ]; then
      ADB="$ANDROID_HOME/platform-tools/adb"
    fi
  fi
  if [ -z "$ADB" ]; then
    echo "ERROR: no encuentro adb para instalar."
    exit 1
  fi
  echo "Instalando en el movil..."
  "$ADB" -d install -r "$DESTINO" || { echo "ERROR: no se pudo instalar (revisa cable y depuracion USB)."; exit 1; }
  echo "Instalado."
fi
