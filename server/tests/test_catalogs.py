from collections.abc import Callable

from fastapi.testclient import TestClient
from sqlalchemy import func, select
from sqlalchemy.orm import Session

from app.models.animal import Animal
from app.models.catalog import Breed, Specie
from app.models.user import User

API = "/api/v1/catalogs"


def test_seed_idempotente_y_filtros(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    species = client.get(f"{API}/species", headers=headers).json()
    assert len(species) >= 6

    from app.core.seed import seed_catalogs

    seed_catalogs(db_session)
    total_species = db_session.scalar(select(func.count()).select_from(Specie))
    assert total_species == len(species)

    breeds = client.get(
        f"{API}/breeds",
        params={"specie_id": catalog_refs["specie_id"]},
        headers=headers,
    ).json()
    assert breeds
    assert all(item["specie_id"] == catalog_refs["specie_id"] for item in breeds)

    colors = client.get(
        f"{API}/colors",
        params={"specie_id": catalog_refs["specie_id"]},
        headers=headers,
    ).json()
    assert colors


def test_alta_de_catalogo_y_duplicado(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    creada = client.post(f"{API}/species", json={"name": "Anfibio"}, headers=headers)
    assert creada.status_code == 201
    specie_id = creada.json()["id"]

    duplicada = client.post(f"{API}/species", json={"name": "Anfibio"}, headers=headers)
    assert duplicada.status_code == 409

    raza = client.post(
        f"{API}/breeds",
        json={"name": "Rana verde", "specie_id": specie_id},
        headers=headers,
    )
    assert raza.status_code == 201
    repetida = client.post(
        f"{API}/breeds",
        json={"name": "Rana verde", "specie_id": specie_id},
        headers=headers,
    )
    assert repetida.status_code == 409


def test_catalogo_nombres_solo_espacios_devuelve_422(
    client: TestClient,
    catalog_refs: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)

    especie = client.post(f"{API}/species", json={"name": "   "}, headers=headers)
    assert especie.status_code == 422

    raza = client.post(
        f"{API}/breeds",
        json={"name": "   ", "specie_id": catalog_refs["specie_id"]},
        headers=headers,
    )
    assert raza.status_code == 422

    color = client.post(
        f"{API}/colors",
        json={"name": "   ", "specie_id": catalog_refs["specie_id"]},
        headers=headers,
    )
    assert color.status_code == 422


def test_cascada_especie_raza_color(
    client: TestClient,
    db_session: Session,
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    creada = client.post(f"{API}/species", json={"name": "Temporal"}, headers=headers)
    specie_id = creada.json()["id"]
    client.post(
        f"{API}/breeds",
        json={"name": "Raza temporal", "specie_id": specie_id},
        headers=headers,
    )
    client.post(
        f"{API}/colors",
        json={"name": "Color temporal", "specie_id": specie_id},
        headers=headers,
    )

    borrado = client.delete(f"{API}/species/{specie_id}", headers=headers)
    assert borrado.status_code == 204

    quedan_razas = db_session.scalar(
        select(func.count()).select_from(Breed).where(Breed.specie_id == specie_id),
    )
    assert quedan_razas == 0


def test_no_borra_especie_en_uso(
    client: TestClient,
    db_session: Session,
    catalog_refs: dict[str, int],
    sample_client: dict[str, int],
    admin_user: User,
    admin_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(admin_user.username, admin_password)
    db_session.add(
        Animal(
            owner_id=sample_client["id"],
            specie_id=catalog_refs["specie_id"],
            breed_id=catalog_refs["breed_id"],
            color_id=catalog_refs["color_id"],
            name="Firulais",
        ),
    )
    db_session.commit()

    borrado = client.delete(f"{API}/species/{catalog_refs['specie_id']}", headers=headers)
    assert borrado.status_code == 409


def test_catalogo_global_solo_abm_administrativo(
    client: TestClient,
    catalog_refs: dict[str, int],
    recepcion_user: User,
    recepcion_password: str,
    vet_user: User,
    vet_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    for username, password in (
        (recepcion_user.username, recepcion_password),
        (vet_user.username, vet_password),
    ):
        headers = auth_headers(username, password)
        assert (
            client.post(
                f"{API}/species",
                json={"name": "No permitida"},
                headers=headers,
            ).status_code
            == 403
        )
        assert (
            client.patch(
                f"{API}/species/{catalog_refs['specie_id']}",
                json={"name": "Otra"},
                headers=headers,
            ).status_code
            == 403
        )
        assert (
            client.delete(
                f"{API}/species/{catalog_refs['specie_id']}",
                headers=headers,
            ).status_code
            == 403
        )
        assert (
            client.post(
                f"{API}/breeds",
                json={"name": "No permitida", "specie_id": catalog_refs["specie_id"]},
                headers=headers,
            ).status_code
            == 403
        )
        assert (
            client.post(
                f"{API}/colors",
                json={"name": "No permitido", "specie_id": catalog_refs["specie_id"]},
                headers=headers,
            ).status_code
            == 403
        )


def test_veterinario_mantiene_alta_de_catalogos_clinicos(
    client: TestClient,
    catalog_refs: dict[str, int],
    vet_user: User,
    vet_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(vet_user.username, vet_password)
    consulta = client.post(
        f"{API}/consultation-types",
        json={"name": "Consulta veterinaria", "price": "120.50"},
        headers=headers,
    )
    assert consulta.status_code == 201, consulta.text
    vacuna = client.post(
        f"{API}/vaccine-types",
        json={
            "name": "Vacuna veterinaria",
            "price": "75",
            "vaccine_for_id": catalog_refs["specie_id"],
            "booster_frequency": "15d",
        },
        headers=headers,
    )
    assert vacuna.status_code == 201, vacuna.text
    categoria = client.post(
        f"{API}/exam-categories",
        json={"name": "Categoria veterinaria"},
        headers=headers,
    )
    assert categoria.status_code == 201, categoria.text
    examen = client.post(
        f"{API}/exam-names",
        json={
            "name": "Examen veterinario",
            "price": "90",
            "category_id": categoria.json()["id"],
        },
        headers=headers,
    )
    assert examen.status_code == 201, examen.text


def test_sin_permiso_de_catalogo(
    client: TestClient,
    invitado_user: User,
    invitado_password: str,
    auth_headers: Callable[[str, str], dict[str, str]],
) -> None:
    headers = auth_headers(invitado_user.username, invitado_password)
    assert client.get(f"{API}/species", headers=headers).status_code == 200
    assert client.post(f"{API}/species", json={"name": "X"}, headers=headers).status_code == 403