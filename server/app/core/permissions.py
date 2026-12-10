"""Matriz RBAC espejo de `medvet/custom_user` (GRUPOS + PERMISOS_EXCLUIDOS)."""

from app.models.user import UserRole

_ACTIONS = ("add", "change", "delete", "view")

# Modelos por app Django de `medvet`; el codename resultante es
# "<app>.<accion>_<modelo>", igual que django.contrib.auth.Permission.
_APP_MODELS: dict[str, tuple[str, ...]] = {
    "client": ("Client", "ClientContact"),
    "animal": ("Specie", "Breed", "Color", "Animal"),
    "appointment": ("Appointment", "AppointmentDayLock"),
    "services": (
        "ConsultationType",
        "VaccineType",
        "ExamCategory",
        "ExamName",
        "Service",
        "Consultation",
        "Vaccine",
        "Exam",
        "ReminderLog",
    ),
    "payment": ("PaymentMethod", "PaymentRegister", "Payment"),
    "inventory": ("Category", "Unit", "Product", "StockMovement", "StockBatch"),
    "invoicing": ("InvoiceSerie", "Invoice", "InvoiceLine"),
    "custom_user": ("User", "PermisosOtorgadosPorHook"),
    "configuration": ("Image", "Document", "Page"),
}

_ROLE_APPS: dict[str, tuple[str, ...]] = {
    UserRole.VETERINARIO.value: ("animal", "appointment", "services"),
    UserRole.RECEPCION.value: ("client", "animal", "appointment", "services", "payment"),
    UserRole.ADMINISTRACION.value: (
        "client",
        "animal",
        "appointment",
        "services",
        "payment",
        "inventory",
        "invoicing",
        "custom_user",
        "configuration",
    ),
}

_EXCLUDED: dict[str, frozenset[str]] = {
    UserRole.VETERINARIO.value: frozenset({"animal.delete_animal"}),
}


def _codenames(app_label: str) -> list[str]:
    return [
        f"{app_label}.{action}_{model.lower()}"
        for model in _APP_MODELS[app_label]
        for action in _ACTIONS
    ]


ALL_PERMISSIONS: tuple[str, ...] = tuple(
    codename for app_label in _APP_MODELS for codename in _codenames(app_label)
)

_ROLE_PERMISSIONS: dict[str, frozenset[str]] = {
    role: frozenset(
        codename
        for app_label in app_labels
        for codename in _codenames(app_label)
        if codename not in _EXCLUDED.get(role, frozenset())
    )
    for role, app_labels in _ROLE_APPS.items()
}
_ROLE_PERMISSIONS[UserRole.ADMIN.value] = frozenset(ALL_PERMISSIONS)


def permissions_for_role(role: str) -> list[str]:
    """Codenames ordenados y estables del rol; un rol desconocido no hereda nada."""
    return sorted(_ROLE_PERMISSIONS.get(role, frozenset()))


# El contrato móvil nombra la app clínica `service`; el app label de Django es `services`.
_APP_ALIASES: dict[str, str] = {"service": "services"}


def _normalizar(codename: str) -> str:
    app_label, separador, resto = codename.partition(".")
    if not separador:
        return codename
    return f"{_APP_ALIASES.get(app_label, app_label)}.{resto}"


def has_permission(role: str, codename: str) -> bool:
    return _normalizar(codename) in _ROLE_PERMISSIONS.get(role, frozenset())
