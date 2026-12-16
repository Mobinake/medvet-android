"""Visibilidad de citas compartida entre agenda, panel, búsqueda y servicios."""

from sqlalchemy import ColumnElement, or_

from app.models.appointment import Appointment
from app.models.user import User, UserRole


def visible_para(user: User, appointment: Appointment) -> bool:
    """El veterinario opera sus citas y las que aún no tienen profesional."""
    if user.role != UserRole.VETERINARIO.value:
        return True
    return appointment.professional_id in (None, user.id)


def filtro_visible_para(user: User) -> ColumnElement[bool] | None:
    """Cláusula SQL equivalente a `visible_para`; `None` si ve todas."""
    if user.role != UserRole.VETERINARIO.value:
        return None
    return or_(
        Appointment.professional_id == user.id,
        Appointment.professional_id.is_(None),
    )
