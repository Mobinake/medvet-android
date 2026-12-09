# Reglas de Flujo Git — `medvet-android`

Este repositorio sigue el ciclo **`dev -> main` con ramas cortas hacia `dev`**:

## 1. Ramas y protección de `main`
- **`main` es producción**: nunca commitear ni pushear directo a `main`, nunca ejecutar `git checkout main` ni `gh pr merge` sobre `main` (los releases `dev -> main` los decide y mergea el usuario).
- **`dev` es integración**: toda tarea o issue nuevo se desarrolla en una rama corta creada desde `dev` actualizada (`feat/...`, `fix/...`, `docs/...`, `chore/...`).
- **Merge de la rama corta a `dev`**: lo hace el agente con `gh pr merge <PR> --base dev`, solo después de verificar:
  1. todos los checks del PR en verde (incluido **GitGuardian**),
  2. que el merge no tiene conflictos (`gh pr view <PR> --json mergeable` → `MERGEABLE`),
  3. que los gates del proyecto pasaron en local (`ruff check .` + `pytest` en `server/`; `assembleDebug` + `testDebugUnitTest` en `app/`).
  Luego borra la rama corta (`--delete-branch`).
- **Releases a producción**: se integran mediante Pull Request `dev -> main` (`--base main --head dev`) con `Closes #N` por cada issue incluido en el lote. El usuario elige el momento y acepta el merge.
- **Antes de arrancar el bloque siguiente**: `git checkout dev && git pull --ff-only` y confirmar que el bloque anterior está mergeado y que `dev` sigue verde. Si `dev` no está mergeado, no se abre la rama del bloque siguiente.

## 2. Issues, Commits y PRs
- Todo cambio lógico lleva un **issue abierto en GitHub antes del primer commit**.
- Usar **Conventional Commits en español** (`tipo(alcance): descripción (#N)`) incluyendo `Closes #N` en el footer cuando aplique.
- **Cierre de issues**: `Closes #N` sigue siendo obligatorio en el cuerpo del PR, pero GitHub **no** cierra issues al mergear a `dev` porque solo aplica las palabras clave contra el branch por defecto. El workflow [`close-issues-on-dev.yml`](.github/workflows/close-issues-on-dev.yml) cierra los issues referenciados cuando un PR se mergea a `dev` y deja un comentario con el número de PR. Si el workflow no corrió (PR viejo o fallo del runner), el agente cierra el issue a mano con `gh issue close N -c "..."` y lo reporta.
- Formato obligatorio de body en PRs (en español):
  - `## Qué`
  - `## Por qué`
  - `## Cómo`
  - `## Evidencia` (comando reproducible y declaración explícita de `No verificado:`)
  - `## Riesgo y rollback`
  - `Closes #N` (en el PR hacia `main` para cierre automático en GitHub)
- Guardar cuerpos de commits y PRs en el directorio `scratch/` de la conversación, nunca dentro del repositorio.

## 3. Higiene de commits (Android + Server)
- Verificar `git diff --cached --stat` antes de commitear y `git show --stat` después.
- Nunca commitear secretos (`.env`, `*.jks`, `*.keystore`, `keystore.properties`), archivos locales del IDE (`.idea/misc.xml`, `.idea/deploymentTargetSelector.xml`, `local.properties`), `.venv/`, `.railway/` ni bases SQLite locales.
- **GitGuardian escanea cada PR y bloquea el merge**: prohibido dejar pares usuario/clave literales en código, tests o fixtures. En tests se generan con `secrets.token_urlsafe()` (Python) o `UUID.randomUUID()` (Kotlin); las credenciales reales solo por variables de entorno.
- En el cliente Android futuro, revisar cambios no intencionales en `gradle/wrapper/*` y `gradlew*`.
