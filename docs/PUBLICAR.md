# Publicar una versión nueva (para el autor)

El APK se publica solo con subir un tag:

```bash
git tag v0.32
git push origin v0.32
```

La acción de `.github/workflows/release.yml` compila con Java 17, firma y sube
el archivo `CamFerL-0.32.apk` a la Release `v0.32`.

El botón de descarga del README apunta a
`https://github.com/NJTS-dsc/CamFerL/releases/download/v0.32/CamFerL-0.32.apk`.
Al sacar una versión nueva, actualiza esa URL en el README. La página de
`docs/index.html` y el enlace a `releases/latest` se actualizan solos.

### Una sola vez: clave de firma

Las actualizaciones se instalan encima de la versión anterior solo si todas
llevan la misma clave. Crea la clave fuera del repositorio y guarda una copia
segura (si la pierdes, nadie podrá actualizar sin reinstalar).

```bash
keytool -genkeypair -v -keystore camferl-release.jks -alias camferl \
  -keyalg RSA -keysize 2048 -validity 10000
base64 -w0 camferl-release.jks > camferl-release.b64
```

En GitHub: Settings > Secrets and variables > Actions > New repository secret:

| Secreto | Valor |
|---|---|
| `KEYSTORE_BASE64` | contenido de `camferl-release.b64` |
| `KEYSTORE_PASSWORD` | contraseña del almacén |
| `KEY_ALIAS` | `camferl` |
| `KEY_PASSWORD` | contraseña de la clave |

Para compilar en local con la misma clave, crea `key.properties` en la raíz
(está en `.gitignore`):

```
storeFile=/ruta/a/camferl-release.jks
storePassword=...
keyAlias=camferl
keyPassword=...
```

Sin `key.properties` ni secretos, `assembleRelease` se firma con la clave de
depuración: sirve para probar, pero no para publicar. La primera release
firmada con la clave nueva no se instala encima de un APK de depuración:
desinstala esa copia una vez.

### Página de descarga (GitHub Pages, opcional)

Una sola vez, en GitHub: Settings > Pages > Source: *Deploy from a branch*,
rama `main`, carpeta `/docs`. La página queda en
`https://njts-dsc.github.io/CamFerL/` y detecta el repositorio sola. El botón
usa la última release publicada. Si se abre en otro dominio, edita
`REPO_FIJO` dentro de `docs/index.html` o agrega `?repo=usuario/repo`.
