from datetime import date, datetime
from enum import StrEnum

from sqlalchemy import (
    CheckConstraint,
    Date,
    DateTime,
    ForeignKey,
    Index,
    Integer,
    String,
    Text,
    text,
)
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.core.database import Base
from app.models.base import TimestampMixin


class AppointmentStatus(StrEnum):
    PENDING = "pending"
    CONFIRMED = "confirmed"
    IN_CONSULTATION = "in_consultation"
    ATTENDED = "attended"
    CANCELLED = "cancelled"
    NO_SHOW = "no_show"


BLOCKING_STATUSES: tuple[str, ...] = (
    AppointmentStatus.PENDING.value,
    AppointmentStatus.CONFIRMED.value,
    AppointmentStatus.IN_CONSULTATION.value,
    AppointmentStatus.ATTENDED.value,
)
CLOSED_STATUSES: tuple[str, ...] = (
    AppointmentStatus.CANCELLED.value,
    AppointmentStatus.NO_SHOW.value,
)

MAX_APPOINTMENT_SPAN_HOURS = 24

_BLOCKING_SQL = ", ".join(f"'{status}'" for status in BLOCKING_STATUSES)


class Appointment(TimestampMixin, Base):
    __tablename__ = "appointments"
    __table_args__ = (
        CheckConstraint("end_at > start_at", name="ck_appointments_end_after_start"),
        Index("ix_appointments_start_status", "start_at", "status"),
    )

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    animal_id: Mapped[int] = mapped_column(
        Integer,
        ForeignKey("animals.id", ondelete="CASCADE"),
        nullable=False,
        index=True,
    )
    professional_id: Mapped[int | None] = mapped_column(
        Integer,
        ForeignKey("users.id", ondelete="SET NULL"),
        nullable=True,
        index=True,
    )
    consultation_type_name: Mapped[str] = mapped_column(
        String(120),
        default="Consulta general",
        nullable=False,
    )
    start_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)
    end_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)
    status: Mapped[str] = mapped_column(
        String(24),
        default=AppointmentStatus.PENDING.value,
        nullable=False,
    )
    notes: Mapped[str] = mapped_column(Text, default="", nullable=False)
    consultation_id: Mapped[int | None] = mapped_column(
        Integer,
        ForeignKey(
            "consultations.id",
            ondelete="SET NULL",
            use_alter=True,
            name="fk_appointments_consultation_id",
        ),
        nullable=True,
    )

    animal = relationship("Animal", back_populates="appointments")
    professional = relationship("User")


class AppointmentDayLock(TimestampMixin, Base):
    """Una fila por día local: SELECT FOR UPDATE serializa escrituras del día."""

    __tablename__ = "appointment_day_locks"

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    day: Mapped[date] = mapped_column(Date, unique=True, nullable=False, index=True)


Index("ux_appointments_consultation_id", Appointment.consultation_id, unique=True)
Index(
    "ux_appointments_blocking_professional_start",
    Appointment.professional_id,
    Appointment.start_at,
    unique=True,
    sqlite_where=text(f"status IN ({_BLOCKING_SQL}) AND professional_id IS NOT NULL"),
    postgresql_where=text(f"status IN ({_BLOCKING_SQL}) AND professional_id IS NOT NULL"),
)
Index(
    "ux_appointments_blocking_start",
    Appointment.start_at,
    unique=True,
    sqlite_where=text(f"status IN ({_BLOCKING_SQL}) AND professional_id IS NULL"),
    postgresql_where=text(f"status IN ({_BLOCKING_SQL}) AND professional_id IS NULL"),
)
