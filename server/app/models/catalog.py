from sqlalchemy import ForeignKey, Integer, String, UniqueConstraint
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.core.database import Base
from app.models.base import TimestampMixin


class Specie(TimestampMixin, Base):
    __tablename__ = "species"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    name: Mapped[str] = mapped_column(String(100), unique=True, nullable=False, index=True)

    breeds = relationship(
        "Breed",
        back_populates="specie",
        cascade="all, delete-orphan",
        passive_deletes=True,
    )
    colors = relationship(
        "Color",
        back_populates="specie",
        cascade="all, delete-orphan",
        passive_deletes=True,
    )


class Breed(TimestampMixin, Base):
    __tablename__ = "breeds"
    __table_args__ = (UniqueConstraint("specie_id", "name", name="uq_breeds_specie_name"),)

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    name: Mapped[str] = mapped_column(String(100), nullable=False, index=True)
    specie_id: Mapped[int] = mapped_column(
        ForeignKey("species.id", ondelete="CASCADE"), nullable=False, index=True
    )

    specie = relationship("Specie", back_populates="breeds")


class Color(TimestampMixin, Base):
    __tablename__ = "colors"
    __table_args__ = (UniqueConstraint("specie_id", "name", name="uq_colors_specie_name"),)

    id: Mapped[int] = mapped_column(Integer, primary_key=True, index=True)
    name: Mapped[str] = mapped_column(String(100), nullable=False, index=True)
    specie_id: Mapped[int] = mapped_column(
        ForeignKey("species.id", ondelete="CASCADE"), nullable=False, index=True
    )

    specie = relationship("Specie", back_populates="colors")
