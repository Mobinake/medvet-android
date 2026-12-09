# Reglas de Flujo Git — `medvet-android`

Este repositorio sigue el ciclo **`dev -> main` con ramas cortas hacia `dev`**:

## 1. Ramas y protección de `main`
- **`main` es producción**: nunca commitear ni pushear directo a `main`, nunca ejecutar `git checkout main` ni `gh pr merge` (todos los merges en GitHub los realiza el usuario).
- **`dev` es integración**: toda tarea o issue nuevo se desarrolla en una rama corta creada desde `dev` actualizada (`feat/...`, `fix/...`, `docs/...`, `chore/...`) y se integra mediante Pull Request hacia `dev` (`--base dev`).
- **Releases a producción**: se integran mediante Pull Request `dev -> main` (`--base main --head dev`) con `Closes #N` por cada issue incluido en el lote.

## 2. Issues, Commits y PRs
- Todo cambio lógico lleva un **issue abierto en GitHub antes del primer commit**.
- Usar **Conventional Commits en español** (`tipo(alcance): descripción (#N)`) incluyendo `Closes #N` en el footer cuando aplique.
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
- En el cliente Android futuro, revisar cambios no intencionales en `gradle/wrapper/*` y `gradlew*`.
