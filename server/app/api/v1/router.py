from fastapi import APIRouter

from app.api.v1 import (
    animals,
    appointments,
    auth,
    catalogs,
    clients,
    config,
    dashboard,
    documents,
    emails,
    finance,
    inventory,
    invoicing,
    meta,
    payments,
    reminders,
    search,
    services,
    sync,
    templates,
    todos,
    users,
)

api_v1_router = APIRouter(prefix="/api/v1")
api_v1_router.include_router(meta.router)
api_v1_router.include_router(auth.router)
api_v1_router.include_router(users.router)
api_v1_router.include_router(config.router)
api_v1_router.include_router(emails.router)
api_v1_router.include_router(todos.router)
api_v1_router.include_router(catalogs.router)
api_v1_router.include_router(clients.router)
api_v1_router.include_router(animals.router)
api_v1_router.include_router(appointments.router)
api_v1_router.include_router(dashboard.router)
api_v1_router.include_router(search.router)
api_v1_router.include_router(reminders.router)
api_v1_router.include_router(services.router)
api_v1_router.include_router(services.boosters_router)
api_v1_router.include_router(services.exams_router)
api_v1_router.include_router(payments.router)
api_v1_router.include_router(payments.methods_router)
api_v1_router.include_router(invoicing.router)
api_v1_router.include_router(inventory.router)
api_v1_router.include_router(templates.router)
api_v1_router.include_router(documents.router)
api_v1_router.include_router(finance.router)
api_v1_router.include_router(sync.router)
