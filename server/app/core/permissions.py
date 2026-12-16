"""Matriz RBAC espejo de `medvet/custom_user` (GRUPOS + PERMISOS_EXCLUIDOS).

El codename canónico es `<app_label>.<accion>_<modelo>` en minúsculas. El app
label de la app clínica es `services` (plural), que es lo que expone
`GET /api/v1/auth/me` y lo que compara el cliente Android (#47).
"""

from app.models.user import UserRole

_ACTIONS = ("add", "change", "delete", "view")
_WRITE_ACTIONS = ("add", "change", "delete")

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

# Matriz de `docs/DOMAIN_AND_PARITY.md` §2: veterinario ve y edita clientes y
# animales, y recepción gestiona agenda y cobros con servicios clínicos de solo
# lectura (#47).
_ROLE_APPS: dict[str, tuple[str, ...]] = {
    UserRole.VETERINARIO.value: ("client", "animal", "appointment", "services"),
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

# ABM de catálogos globales: reservado a `admin` y `administracion`; ni
# `veterinario` ni `recepcion` mutan especies/razas/colores (#106).
_CATALOGOS_GLOBALES_ABM = frozenset(
    {
        "animal.add_specie",
        "animal.change_specie",
        "animal.delete_specie",
        "animal.add_breed",
        "animal.add_color",
    }
)

# Recepción agenda y cobra, pero no firma actos clínicos: sin `add/change/delete`
# de la app `services` (solo `view_*`). #47
_RECEPCION_SERVICIOS_LECTURA = frozenset(
    f"services.{action}_{model.lower()}"
    for model in _APP_MODELS["services"]
    for action in _WRITE_ACTIONS
)

_EXCLUDED: dict[str, frozenset[str]] = {
    UserRole.VETERINARIO.value: frozenset({"animal.delete_animal"})
    | _CATALOGOS_GLOBALES_ABM,
    UserRole.RECEPCION.value: _RECEPCION_SERVICIOS_LECTURA | _CATALOGOS_GLOBALES_ABM,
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


# Compatibilidad explícita: `service.*` (singular) fue el codename histórico del
# backend; sigue aceptándose como alias legado, pero el contrato público y los
# decoradores usan siempre `services.*` (#47).
_APP_ALIASES: dict[str, str] = {"service": "services"}


def _normalizar(codename: str) -> str:
    app_label, separador, resto = codename.partition(".")
    if not separador:
        return codename
    return f"{_APP_ALIASES.get(app_label, app_label)}.{resto}"


def has_permission(role: str, codename: str) -> bool:
    return _normalizar(codename) in _ROLE_PERMISSIONS.get(role, frozenset())
