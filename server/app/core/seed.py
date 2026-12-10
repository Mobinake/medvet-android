from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.models.catalog import Breed, Color, Specie

BASE_SPECIES: dict[str, tuple[tuple[str, ...], tuple[str, ...]]] = {
    "Canino": (
        ("Mestizo", "Labrador Retriever", "Pastor Alemán", "Bulldog", "Caniche"),
        ("Negro", "Blanco", "Marrón", "Gris", "Atigrado"),
    ),
    "Felino": (
        ("Mestizo", "Siamés", "Persa", "Angora"),
        ("Negro", "Blanco", "Naranja", "Gris", "Atigrado"),
    ),
    "Equino": (("Mestizo", "Cuarto de Milla", "Pura Sangre"), ("Zaino", "Tordillo", "Alazán")),
    "Ave": (("Mestizo", "Canario", "Periquito"), ("Amarillo", "Verde", "Azul")),
    "Roedor": (("Mestizo", "Hámster", "Cobayo"), ("Blanco", "Marrón", "Negro")),
    "Reptil": (("Mestizo", "Tortuga", "Iguana"), ("Verde", "Marrón")),
}


def seed_catalogs(db: Session) -> None:
    """Siembra idempotente de especies, razas y colores base (por nombre)."""
    for specie_name, (breeds, colors) in BASE_SPECIES.items():
        specie = db.scalar(select(Specie).where(Specie.name == specie_name))
        if specie is None:
            specie = Specie(name=specie_name)
            db.add(specie)
            db.flush()

        existing_breeds = set(
            db.scalars(select(Breed.name).where(Breed.specie_id == specie.id)).all()
        )
        for breed_name in breeds:
            if breed_name not in existing_breeds:
                db.add(Breed(name=breed_name, specie_id=specie.id))

        existing_colors = set(
            db.scalars(select(Color.name).where(Color.specie_id == specie.id)).all()
        )
        for color_name in colors:
            if color_name not in existing_colors:
                db.add(Color(name=color_name, specie_id=specie.id))

    try:
        db.flush()
        db.commit()
    except IntegrityError:
        db.rollback()


if __name__ == "__main__":
    from app.core.database import SessionLocal

    with SessionLocal() as session:
        seed_catalogs(session)
    print("Catálogos base sembrados.")
