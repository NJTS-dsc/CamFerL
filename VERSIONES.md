# Versiones de CamFerL

## Resumen

| Version | Estado | Paquete | Permisos | Red / monitor WiFi | Recomendacion |
|---|---|---|---|---|---|
| 0.32 | Actual | `org.camferl` | Camara, micro, red (+ almacenamiento en Android 8/9) | Si, con filtros | Usar esta |
| 0.31 | Anterior | `org.camferl` | Camara, micro, red | Si, con filtros | Sustituida por 0.32 |
| 0.30 | No se conserva | `org.camferl` | Camara, micro, red | Si, sin filtros | No distribuir |
| 0.2 - 0.5 | Historico | `com.ferna.a16cam` | Camara, micro | No | Solo consulta |

## Version actual recomendada: 0.32

- Fecha: 29/12/2026.
- Paquete: `org.camferl`.
- APK: se obtiene compilando con `./gradlew assembleRelease` o se descarga de
  Releases en GitHub (`CamFerL-0.32.apk`).
- Cambios: baja el requisito a Android 8.0 o superior (API 26+). En Android
  8 y 9 guarda videos, fotos y datos del giroscopio directamente en las
  carpetas publicas con permiso de almacenamiento; en Android 10+ sigue con
  MediaStore como hasta ahora.
- Seguridad: el monitor WiFi exige una cabecera propia para ejecutar ordenes,
  rechaza peticiones cruzadas de navegador y nombres de host que no sean IP
  local. Sin CORS abierto. Mas detalle en [SECURITY.md](SECURITY.md).
- Requisitos: Android 8.0 o superior (API 26+).

## Version 0.31 (anterior)

- Fecha: 26/12/2026.
- Requisitos: Android 10 o superior (API 29+).
- Anade respaldo para telefonos que solo tienen camara frontal y escapa los
  textos del estado JSON. Mismo monitor WiFi con filtros de seguridad.

## Version 0.30 (no conservar)

- Fecha del APK: 24/12/2026.
- Tenia el monitor WiFi sin los filtros de seguridad de 0.31.
- No se conserva el APK. Si tienes una copia, no la compartas: usa 0.32.

## Versiones antiguas (historicas, sin soporte)

Se conservan en la raiz del repositorio solo como historico. Las cuatro son
anteriores al renombre a CamFerL y usan el paquete `com.ferna.a16cam`, asi que
se pueden instalar a la vez que la version actual.

| Version | Archivo | Fecha | Android | Permisos | Red | SHA-256 |
|---|---|---|---|---|---|---|
| 0.2 | `a16cam-0.2-candado.apk` | 03/12/2026 | 10+ (29/35) | CAMERA, RECORD_AUDIO | No | `068d02f0ead831190eebaebee7c1feedce0936844d17088913330e013f78f412` |
| 0.3 | `a16cam-0.3-candado.apk` | 03/12/2026 | 10+ (29/35) | CAMERA, RECORD_AUDIO | No | `7b8f8de23b1ab319e4a295d93edad105924f3add5e1cbb3b7ce2c2df08b6a6f1` |
| 0.4 | `a16cam-0.4-candados.apk` | 03/12/2026 | 10+ (29/35) | CAMERA, RECORD_AUDIO | No | `fb7cafd319638bb0f700e99a841b53dbda72c77fed2d44ab75863ef701fec127` |
| 0.5 | `a16cam-0.5-af-rapido.apk` | 03/12/2026 | 10+ (29/35) | CAMERA, RECORD_AUDIO | No | `6c7b133042a7f8574af13bcdf943448c0493b51909947feae21ff9621d6aac9e` |

### Seguridad de las versiones 0.2 a 0.5

- No piden `INTERNET`, `ACCESS_NETWORK_STATE` ni `ACCESS_WIFI_STATE`.
  Android no les permite abrir conexiones de red.
- No incluyen el monitor WiFi ni servidores locales: no pueden enviar datos
  fuera del telefono ni recibir ordenes por la red.
- Solo guardan fotos y videos en el almacenamiento del propio telefono.
- Por tanto, no tienen el riesgo de red que se corrigio en 0.31.

### Limites

- Son versiones antiguas y no tienen soporte ni los arreglos posteriores
  (camara lenta, giroscopio, bloques, galeria, monitor, etc.).
- No se puede garantizar que esten libres de errores locales propios de una
  version antigua. Para uso diario, usa 0.32.
- Verifica el SHA-256 antes de instalar una copia. Si no coincide, no la uses.
