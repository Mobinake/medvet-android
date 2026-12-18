from fastapi import APIRouter

from app.core.config import get_settings
from app.schemas.health import ApiInfoOut

router = APIRouter(tags=["meta"])


@router.get("/info", response_model=ApiInfoOut)
def api_info() -> ApiInfoOut:
    settings = get_settings()
    return ApiInfoOut(
        service=settings.app_name,
        version=settings.app_version,
        environment=settings.environment,
        timezone=settings.timezone,
        currency_symbol=settings.currency_symbol,
        modules={
            "health": "ready",
            "auth": "ready",
            "signup": "ready",
            "clients": "ready",
            "animals": "ready",
            "appointments": "ready",
            "services": "ready",
            "payments": "ready",
            "payment_partials": "ready",
            "invoicing": "ready",
            "inventory": "ready",
            "templates": "ready",
            "documents": "ready",
            "emails": "ready",
            "finance": "ready",
            "todos": "ready",
        },
    )
