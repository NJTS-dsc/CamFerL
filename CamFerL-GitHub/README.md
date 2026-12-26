# CamFerL — cámara manual para Samsung Galaxy A16 5G

App propia en Java + Camera2 (sin dependencias, sin Android Studio) pensada para
tener **más control real** que Open Camera en esta unidad concreta.

## Lo que la sonda demostró en ESTE teléfono (28/11/2026)

El HAL se declara `LIMITED` y **no anuncia** `MANUAL_SENSOR`, pero la sonda
empírica (botón **SONDA**, guarda en `Android/data/org.camferl/files/probe/sonda.txt`)
midió lo que de verdad obedece:

| Control | ¿Funciona? | Cómo |
|---|---|---|
| ISO + velocidad de obturación | **SÍ** (hasta 1 s) | `AE_MODE_OFF` + `SENSOR_EXPOSURE_TIME` / `SENSOR_SENSITIVITY` |
| Distancia de enfoque manual | **SÍ** | `AF_MODE_OFF` + `LENS_FOCUS_DISTANCE` (dioptrías) |
| Balance de blancos Kelvin | **SÍ, por ganancias** | `COLOR_CORRECTION_GAINS` + `COLOR_CORRECTION_MODE_TRANSFORM_MATRIX` |
| Kelvin Samsung (`samsung.android.control.colorTemperature`) | NO | el HAL lo ignora (2300–10000 declarado, sin efecto) |
| Presets AWB del sitio | NO | se aceptan pero la foto no cambia |
| RAW / DNG | NO | no existe `RAW_SENSOR` en la cámara trasera |
| 50 MP | NO | máximo JPEG 4080×3060 |

Comparativa medida (misma escena, foto 510×383 de muestra):

```
200 ms ISO3200  -> luma 157
1/8000 ISO100   -> luma 2        (obedece de verdad)
ganancias R2.0/B0.5 -> R=116 B=33 (cálido)
ganancias R0.5/B2.0 -> R=53  B=82 (frío)
```

## Vídeo (la app es 100 % vídeo)

* **Formato**: H.264 + AAC 48 kHz estéreo, MP4 en `Movies/CamFerL`.
* **Tamaños**: 1080p (1920×1080) o **4K real = 4080×2296** (todo el ancho del sensor).
* **fps**: 24 o 30. **60 fps no existe en Camera2 en esta unidad**: los rangos
  anunciados son `15, 15-20, 20, 24, 8-30, 10-30, 15-30, 30`; la única
  configuración de alta velocidad es 1280×720@120. Si Open Camera muestra
  "60 fps" es porque usa la API Camera1 antigua (o lo anuncia sin cumplirlo).
* **Bitrate**: AUTO por píxeles (72 Mbps en 4K 16:9, topado a 80 Mbps en open gate).
* **Cámara lenta**: interruptor en Ajustes > Formato; graba 720p a 120 fps
  (HEVC ~40 Mbps). El archivo sale a 120 fps: se interpreta al 25% en el editor.
* **Color para grading**: el WB se bloquea al pulsar REC con las ganancias
  que el AWB mide en ese momento (antes se bloqueaba al arrancar, con la luz
  de donde estuviera el móvil). La exposición automática lleva −0,3 EV de
  margen en altas luces (ajustable con +EV). El botón «Perfil grading»
  (Ajustes > Color y exposición) clava WB+AE y pasa a plano tipo RAW
  (matriz de color estándar medida del sensor en vez del toque Samsung:
  imagen lavada en pantalla, máxima latitud al gradar). Se suelta con
  «WB + AE a AUTO».
* **Rotación correcta**: el vídeo lleva `setOrientationHint` calculado con la
  rotación real de la pantalla, así que grabando en horizontal sale horizontal.

### Open gate 4:3 (4080x3060)

El badge de resolucion cicla `1080p -> 4K 16:9 -> 4K 4:3 (open gate)`.
En open gate el preview tambien pasa a 4:3 (con "llenar pantalla"
desactivado), asi que se encuadra exactamente lo que se graba: todo el
sensor, sin recorte, para reencuadrar en DaVinci. El bitrate automatico
escala con los pixeles (tope 80 Mbps: a 90 el encoder del A16 no paraba
limpio al detener). Medido en el A16: HEVC 4080x3060 a ~81 Mbps; ojo,
los fps reales del archivo salen ~27-28 aunque se pidan 30.

### Zoom sin lentes (lo importante para editar a 1080p)

El zoom es un **recorte del sensor** (`SCALER_CROP_REGION`), no un reescalado:
a 4K, **2x todavía deja 2040 px de detalle real**, es decir 1080p limpio para
DaVinci. La barra de vídeo muestra siempre `zoom · px reales · (4K+ / 1080p real
/ <1080p ampliado)` y el texto se pone naranja cuando ya no llega a 1080p.

* `1x` / `2x`: salto directo.
* `Zoom 2s`: **zoom suave** de 2 segundos (para una toma con zoom sin golpe).
* Slider de zoom en MANUAL, con los píxeles útiles al lado.

### Ayudas de monitor (para exponer y enfocar)

* **CEBRAS**: rayas rojas diagonales finas en lo que está a punto de quemarse
  (luma ≥ 235/255 ≈ 92 IRE).
* **PEAK**: bordes verdes en lo que tiene contraste (focus peaking). Cuanto más
  verde, más enfocado ese plano.
* **HIST**: histograma de luminancia abajo a la izquierda (si se pega a la
  derecha, estás quemando; si se pega a la izquierda, estás empastando).
* **AE 🔒 / WB 🔒**: fija la exposición (ISO + velocidad) y el balance de blancos
  a los valores que el HAL está usando en ese instante. Evita que la imagen
  "respire" a mitad de plano. Segundo toque para desbloquear.
* **180°**: pone la obturación a 1/(2·fps) con el ISO actual (1/48 a 24 fps,
  1/60 a 30 fps). Es la regla del cine: movimiento natural sin congelar.
* **MBPS**: AUTO (~80 Mb en 4K) o 60 / 100 / 140 fijos.
* **GUÍAS**: marcos 2.39:1 / 2.00:1 / 1.85:1 / 16:9.
* Medidor de audio arriba a la derecha mientras grabas.

### Preview: llenar o encajar
El preview usa el mismo encuadre que el vídeo (16:9) y por defecto **llena la
pantalla** (recorta un poco arriba/abajo). En MANUAL hay una casilla
**"Preview: llenar la pantalla"**: al desmarcarla se ve el encuadre completo con
barras negras. Open Camera muestra el sensor 4:3 completo en el preview aunque
luego grabe 16:9; por eso allí "se ve más" — no es que grabe más.


* **Giroscopio**: al grabar se escribe un CSV a ~125-140 Hz con
  `t_s,gx,gy,gz` (rad/s) más un JSON con focal, sensor y rotación.
  Se copian a **`Download/CamFerL`** (visibles por USB) y a
  `Android/data/org.camferl/files/videos/`.

### Estabilizar en el ordenador (tipo Blackmagic Pocket)

DaVinci Resolve **solo** usa el giroscopio de clips BRAW de cámaras Blackmagic,
así que el camino para el móvil es:

1. Copiar el `.mp4` y el `.gyro.csv` al PC.
2. Abrir **Gyroflow** (gratis, open source) → *Open video* + *Load gyro data*
   (el CSV; Gyroflow sincroniza solo por movimiento).
3. Ajustar el recorte (smoothing) y exportar.
4. Ese MP4 estabilizado se edita en Resolve como cualquier otro clip.

Consejo: para estabilizar después, **deja EIS apagado** (el EIS recorta y mueve
la imagen, y pelea con el giroscopio). OIS sí puede quedarse.

## Interfaz (compacta, tipo Blackmagic)

* **Arriba**: estado en una línea monoespaciada (`4K 30 · 1.0x · 1/60 · ISO 565`).
* **Fila de funciones** (encima del disparador): `1.0x · 4080px · 4K+` y los
  botones `WB ISO SHUT FOC ZOOM 1x 2x AE CEB PEAK HIST 180° Mb`.
  Al tocar WB/ISO/SHUT/FOC/ZOOM aparece **una sola tira** con `− ──●── +` y el
  valor; la X la cierra. (En un rig se maneja con el pulgar sin abrir menús.)
* **2x con pulsación larga** = zoom suave de 2 segundos.
* **Abajo**: `MÁS` (panel completo), `GRID`, `GUÍAS`, temporizador y **REC** a la
  derecha, como en una Pocket.
* Todo en 10 sp y botones de 30 dp de alto; el disparador es de 56 dp.


* Extras de diagnóstico por intent (para pruebas):
  `--ez probe true`, `--ei photo_test 1`, `--ei video_test 6`,
  `--ei fps 24|30`, `--ez v4k true`, `--ei force_rot 0..3`.

## Compilar e instalar

Necesitas JDK 17 y el Android SDK (con `platform-tools` para `adb`):

```powershell
$env:JAVA_HOME="C:\Ruta\A\Tu\jdk-17"
$env:ANDROID_HOME="C:\Ruta\A\Tu\android-sdk"
$env:ANDROID_SDK_ROOT=$env.ANDROID_HOME
cd <carpeta-del-proyecto>
gradle assembleDebug --no-daemon   # o la ruta a tu gradle.bat si no esta en el PATH
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

> `local.properties` (con la ruta de tu SDK) esta en `.gitignore`: no se sube al repo.

## Compatibilidad: que saca de cada telefono

La app se adapta sola a lo que anuncia el HAL de cada movil (no hay listas
fijas de modelos): elige la camara trasera mas capaz y toma de ella los
tamanos de video, los fps y las capacidades manuales que existan de verdad.
Puedes ver lo que tu telefono anuncia en Ajustes > APARIENCIA Y SISTEMA >
INFO, y con SONDA se mide empiricamente que obedece.

| Nivel del HAL | Que da en CamFerL |
|---|---|
| Cualquiera (Android 10+) | Preview, video y HUD completos; resolucion y fps segun los tamanos que el telefono anuncie; HEVC si hay encoder, si no H.264 |
| LIMITED (p. ej. Galaxy A16 5G) | Manual empirico segun la sonda (ISO/obturacion, foco por dioptrias, WB por ganancias), 4K a 30 fps, sin RAW |
| FULL con MANUAL_SENSOR | ISO y obturacion manuales de verdad, foco manual, WB por ganancias |
| LEVEL_3 / FULL con RAW | Todo lo anterior + fotos DNG (interruptor RAW en Ajustes, solo modo FOTO) y, si el tamano lo soporta segun su duracion minima de frame, 4K a 60 fps |

Limites conocidos, en cualquier telefono: sin camara frontal ni HDR de
10 bits. La camara lenta 720p120 si esta implementada (sesion de alta
velocidad, interruptor discreto en Ajustes > Formato); 240 fps no.
Las lentes traseras se cambian con pulsacion larga en LENS (o el boton
"Lente:" en Ajustes), cada una a su maxima resolucion de video; en el
A16, Camera2 expone dos: principal (27 mm, 4080x2296) y gran angular
(17 mm, 2560x1440) — la macro no se expone como camara independiente.

## Privacidad y seguridad

* Sin cuentas, sin telemetria y sin servidores: los videos se quedan en el movil.
* La app no usa librerias de terceros: solo las APIs de Android (Java + Camera2).
* El unico acceso de red es el **monitor WiFi** (puerto 8080), **sin contrasena ni
  cifrado (HTTP)**: cualquiera en tu misma red puede ver el preview y cambiar
  ajustes. Usalo solo en tu red de confianza o en un hotspot creado por ti.
* El monitor bloquea peticiones cruzadas de navegador, exige una cabecera propia
  para ejecutar ordenes y rechaza nombres de host que no sean una IP local.
  Mas detalles en [SECURITY.md](SECURITY.md).

## Descargar e instalar (APK)

1. Descarga el APK de la ultima version desde Releases (o compilalo tu mismo).
2. En el movil, permite instalar apps de origen desconocido para el navegador o
   el explorador de archivos.
3. Abre el APK e instala. Al abrir la app, concede el permiso de camara.
4. El microfono solo se pide si activas el audio.

Requisitos: Android 10 o mas nuevo (API 29+) y una camara trasera; si el
telefono solo tiene camara frontal, la app la usa como respaldo. La app se
adapta a las resoluciones, fps y controles manuales que anuncie cada telefono.

## Versiones antiguas

Las versiones 0.2 a 0.5 (diciembre de 2026, paquete antiguo `com.ferna.a16cam`)
se conservan solo como historico. **No piden permiso de Internet ni de red y no
incluyen el monitor WiFi**, asi que Android no les permite conectarse a nada:
no pueden enviar datos ni ser controladas por la red.

Aun asi, son versiones viejas y sin soporte. Para uso diario instala la ultima
(0.31). La unica version con monitor WiFi es la actual, y ya lleva los filtros
de seguridad explicados en [SECURITY.md](SECURITY.md).

Archivos, fechas, permisos y SHA-256: [VERSIONES.md](VERSIONES.md).

## Licencia

MIT. Ver [LICENSE](LICENSE).

## Pendiente / ideas

* 60 fps por la API Camera1 (Open Camera lo usa) — otra ruta, sin controles manuales.
* Estabilización por giroscopio **dentro** del móvil (MediaCodec + OpenGL).
* Histograma, zebra y focus peaking por software.
* Cámara frontal y vídeo con perfil de color plano.
