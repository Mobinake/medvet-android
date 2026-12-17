## Qué

<!-- Descripción breve y clara de los cambios realizados. -->

## Por qué

<!-- Contexto, motivación o problema que resuelve este PR. -->

## Cómo

<!-- Resumen técnico de la implementación o decisiones clave. -->

## Evidencia

- `comando:` <!-- Comando reproducible ejecutado (ej. ruff check ., pytest, ./gradlew testDebugUnitTest) -->
- `No verificado:` <!-- Qué quedó sin verificar y por qué (obligatorio declararlo explícitamente) -->

## Riesgo y rollback

<!-- Impacto esperado y cómo revertir el cambio si es necesario. -->

Closes #

---

### Checklist

- [ ] Gates locales ejecutados en verde (`ruff check .` / `pytest` en `server/`, `lintDebug` / `testDebugUnitTest` en `app/`, según aplique)
- [ ] Sin secretos, credenciales, keystores ni archivos locales del IDE (`.env`, `local.properties`, `.idea/*`, etc.)
- [ ] Rama creada desde `dev` y apuntando a `--base dev` (o release `dev -> main`)
