# CamFerL

Cámara manual para Android 8.0 o superior: vídeo 4K, open gate 4:3, cámara lenta 720p120, giroscopio para Gyroflow y monitor WiFi. Gratis, sin cuentas, sin telemetría y open source (MIT).

<p align="center">
  <a href="https://github.com/NJTS-dsc/CamFerL/releases/download/v0.32/CamFerL-0.32.apk">
    <img src="https://img.shields.io/badge/Descargar%20CamFerL%200.32%20(APK)-e0352b?style=for-the-badge&logo=android&logoColor=white" alt="Descargar CamFerL 0.32 (APK)" height="56">
  </a>
</p>

<p align="center">
  Versión 0.32 · 166 KB · Android 8.0+ · <a href="https://github.com/NJTS-dsc/CamFerL/releases/latest">Notas de la versión y descargas</a>
</p>

## Solo quiero probarla

**Requisitos:** Android 8.0 o superior (API 26+) y cámara trasera. Si el teléfono solo tiene cámara frontal, la app la usa como respaldo. No hace falta root, cuenta ni conexión.

**Instalar en 3 pasos:**

1. Toca el botón de arriba desde el móvil. El APK se descarga directamente.
2. Abre el archivo descargado. Si Android lo bloquea, activa **Instalar apps desconocidas** para el navegador o el explorador de archivos (Ajustes → Apps → Acceso especial).
3. Instala, abre CamFerL y concede el permiso de cámara. El micrófono solo se pide si activas el audio.

**Qué incluye:**

* Controles manuales: ISO, obturación (hasta 1 s), foco por dioptrías y balance de blancos Kelvin.
* Vídeo 1080p, 4K 16:9 y open gate 4:3 (4080×3060), a 24 o 30 fps, con H.264 o HEVC.
* Cámara lenta 720p a 120 fps.
* Ayudas de monitor: cebras, focus peaking, histograma, guías, bloqueo AE/WB y regla de 180°.
* Giroscopio: guarda un CSV para estabilizar el vídeo en Gyroflow.
* Monitor WiFi: mira el preview y cambia ajustes desde el navegador de tu red local (sin contraseña; usa solo tu red de confianza).

Gratis y open source: puedes usarla, modificarla y compartirla. Licencia MIT.

**Más información:** [Detalles técnicos y compatibilidad](docs/DETALLES.md) · [Seguridad](SECURITY.md) · [Versiones antiguas](VERSIONES.md).

## Quiero el código

```bash
git clone https://github.com/NJTS-dsc/CamFerL.git
cd CamFerL
```

* **Android Studio:** abre la carpeta del proyecto con JDK 17 y el Android SDK 35 instalados.
* **Sin IDE (Linux, macOS o Git Bash):** ejecuta `./armar.sh` y deja `CamFerL.apk` firmado en la raíz. En Windows puedes hacer doble clic en `armar.cmd`.
  * `./armar.sh --debug` compila la versión de depuración.
  * `./armar.sh --instalar` la instala por USB con `adb`.
* **Gradle directo:** `./gradlew assembleRelease --no-daemon` o `./gradlew assembleDebug --no-daemon`.
* **Código:** Java + Camera2 en `app/src/main/java/org/camferl/`, sin librerías de terceros.

Puedes modificar la app libremente. Licencia [MIT](LICENSE).

**Para el autor:** [cómo publicar una versión nueva](docs/PUBLICAR.md).
