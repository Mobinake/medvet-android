# Política de Seguridad (`Mobinake/medvet-android`)

## Versiones soportadas

Las actualizaciones de seguridad se aplican activamente sobre la rama de integración (`dev`) y se publican en las versiones soportadas:

| Versión | Soportada |
| ------- | --------- |
| `1.2.x` | Sí        |
| `< 1.2` | No        |

## Reporte privado de vulnerabilidades

Si detectas una vulnerabilidad de seguridad en el cliente Android, el servidor FastAPI o los flujos de CI/CD, **no abras un issue público**.

Reporta el hallazgo de forma privada mediante una de las siguientes vías:

1. **GitHub Security Advisories** (preferido): utiliza la pestaña **Security → Advisories → Report a vulnerability** en `Mobinake/medvet-android`.
2. **Contacto directo con los mantenedores**: si no puedes usar Security Advisories, contacta directamente al mantenedor del repositorio indicando:
   - Componente afectado (`Android`, `Server`, `CI & Release`).
   - Versión o commit donde se reproduce.
   - Descripción detallada, impacto potencial y pasos de reproducción.

## Política de secretos y credenciales

- **Prohibido commitear secretos**: nunca incluyas archivos `.env`, tokens, contraseñas, llaves API, bases de datos locales ni credenciales de prueba literales en código, tests o fixtures.
- **Escaneo automático con GitGuardian**: cada Pull Request es analizado por GitGuardian, que bloquea el merge si detecta secretos expuestos. En tests deben generarse credenciales efímeras (`secrets.token_urlsafe()` en Python, `UUID.randomUUID()` en Kotlin) y las credenciales reales deben inyectarse exclusivamente mediante variables de entorno o secretos de CI.

## Manejo de firmas Android

- Los keystores de firma (`*.jks`, `*.keystore`) y `keystore.properties` están excluidos en `.gitignore` y **nunca deben subirse al repositorio**.
- Las llaves de firma para builds de release se almacenan únicamente en los secretos cifrados del entorno de CI/CD o en almacenamiento seguro fuera del control de versiones.
