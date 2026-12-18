from sqlalchemy import CheckConstraint, Integer, String, Text
from sqlalchemy.orm import Mapped, mapped_column

from app.core.database import Base
from app.models.base import TimestampMixin


class ClinicConfig(TimestampMixin, Base):
    """Fila única (id=1) con la configuración clínica global."""

    __tablename__ = "clinic_config"
    __table_args__ = (CheckConstraint("pagination >= 1", name="ck_clinic_config_pagination"),)

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    clinic_name: Mapped[str] = mapped_column(
        String(150), default="", server_default="", nullable=False
    )
    currency_symbol: Mapped[str] = mapped_column(String(8), default="₲", nullable=False)
    pagination: Mapped[int] = mapped_column(Integer, default=10, nullable=False)
    document_footer: Mapped[str] = mapped_column(Text, default="", nullable=False)
    logo_url: Mapped[str | None] = mapped_column(String(500), nullable=True)
