from datetime import datetime

from sqlalchemy import CheckConstraint, DateTime, ForeignKey, Integer, String, Text
from sqlalchemy.orm import Mapped, mapped_column

from app.core.database import Base
from app.models.base import TimestampMixin

EMAIL_KINDS: tuple[str, ...] = ("document", "notice", "test")
EMAIL_STATUSES: tuple[str, ...] = ("sent", "failed")


class EmailLog(TimestampMixin, Base):
    """Historial de correos enviados (o fallidos) por la clínica."""

    __tablename__ = "email_logs"
    __table_args__ = (
        CheckConstraint(
            "kind IN ('document', 'notice', 'test')",
            name="ck_email_logs_kind",
        ),
        CheckConstraint(
            "status IN ('sent', 'failed')",
            name="ck_email_logs_status",
        ),
    )

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    created_by_id: Mapped[int | None] = mapped_column(
        ForeignKey("users.id", ondelete="SET NULL"), nullable=True
    )
    to_email: Mapped[str] = mapped_column(String(320), nullable=False)
    subject: Mapped[str] = mapped_column(String(255), nullable=False)
    body: Mapped[str] = mapped_column(Text, default="", nullable=False)
    kind: Mapped[str] = mapped_column(String(16), nullable=False)
    status: Mapped[str] = mapped_column(String(16), nullable=False)
    error: Mapped[str | None] = mapped_column(Text, nullable=True)
    attachment_name: Mapped[str | None] = mapped_column(String(255), nullable=True)
    sent_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
