from app.core.database import Base
from app.models.animal import Animal
from app.models.appointment import (
    BLOCKING_STATUSES,
    CLOSED_STATUSES,
    Appointment,
    AppointmentDayLock,
    AppointmentStatus,
)
from app.models.catalog import Breed, Color, Specie
from app.models.client import Client, ClientContact
from app.models.clinic_config import ClinicConfig
from app.models.documents import (
    TEMPLATE_FILE_DESCRIPTOR,
    TEMPLATE_KINDS,
    TEMPLATE_TEXT,
    Document,
    Template,
)
from app.models.email_log import EMAIL_KINDS, EMAIL_STATUSES, EmailLog
from app.models.idempotency import IdempotencyKey
from app.models.inventory import (
    INICIAL_LOT,
    MOVEMENT_TYPES,
    InventoryCategory,
    InventoryUnit,
    Product,
    StockBatch,
    StockMovement,
)
from app.models.invoicing import TIMBRADO_PLACEHOLDER, Invoice, InvoiceLine, InvoiceSerie
from app.models.payment import (
    INSTALLMENT_CHOICES,
    Payment,
    PaymentAdjustment,
    PaymentMethod,
    PaymentRegister,
)
from app.models.security import LoginAttempt, RefreshToken
from app.models.service import (
    BOOSTER_FREQUENCIES,
    EXAM_TYPES,
    SERVICE_TYPES,
    Consultation,
    ConsultationType,
    Exam,
    ExamCategory,
    ExamName,
    ReminderLog,
    Service,
    Vaccine,
    VaccineType,
    exam_items,
)
from app.models.user import User, UserRole

__all__ = [
    "Animal",
    "Appointment",
    "BOOSTER_FREQUENCIES",
    "Consultation",
    "ConsultationType",
    "EMAIL_KINDS",
    "EMAIL_STATUSES",
    "EXAM_TYPES",
    "EmailLog",
    "Exam",
    "ExamCategory",
    "ExamName",
    "INSTALLMENT_CHOICES",
    "Invoice",
    "InvoiceLine",
    "InvoiceSerie",
    "Payment",
    "PaymentAdjustment",
    "PaymentMethod",
    "PaymentRegister",
    "ReminderLog",
    "SERVICE_TYPES",
    "Service",
    "Vaccine",
    "VaccineType",
    "exam_items",
    "AppointmentDayLock",
    "AppointmentStatus",
    "BLOCKING_STATUSES",
    "CLOSED_STATUSES",
    "Base",
    "Breed",
    "Client",
    "ClientContact",
    "ClinicConfig",
    "Color",
    "Document",
    "IdempotencyKey",
    "INICIAL_LOT",
    "InventoryCategory",
    "InventoryUnit",
    "LoginAttempt",
    "MOVEMENT_TYPES",
    "Product",
    "RefreshToken",
    "Specie",
    "StockBatch",
    "StockMovement",
    "TEMPLATE_FILE_DESCRIPTOR",
    "TEMPLATE_KINDS",
    "TEMPLATE_TEXT",
    "TIMBRADO_PLACEHOLDER",
    "Template",
    "User",
    "UserRole",
]
