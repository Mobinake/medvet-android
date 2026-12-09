from datetime import date

from sqlalchemy import Boolean, Date, ForeignKey, Index, Integer, String, Text, text
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.core.database import Base
from app.models.base import TimestampMixin


class Animal(TimestampMixin, Base):
    __tablename__ = "animals"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    owner_id: Mapped[int] = mapped_column(
        ForeignKey("clients.id", ondelete="RESTRICT"), nullable=False, index=True
    )
    specie_id: Mapped[int] = mapped_column(
        ForeignKey("species.id", ondelete="RESTRICT"), nullable=False, index=True
    )
    breed_id: Mapped[int] = mapped_column(
        ForeignKey("breeds.id", ondelete="RESTRICT"), nullable=False, index=True
    )
    color_id: Mapped[int | None] = mapped_column(
        ForeignKey("colors.id", ondelete="SET NULL"), nullable=True, index=True
    )
    name: Mapped[str] = mapped_column(String(120), nullable=False, index=True)
    sex: Mapped[str | None] = mapped_column(String(20), nullable=True)
    fur: Mapped[str | None] = mapped_column(String(5), nullable=True)
    birthdate: Mapped[date | None] = mapped_column(Date, nullable=True)
    spay_neuter: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)
    spay_neuter_date: Mapped[date | None] = mapped_column(Date, nullable=True)
    microchip: Mapped[str] = mapped_column(String(64), default="", nullable=False)
    is_deceased: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)
    note: Mapped[str] = mapped_column(Text, default="", nullable=False)

    owner = relationship("Client", back_populates="animals")
    specie = relationship("Specie")
    breed = relationship("Breed")
    color = relationship("Color")
    appointments = relationship("Appointment", back_populates="animal")

    @property
    def specie_name(self) -> str:
        return self.specie.name

    @property
    def breed_name(self) -> str:
        return self.breed.name

    @property
    def color_name(self) -> str | None:
        return self.color.name if self.color else None


Index(
    "ux_animals_microchip",
    Animal.microchip,
    unique=True,
    sqlite_where=text("microchip <> ''"),
    postgresql_where=text("microchip <> ''"),
)
