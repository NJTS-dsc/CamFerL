# Seguridad

## Cómo avisar de un fallo

No abras un issue público con datos sensibles. Escribe al autor por el
perfil de GitHub del repositorio o abre un aviso privado de seguridad
(Security -> Report a vulnerability).

## Qué hace la app

- No pide cuentas, no usa telemetría y no manda datos a servidores.
- Los vídeos, fotos y datos del giroscopio se guardan en el propio móvil.
- La única conexión es el monitor WiFi: un servidor HTTP local en el puerto
  8080 para ver el preview y cambiar ajustes desde la misma red.

## Límites del monitor WiFi

- No usa contraseña ni cifrado (HTTP). Cualquiera que esté en tu misma red
  puede ver el preview o cambiar ajustes si conoce la IP.
- Úsalo solo en una red de confianza o en un punto de acceso creado por ti.
- No abras el puerto 8080 a Internet ni lo redirijas en el router.
- El servidor bloquea peticiones cruzadas de navegador, manda las órdenes
  con una cabecera propia y rechaza nombres de host que no sean una IP
  local. Eso evita que una web abierta en tu red controle la cámara, pero
  no sustituye a una contraseña.

## Permisos

- Cámara: necesaria para el preview y la grabación.
- Micrófono: solo si activas el audio; se puede usar la app sin él.
- Red: solo para el monitor WiFi en la red local.
