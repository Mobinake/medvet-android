# ADR-0001: Cliente Android Nativo Offline-First + Backend FastAPI en Railway Separado

- **Estado:** Aceptada
- **Fecha:** 2026-12-09
- **Contexto:** MedVet existe como aplicación web Django 5.2 server-rendered (`Mobinake/medvet`) desplegada en Railway (`accurate-youthfulness`). Se requiere construir un port nativo Android (`medvet-android`) para uso interno de la clínica veterinaria, con capacidad offline-first y despliegue independiente.

## Decisiones

1. **Cliente Android nativo (MAD) en lugar de WebView o wrapper multiplataforma**
   - Stack: Kotlin, Jetpack Compose + Material 3, Navigation Compose type-safe, Hilt + KSP, Room + KSP, DataStore, Retrofit + OkHttp, WorkManager y Android Keystore.
   - Permite operar con Room como *Single Source of Truth* (SSOT), sincronización diferida resiliente en campo, compartición segura de PDFs (`FileProvider`), Photo Picker y `Intent` directo a WhatsApp sin fricción.

2. **Backend dedicado en FastAPI + PostgreSQL (`server/`)**
   - En lugar de acoplar el primer bosquejo móvil a los templates/formularios del proyecto Django existente, se construye una API REST JSON tipada en `server/` con FastAPI, SQLAlchemy 2.0, Alembic, Pydantic v2 y JWT (`PyJWT` + `argon2-cffi`).
   - Mantiene el dominio canónico de MedVet (`CONTEXT.md`: estados de cita, herencia de servicios, costo en dominio, pago derivado, FIFO de stock y roles `veterinario`/`recepcion`/`administracion`), adaptado desde el día 1 para sincronización móvil (`updated_at`, filtros incrementales, tokens Bearer).

3. **Segundo proyecto independiente en Railway (`medvet-android-api`)**
   - Se crea un proyecto Railway separado con su propio PostgreSQL gestionado y servicio `api`, sin compartir base de datos ni variables con el proyecto web existente (`accurate-youthfulness`).
   - Evita cualquier riesgo de migración accidental o caída sobre el entorno MedVet actual mientras evoluciona el port Android.

## Consecuencias

- **Positivas:** despliegue aislado en Railway, contrato REST limpio con OpenAPI (`/docs`), cero impacto en `medvet`, y alineación directa con la arquitectura probada en `apps-android/cliente-api-sync`.
- **Negativas / Trade-offs:** mientras coexistan ambos sistemas, las reglas de negocio clave (anti-solapamiento, cálculo de costos, FIFO) deben mantenerse fielmente replicadas entre `medvet` y `medvet-android/server` según la matriz de `DOMAIN_AND_PARITY.md`.
