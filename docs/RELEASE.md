# Release, firma y hardening — MedVet Android

Guía operativa para compilar y firmar artefactos de producción de la app (`com.medvet.android`).

---

## 1. Versionado

El versionado se controla en `app/build.gradle.kts`, dentro de `defaultConfig`:

```kotlin
versionCode = 1
versionName = "1.0.0"
```

- **`versionCode`**: entero monotónicamente creciente. Android/Play Store lo usa para saber si un
  paquete es una actualización; **siempre incrementalo** antes de publicar un build nuevo
  (nunca lo reutilices ni lo bajes).
- **`versionName`**: versión legible para el usuario (SemVer, `MAJOR.MINOR.PATCH`). Se muestra en
  ajustes y en el nombre del artefacto publicado.
- La variante `debug` agrega el sufijo `.debug` al `applicationId` (`com.medvet.android.debug`),
  por lo que puede convivir instalada con la release; la release usa `com.medvet.android`.
- `MEDVET_BASE_URL` de release es `https://api-production-50877cbf.up.railway.app/` (definido en
  `app/build.gradle.kts`). El build debug puede apuntar a otra URL con
  `-PmedvetBaseUrl=http://...` sin tocar código.

Checklist antes de un release:

1. Subir `versionCode` y actualizar `versionName` si corresponde.
2. Verificar que `./gradlew :app:testDebugUnitTest` esté verde.
3. Compilar release (`assembleRelease` y `bundleRelease`, ver sección 4).
4. Verificar la firma con `apksigner` (sección 4).
5. Confirmar que en el APK release no viajen pantallas/campos de debug ni logs HTTP.

---

## 2. Firma: `keystore.properties` y keystore externo

La firma de release **nunca** usa la clave de debug. `app/build.gradle.kts` lee un archivo
`keystore.properties` en la raíz del proyecto (ignorado por git) con estas claves:

```properties
storeFile=/ruta/absoluta/fuera/del/repo/medvet-release.jks
storePassword=********
keyAlias=medvet
keyPassword=********
```

- `storeFile` apunta al keystore de release, que vive **fuera del repositorio**, en
  `~/.medvet-app/medvet-release.jks`, con permisos restringidos (`600`).
- Si `keystore.properties` falta, está incompleto o el archivo del keystore no existe, cualquier
  tarea de release (`assembleRelease`, `bundleRelease`, `lintRelease`, etc.) **falla con un mensaje
  explícito** durante la configuración de Gradle. No se firma en silencio con la clave debug.
- `keystore.properties`, `*.jks` y `*.keystore` están en `.gitignore`: nunca deben commitearse ni
  pegarse en issues/PRs. Las contraseñas no se documentan ni se imprimen.

### Crear un keystore nuevo (sólo si no existe uno)

```bash
mkdir -p ~/.medvet-app && chmod 700 ~/.medvet-app
keytool -genkeypair -v \
  -keystore ~/.medvet-app/medvet-release.jks \
  -alias medvet \
  -keyalg RSA -keysize 4096 -validity 10000
chmod 600 ~/.medvet-app/medvet-release.jks
```

Guardá las contraseñas en un gestor de secretos. Después creá `keystore.properties` en la raíz
del repo (permisos `600`) apuntando a ese archivo.

> **Importante:** si se pierde el keystore o sus contraseñas no se pueden recuperar ni volver a
> firmar actualizaciones con la misma identidad (Play Store rechaza updates con otra clave). Ver
> sección 3.

---

## 3. Resguardo del keystore

- El keystore **no se versiona** en el repositorio ni se sube a servicios de sincronización de
  carpetas del proyecto.
- Mantené **al menos dos copias de respaldo** fuera del repo y fuera de la máquina de desarrollo
  (por ejemplo, un gestor de contraseñas/secretos que acepte archivos adjuntos y un backup
  cifrado offline). Verificá que los backups estén cifrados y con acceso restringido.
- Las contraseñas de `storePassword`/`keyPassword` deben guardarse en un gestor de secretos,
  separadas del archivo del keystore.
- Probá periódicamente que el backup abre y contiene el alias esperado:

  ```bash
  keytool -list -keystore ~/.medvet-app/medvet-release.jks -alias medvet
  ```

  (pide la contraseña; no la escribas en la terminal si hay historial compartido.)
- Al rotar una persona o máquina, actualizá el resguardo y verificá que las copias sigan siendo
  legibles.

---

## 4. Compilar artefactos

Requisitos: `local.properties` con `sdk.dir`, JDK 21+ para Gradle (`JAVA_HOME` apuntando a un
JDK 21+, p. ej. el JBR de Android Studio) y `keystore.properties` presente.

```bash
# Asegurate de que JAVA_HOME apunte a un JDK 21+ (p. ej. el JBR de Android Studio)
# export JAVA_HOME=/ruta/a/tu/jdk-21

# APK de release (firmado, minificado y con recursos reducidos)
./gradlew :app:assembleRelease

# Android App Bundle para Play Store
./gradlew :app:bundleRelease

# Ambos en una sola corrida
./gradlew :app:assembleRelease :app:bundleRelease

# Tests unitarios (JVM/Robolectric)
./gradlew :app:testDebugUnitTest
```

### Artefactos generados

| Artefacto | Ruta |
| :--- | :--- |
| APK release firmado | `app/build/outputs/apk/release/app-release.apk` |
| App Bundle release firmado | `app/build/outputs/bundle/release/app-release.aab` |
| Mapping de R8 (para desofuscar crashes) | `app/build/outputs/mapping/release/mapping.txt` |

> Guardá `mapping.txt` de cada versión publicada junto al artefacto (por ejemplo en el gestor de
> releases o un almacenamiento interno): sin él no se pueden desofuscar stack traces ofuscados.
> No se commitea al repo.

### Verificar la firma del APK

Usando `apksigner` del SDK (build-tools instalados, p. ej. `36.0.0`):

```bash
$ANDROID_HOME/build-tools/36.0.0/apksigner verify --print-certs \
  app/build/outputs/apk/release/app-release.apk
```

Debe listar el certificado del keystore de release (CN del alias `medvet`) y el resultado
`Verifies`. No confíes en un APK sin verificar; no requiere escribir contraseñas.

### Verificar hardening del APK

```bash
# Config de red de release compilada. En release R8/AGP acorta el path del
# recurso (p. ej. res/8G.xml), así que primero se resuelve el path real desde
# la tabla de recursos y después se aplica dump xmltree con ese --file.
AAPT2="$ANDROID_HOME/build-tools/36.0.0/aapt2"
APK=app/build/outputs/apk/release/app-release.apk
RESOURCE_PATH=$("$AAPT2" dump resources "$APK" \
  | grep -A2 'xml/network_security_config' \
  | grep -oE 'res/[^ )]+\.xml' \
  | head -n1)
echo "Recurso: $RESOURCE_PATH"
"$AAPT2" dump xmltree "$APK" --file "$RESOURCE_PATH"

# El texto del campo debug no debe aparecer en el APK
unzip -p app/build/outputs/apk/release/app-release.apk resources.arsc | grep -c "URL del servidor (debug)"
```

En release: `isMinifyEnabled = true`, `isShrinkResources = true`, reglas de R8 en
`app/proguard-rules.pro` (kotlinx.serialization, Retrofit, OkHttp, Room y Hilt), y
`app/src/release/res/xml/network_security_config.xml` (overlay de release) con
`cleartextTrafficPermitted="false"`, trust anchors `system` y `domain-config` explícita para el
host de producción. El campo editable de URL del servidor y el logging HTTP
(`HttpLoggingInterceptor`) quedan deshabilitados en release (guardados por `BuildConfig.DEBUG`).

---

## 5. GitHub Releases automatizados

El repositorio cuenta con el workflow [`.github/workflows/release.yml`](../.github/workflows/release.yml)
para construir, verificar, firmar y publicar releases oficiales en GitHub Releases.

### Secretos requeridos en GitHub Actions

Configurá estos 4 secretos en **Settings → Secrets and variables → Actions** (nunca commitear
valores literales ni archivos de firma en el repositorio):

| Secreto | Descripción |
| :--- | :--- |
| `ANDROID_KEYSTORE_BASE64` | Contenido del archivo `.jks` de release codificado en Base64 (`base64 -w0 medvet-release.jks`). |
| `ANDROID_KEYSTORE_PASSWORD` | Contraseña del keystore (`storePassword`). |
| `ANDROID_KEY_ALIAS` | Alias de la clave de firma dentro del keystore (`keyAlias`). |
| `ANDROID_KEY_PASSWORD` | Contraseña de la clave privada (`keyPassword`). |

El workflow decodifica el keystore en `$RUNNER_TEMP`, genera `keystore.properties` de forma
efímera durante el job y elimina ambos en un paso `if: always()`.

### Regla de consistencia de versión

Antes de crear un tag `vX.Y.Z` (por ejemplo `v1.0.0`), el job `validate` exige que las siguientes
fuentes coincidan exactamente con `X.Y.Z`:

1. `app/build.gradle.kts` → `versionName = "X.Y.Z"` (además de incrementar `versionCode` cuando
   corresponda publicar un build nuevo).
2. `server/app/core/config.py` → `app_version: str = "X.Y.Z"`.
3. `CHANGELOG.md` → sección `## [X.Y.Z]` documentando los cambios de la versión.

Si `app/build.gradle.kts` y `server/app/core/config.py` no coinciden con el tag, el pipeline falla
antes de compilar.

### Disparar un release oficial (tras mergear `dev -> main`)

1. Asegurate de que el PR `dev -> main` con la versión actualizada en `app/build.gradle.kts`,
   `server/app/core/config.py` y `CHANGELOG.md` ya esté mergeado y con checks en verde.
2. Creá y empujá el tag SemVer anotado desde `main`:

   ```bash
   git checkout main && git pull --ff-only origin main && git tag -a v1.0.0 -m "Release v1.0.0" && git push origin v1.0.0
   ```

3. El push del tag `v*.*.*` dispara `release.yml`, ejecuta los checks del servidor y de Android,
   firma el APK/AAB, verifica firma y hardening (`apksigner` y `aapt2`) y publica el GitHub Release.
   Si el tag incluye sufijo de pre-lanzamiento (por ejemplo `v1.1.0-rc.1`), el release se marca
   automáticamente como **prerelease**.

### Ejecución manual con `workflow_dispatch`

También podés lanzar el workflow manualmente desde la pestaña **Actions → Release → Run workflow**:

- **`tag`**: tag SemVer objetivo (ej. `v1.0.0` o `v1.0.0-rc.1`). Debe coincidir con `versionName`
  y `app_version` de la rama seleccionada.
- **`draft`**: activado (`true`) por defecto para generar un borrador revisable antes de hacerlo
  público. Si el tag tiene sufijo `-...`, además se marca como **prerelease**.

### Artefactos publicados y verificación de integridad

Cada release adjunta los siguientes archivos en GitHub Releases:

- `medvet-vX.Y.Z.apk` — APK de release firmado y minificado con R8.
- `medvet-vX.Y.Z.aab` — Android App Bundle firmado para distribución en Play Store.
- `medvet-vX.Y.Z-mapping.txt` — Archivo de mapeo R8 para desofuscar stack traces.
- `SHA256SUMS.txt` — Sumas de verificación SHA-256 de todos los artefactos del release.

Para comprobar la integridad de los archivos descargados localmente:

```bash
sha256sum -c SHA256SUMS.txt
```

Todos los archivos listados deben reportar `OK`.
