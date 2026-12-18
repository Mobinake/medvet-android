from sqlalchemy import CheckConstraint, Integer, String, Text
from sqlalchemy.orm import Mapped, mapped_column

from app.core.database import Base
from app.models.base import TimestampMixin

SMTP_ENCRYPTIONS: tuple[str, ...] = ("none", "starttls", "tls")


class ClinicConfig(TimestampMixin, Base):
    """Fila única (id=1) con la configuración clínica global."""

    __tablename__ = "clinic_config"
    __table_args__ = (CheckConstraint("pagination >= 1", name="ck_clinic_config_pagination"),)

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    currency_symbol: Mapped[str] = mapped_column(String(8), default="₲", nullable=False)
    pagination: Mapped[int] = mapped_column(Integer, default=10, nullable=False)
    document_footer: Mapped[str] = mapped_column(Text, default="", nullable=False)
    logo_url: Mapped[str | None] = mapped_column(String(500), nullable=True)
    smtp_host: Mapped[str | None] = mapped_column(String(255), nullable=True)
    smtp_port: Mapped[int | None] = mapped_column(Integer, nullable=True)
    smtp_encryption: Mapped[str] = mapped_column(
        String(16), default="none", server_default="none", nullable=False
    )
    smtp_user: Mapped[str | None] = mapped_column(String(255), nullable=True)
    smtp_password_encrypted: Mapped[str | None] = mapped_column(Text, nullable=True)
    smtp_from_email: Mapped[str | None] = mapped_column(String(320), nullable=True)
    smtp_reply_to_email: Mapped[str | None] = mapped_column(String(320), nullable=True)

    @property
    def smtp_password_configured(self) -> bool:
        return bool(self.smtp_password_encrypted)

    @property
    def smtp_configured(self) -> bool:
        return bool(self.smtp_host and self.smtp_from_email)
