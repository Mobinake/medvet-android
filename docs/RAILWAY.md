# Despliegue en Railway — `medvet-android-api`

Infraestructura backend en Railway para el port Android de MedVet, **totalmente independiente** del proyecto existente de MedVet web (`accurate-youthfulness`).

---

## 1. Proyecto y servicios

| Recurso | Valor | Notas |
| :--- | :--- | :--- |
| **Proyecto Railway** | `medvet-android-api` (`f94ba807-9789-4fa5-bd42-addfd8f2d494`) | Workspace `Mobin Enrique Akhtar Khavari's Projects` |
| **Ambiente activo** | `production` | Región `us-west2` |
| **Servicio API** | `api` (`5a213fbf-271d-4f1f-86c2-a63835d1c322`) | FastAPI + Uvicorn + Alembic construido desde `server/Dockerfile`; volumen persistente `api-volume` (`5000 MB`) montado en `/app/media` |
| **Base de datos** | `Postgres` (`44146e1c-5abe-423d-b3c8-25ee0130ec28`) | PostgreSQL 18 gestionado con volumen persistente (`5000 MB`) |
| **URL pública HTTPS** | `https://api-production-50877cbf.up.railway.app` | Target port `8080` (inyectado por Railway vía `PORT`) |

### Endpoints verificados en vivo
- `GET https://api-production-50877cbf.up.railway.app/health` → `200 OK` (`{"status":"ok","database":"ok"}`)
- `GET https://api-production-50877cbf.up.railway.app/api/v1/info` → `200 OK` (metadatos, `America/Asuncion`, `₲`, estado de módulos)
- `GET https://api-production-50877cbf.up.railway.app/docs` → `200 OK` (Swagger / OpenAPI)

---

## 2. Variables de entorno configuradas

Ningún valor secreto se guarda en Git. En el servicio `api` de Railway están configuradas:

| Variable | Propósito |
| :--- | :--- |
| `DATABASE_URL` | Referencia interna `${{Postgres.DATABASE_URL}}` hacia el servicio `Postgres` |
| `SECRET_KEY` | Clave criptográfica (>=32 caracteres) para firma JWT HS256 y cifrado Fernet de SMTP |
| `ENVIRONMENT` | `production` (exige `SECRET_KEY` segura al arrancar) |
| `TIMEZONE` | `America/Asuncion` |
| `CURRENCY_SYMBOL` | `₲` |
| `MEDVET_PHONE_COUNTRY_CODE` | `595` — código de país (solo dígitos) para normalizar teléfonos en `GET /api/v1/reminders/whatsapp` |
| `MEDIA_ROOT` | `/app/media` — ruta del volumen persistente `api-volume` para adjuntos de exámenes y documentos |
| `RAILWAY_RUN_UID` | `0` — requerido por Railway para que el contenedor (`USER app`) escriba en el volumen montado como `root` |
| `MEDVET_ADMIN_USER` *(opcional)* | Si se define junto a `MEDVET_ADMIN_PASSWORD`, crea el usuario admin inicial al arrancar |
| `MEDVET_ADMIN_PASSWORD` *(opcional)* | Contraseña del usuario admin inicial (opcional; también puede crearse con el signup inicial guiado desde la app) |
| `MEDVET_ADMIN_EMAIL` *(opcional)* | Email del admin inicial |
| `TRUSTED_PROXIES` *(opcional)* | Lista separada por comas de IPs/hosts exactos de proxy confiables; en Railway el proxy interno usa IPs dinámicas `100.64.0.x`, por lo que se deja vacío hasta soportar CIDR |

---

## 3. Comandos operativos (desde `server/`)

```bash
# Estado del proyecto y servicios
railway status
railway service list

# Desplegar cambios locales de server/ al servicio api
railway up --service api --detach --message "chore(server): deploy"

# Ver logs de runtime / build
railway logs --service api --lines 80
railway deployment list --service api

# Verificar dominio y puerto
railway domain list --service api
```

---

## 4. Autodeploy desde GitHub (post-merge a `main`)

El bootstrap inicial de Fase 0 se desplegó por CLI (`railway up`). El flujo vigente es autodeploy desde GitHub: el servicio `api` debe estar conectado al repositorio `Mobinake/medvet-android` (rama `main`, **Root Directory** `/server`) para que cada merge a `main` reconstruya `server/Dockerfile`, ejecute `alembic upgrade head` vía `entrypoint.sh` y levante Uvicorn sobre `0.0.0.0:$PORT`. Si ya está conectado, este paso es solo de verificación:

1. En Railway (`medvet-android-api` → servicio `api` → **Settings → Source**):
   - Confirmar repositorio `Mobinake/medvet-android`, rama `main`.
   - Confirmar **Root Directory** = `/server`.
2. Alternativamente por CLI (con `Root Directory: /server` configurado en el servicio):
   ```bash
   railway service source connect --repo Mobinake/medvet-android --branch main --service api
   ```
3. Comprobar el último despliegue con `railway deployment list --service api` y los logs de arranque/migraciones con `railway logs --service api`.
