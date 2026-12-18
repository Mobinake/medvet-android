from datetime import UTC, date, datetime
from decimal import Decimal

from sqlalchemy import (
    Column,
    Date,
    DateTime,
    ForeignKey,
    Index,
    Integer,
    Numeric,
    String,
    Table,
    Text,
    UniqueConstraint,
    event,
    func,
    inspect,
    or_,
    select,
)
from sqlalchemy.orm import Mapped, Session, mapped_column, relationship

from app.core.database import Base
from app.models.base import TimestampMixin
from app.models.payment import Payment, PaymentRegister

BOOSTER_FREQUENCIES: tuple[str, ...] = ("15d", "30d", "1y", "daily", "custom")
EXAM_TYPES: tuple[str, ...] = ("collect", "request", "annex")
SERVICE_TYPES: tuple[str, ...] = ("consultation", "vaccine", "exam")

CONSULTATION = "consultation"
VACCINE = "vaccine"
EXAM = "exam"
BOOSTER_CUSTOM = "custom"


class ConsultationType(TimestampMixin, Base):
    __tablename__ = "consultation_types"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    name: Mapped[str] = mapped_column(String(100), nullable=False, index=True)
    price: Mapped[Decimal] = mapped_column(Numeric(10, 2), nullable=False)


class VaccineType(TimestampMixin, Base):
    __tablename__ = "vaccine_types"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    name: Mapped[str] = mapped_column(String(100), nullable=False, index=True)
    price: Mapped[Decimal] = mapped_column(Numeric(10, 2), nullable=False)
    vaccine_for_id: Mapped[int | None] = mapped_column(
        ForeignKey("species.id", ondelete="CASCADE"), nullable=True, index=True
    )
    booster_frequency: Mapped[str] = mapped_column(
        String(10), default=BOOSTER_CUSTOM, nullable=False
    )

    specie = relationship("Specie")


class ExamCategory(TimestampMixin, Base):
    __tablename__ = "exam_categories"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    name: Mapped[str] = mapped_column(String(100), nullable=False, index=True)

    exams = relationship("ExamName", back_populates="category")


class ExamName(TimestampMixin, Base):
    __tablename__ = "exam_names"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    name: Mapped[str] = mapped_column(String(100), nullable=False, index=True)
    price: Mapped[Decimal] = mapped_column(Numeric(10, 2), nullable=False)
    category_id: Mapped[int] = mapped_column(
        ForeignKey("exam_categories.id", ondelete="RESTRICT"), nullable=False, index=True
    )

    category = relationship("ExamCategory", back_populates="exams")


exam_items = Table(
    "exam_items",
    Base.metadata,
    Column("id", Integer, primary_key=True),
    Column(
        "exam_id",
        Integer,
        ForeignKey("exams.id", ondelete="CASCADE"),
        nullable=False,
        index=True,
    ),
    Column(
        "exam_name_id",
        Integer,
        ForeignKey("exam_names.id", ondelete="RESTRICT"),
        nullable=False,
        index=True,
    ),
    UniqueConstraint("exam_id", "exam_name_id", name="uq_exam_items_exam_name"),
)


class Service(TimestampMixin, Base):
    __tablename__ = "services"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    animal_id: Mapped[int] = mapped_column(
        ForeignKey("animals.id", ondelete="CASCADE"), nullable=False, index=True
    )
    service_type: Mapped[str] = mapped_column(String(20), nullable=False, index=True)
    date: Mapped[date] = mapped_column(Date, nullable=False, index=True)
    service_cost: Mapped[Decimal | None] = mapped_column(Numeric(10, 2), nullable=True)
    payment_id: Mapped[int | None] = mapped_column(
        ForeignKey("payment_registers.id", ondelete="RESTRICT"), nullable=True, index=True
    )
    invoice_id: Mapped[int | None] = mapped_column(
        ForeignKey("invoices.id", ondelete="RESTRICT"), nullable=True, index=True
    )

    __mapper_args__ = {"polymorphic_on": service_type, "polymorphic_identity": "service"}

    animal = relationship("Animal")
    payment = relationship("PaymentRegister", back_populates="services")
    invoice = relationship("Invoice")

    @property
    def paid(self) -> bool:
        """Estado DERIVADO, sin campo: con cobro, si el saldo real quedó cubierto;
        sin cobro, si el costo es 0 o si ya hay factura emitida.

        Paridad `services/models.py::paid` (#13, punto 9-B del original). El
        costo se compara numéricamente porque tras un create() puede quedar como
        string en memoria. `fully_paid` cubre cuotas fijas y abonos parciales (#148).
        """
        if self.payment_id is not None:
            return self.payment.fully_paid
        if self.invoice_id is not None:
            return True
        if self.service_cost is None:
            return False
        return Decimal(str(self.service_cost)) == 0

    @classmethod
    def unpaid_qs(cls):
        """Servicios impagos: la regla de `paid` replicada a nivel ORM.

        Paridad `Service.unpaid_qs()` del original: sin cobro y costo NULL o
        distinto de 0 y sin factura, o con cobro cuyas cuotas todavía no se
        cubrieron. `service_cost != 0` no matchea NULL, por eso se incluye
        explícitamente. El conteo va en subquery (no en GROUP BY) para no
        romper el SELECT polimórfico.
        """
        pagos = (
            select(
                Payment.payment_register_id.label("register_id"),
                func.count().label("total"),
                func.count(Payment.amount).label("con_monto"),
                func.coalesce(func.sum(Payment.amount), 0).label("monto"),
            )
            .group_by(Payment.payment_register_id)
            .subquery()
        )
        pagadas_legado = (
            (func.coalesce(pagos.c.con_monto, 0) == 0)
            & (func.coalesce(pagos.c.total, 0) >= PaymentRegister.installment)
        )
        cubierto = func.coalesce(pagos.c.monto, 0) >= PaymentRegister.total
        return (
            select(cls)
            .outerjoin(PaymentRegister, PaymentRegister.id == cls.payment_id)
            .outerjoin(pagos, pagos.c.register_id == cls.payment_id)
            .where(
                or_(
                    (cls.payment_id.is_(None))
                    & or_(cls.service_cost.is_(None), cls.service_cost != 0)
                    & cls.invoice_id.is_(None),
                    cls.payment_id.is_not(None) & ~(pagadas_legado | cubierto),
                )
            )
        )


class Consultation(Service):
    __tablename__ = "consultations"

    id: Mapped[int] = mapped_column(
        ForeignKey("services.id", ondelete="CASCADE"), primary_key=True, index=True
    )
    consultation_type_id: Mapped[int] = mapped_column(
        ForeignKey("consultation_types.id", ondelete="RESTRICT"), nullable=False, index=True
    )
    appointment_id: Mapped[int | None] = mapped_column(
        ForeignKey(
            "appointments.id",
            ondelete="SET NULL",
            use_alter=True,
            name="fk_consultations_appointment_id",
        ),
        nullable=True,
        index=True,
    )
    title: Mapped[str] = mapped_column(String(255), default="", nullable=False)
    temperature: Mapped[Decimal | None] = mapped_column(Numeric(4, 1), nullable=True)
    bodyweight: Mapped[Decimal | None] = mapped_column(Numeric(6, 2), nullable=True)
    body_condition: Mapped[str] = mapped_column(String(1), default="", nullable=False)
    hydration: Mapped[str] = mapped_column(String(25), default="", nullable=False)
    mucous_membrane: Mapped[str] = mapped_column(String(10), default="", nullable=False)
    palpable_thyroid: Mapped[str] = mapped_column(String(10), default="", nullable=False)
    palpable_thyroid_note: Mapped[str] = mapped_column(String(255), default="", nullable=False)
    auscultation: Mapped[str] = mapped_column(String(10), default="", nullable=False)
    auscultation_note: Mapped[str] = mapped_column(String(255), default="", nullable=False)
    abdominal_palpation: Mapped[str] = mapped_column(String(10), default="", nullable=False)
    abdominal_palpation_note: Mapped[str] = mapped_column(String(255), default="", nullable=False)
    additional_findings: Mapped[str] = mapped_column(Text, default="", nullable=False)
    indications: Mapped[str] = mapped_column(Text, default="", nullable=False)

    __mapper_args__ = {"polymorphic_identity": CONSULTATION}

    consultation_type = relationship("ConsultationType")

    @property
    def consultation_type_name(self) -> str:
        return self.consultation_type.name


class Vaccine(Service):
    __tablename__ = "vaccines"

    id: Mapped[int] = mapped_column(
        ForeignKey("services.id", ondelete="CASCADE"), primary_key=True, index=True
    )
    vaccine_type_id: Mapped[int] = mapped_column(
        ForeignKey("vaccine_types.id", ondelete="RESTRICT"), nullable=False, index=True
    )
    vaccine_in_consultation_id: Mapped[int | None] = mapped_column(
        ForeignKey("consultations.id", ondelete="SET NULL"), nullable=True, index=True
    )
    lot: Mapped[str] = mapped_column(String(255), default="", nullable=False)
    booster: Mapped[date | None] = mapped_column(Date, nullable=True, index=True)
    booster_frequency: Mapped[str] = mapped_column(
        String(10), default=BOOSTER_CUSTOM, nullable=False
    )
    note: Mapped[str] = mapped_column(Text, default="", nullable=False)

    __mapper_args__ = {"polymorphic_identity": VACCINE}

    vaccine_type = relationship("VaccineType")

    @property
    def vaccine_type_name(self) -> str:
        return self.vaccine_type.name


class Exam(Service):
    __tablename__ = "exams"

    id: Mapped[int] = mapped_column(
        ForeignKey("services.id", ondelete="CASCADE"), primary_key=True, index=True
    )
    exam_in_consultation_id: Mapped[int | None] = mapped_column(
        ForeignKey("consultations.id", ondelete="SET NULL"), nullable=True, index=True
    )
    exam_type: Mapped[str] = mapped_column(String(10), default="collect", nullable=False)
    note: Mapped[str] = mapped_column(Text, default="", nullable=False)
    attachment_name: Mapped[str] = mapped_column(String(255), default="", nullable=False)
    attachment_path: Mapped[str] = mapped_column(String(512), default="", nullable=False)

    __mapper_args__ = {"polymorphic_identity": EXAM}

    exam_names = relationship(
        "ExamName",
        secondary=exam_items,
        order_by="ExamName.name",
    )

    @property
    def attachment_url(self) -> str | None:
        if not self.attachment_name:
            return None
        return f"/api/v1/exams/{self.id}/attachment"


# Una cita no puede tener dos consultas: el enlace cita→consulta es 1:1 (#46).
Index(
    "ux_consultations_appointment_id",
    Consultation.appointment_id,
    unique=True,
)


class ReminderLog(TimestampMixin, Base):
    __tablename__ = "reminder_logs"
    # why: constantes de clase y no columnas: `kind` es texto libre en la tabla,
    # así que agregar un tipo de recordatorio no necesita migración — #17
    KIND_BOOSTER = "booster"
    KIND_UNPAID = "unpaid"
    KINDS: tuple[str, ...] = (KIND_BOOSTER, KIND_UNPAID)
    __table_args__ = (
        UniqueConstraint(
            "kind", "subject_id", "target_date", name="uq_reminder_logs_envio"
        ),
        Index("ix_reminder_logs_kind_target_date", "kind", "target_date"),
    )

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    kind: Mapped[str] = mapped_column(String(20), nullable=False)
    subject_id: Mapped[int] = mapped_column(Integer, nullable=False)
    target_date: Mapped[date] = mapped_column(Date, nullable=False, index=True)
    sent_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(UTC), nullable=False
    )
    # why: la fila es el candado del envío: se inserta y confirma ANTES de
    # imprimir (claim) y `delivered_at` se marca después. Una fila con
    # `delivered_at` NULL es un claim de una corrida caída y se re-emite — #17
    delivered_at: Mapped[datetime | None] = mapped_column(
        DateTime(timezone=True), nullable=True
    )


@event.listens_for(Session, "before_flush")
def _marcar_actualizacion(session: Session, _context, _instances) -> None:
    """`updated_at` vive en `services`: sin esto un UPDATE de la tabla hija no la toca.

    why: `include_collections=True` porque cambiar solo `exam_names` (M2M) deja la
    fila de `services` intacta y el delta sync nunca vería el cambio (#46).
    """
    for entidad in session.dirty:
        if not isinstance(entidad, Service):
            continue
        if inspect(entidad).attrs.updated_at.history.has_changes():
            continue
        if session.is_modified(entidad, include_collections=True):
            entidad.updated_at = datetime.now(UTC)
