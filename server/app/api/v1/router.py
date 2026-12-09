from fastapi import APIRouter

from app.api.v1 import animals, appointments, auth, clients, meta

api_v1_router = APIRouter(prefix="/api/v1")
api_v1_router.include_router(meta.router)
api_v1_router.include_router(auth.router)
api_v1_router.include_router(clients.router)
api_v1_router.include_router(animals.router)
api_v1_router.include_router(appointments.router)
