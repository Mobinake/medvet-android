#!/bin/sh
set -eu

# Esperar brevemente a que PostgreSQL acepte conexiones al arrancar en PaaS
python - <<'PY'
import sys
import time
from sqlalchemy import text
from app.core.database import engine

if engine.dialect.name == "sqlite":
    sys.exit(0)

for attempt in range(1, 16):
    try:
        with engine.connect() as conn:
            conn.execute(text("SELECT 1"))
        print(f"Base de datos lista (intento {attempt}).", flush=True)
        sys.exit(0)
    except Exception as exc:
        print(f"Esperando DB ({attempt}/15): {exc}", flush=True)
        time.sleep(2)

print("No se pudo conectar a la base de datos a tiempo.", file=sys.stderr, flush=True)
sys.exit(1)
PY

alembic upgrade head

python -m app.core.seed

exec uvicorn app.main:app --host 0.0.0.0 --port "${PORT:-8000}"
