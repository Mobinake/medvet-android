from sqlalchemy import ForeignKey, Index, Integer, String, Text, text
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.core.database import Base
from app.models.base import TimestampMixin


class Client(TimestampMixin, Base):
    __tablename__ = "clients"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    name: Mapped[str] = mapped_column(String(255), nullable=False, index=True)
    cedula: Mapped[str] = mapped_column(String(15), default="", nullable=False)
    email: Mapped[str | None] = mapped_column(String(254), nullable=True)
    phone: Mapped[str] = mapped_column(String(40), default="", nullable=False)
    cellphone: Mapped[str] = mapped_column(String(40), default="", nullable=False)
    zipcode: Mapped[str] = mapped_column(String(9), default="", nullable=False)
    street: Mapped[str] = mapped_column(String(255), default="", nullable=False)
    street_complement: Mapped[str] = mapped_column(String(255), default="", nullable=False)
    number: Mapped[int | None] = mapped_column(Integer, nullable=True)
    district: Mapped[str] = mapped_column(String(255), default="", nullable=False)
    city: Mapped[str] = mapped_column(String(255), default="", nullable=False)
    state: Mapped[str] = mapped_column(String(255), default="", nullable=False)
    country: Mapped[str] = mapped_column(String(2), default="PY", nullable=False)
    note: Mapped[str] = mapped_column(Text, default="", nullable=False)

    animals = relationship("Animal", back_populates="owner")
    contacts = relationship(
        "ClientContact",
        back_populates="client",
        cascade="all, delete-orphan",
        passive_deletes=True,
        order_by="ClientContact.id",
    )


Index(
    "ux_clients_cedula",
    Client.cedula,
    unique=True,
    sqlite_where=text("cedula <> ''"),
    postgresql_where=text("cedula <> ''"),
)


class ClientContact(TimestampMixin, Base):
    __tablename__ = "client_contacts"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    client_id: Mapped[int] = mapped_column(
        ForeignKey("clients.id", ondelete="CASCADE"), nullable=False, index=True
    )
    name: Mapped[str] = mapped_column(String(255), default="", nullable=False)
    phone: Mapped[str] = mapped_column(String(40), default="", nullable=False)
    cellphone: Mapped[str] = mapped_column(String(40), default="", nullable=False)

    client = relationship("Client", back_populates="contacts")
