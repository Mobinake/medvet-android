from sqlalchemy.orm import Session

from app.models.clinic_config import ClinicConfig

CLINIC_CONFIG_ID = 1


def get_clinic_config(db: Session) -> ClinicConfig | None:
    return db.get(ClinicConfig, CLINIC_CONFIG_ID)


def clinic_display_name(config: ClinicConfig | None) -> str:
    if config is None:
        return ""
    return (config.commercial_name.strip() or config.legal_name.strip() or "").strip()


def clinic_profile_complete(config: ClinicConfig | None) -> bool:
    if config is None:
        return False
    return bool(
        clinic_display_name(config)
        and config.tax_id.strip()
        and config.address.strip()
        and (config.phone.strip() or config.whatsapp.strip())
        and config.contact_email.strip()
    )


def clinic_whatsapp_signature(config: ClinicConfig | None) -> str:
    if config is None:
        return ""
    lineas: list[str] = []
    nombre = clinic_display_name(config)
    if nombre:
        lineas.append(nombre)
    contacto: list[str] = []
    telefono = config.phone.strip()
    whatsapp = config.whatsapp.strip()
    if telefono:
        contacto.append(f"Tel: {telefono}")
    if whatsapp:
        contacto.append(f"WhatsApp: {whatsapp}")
    if contacto:
        lineas.append(" · ".join(contacto))
    return "\n".join(lineas)
