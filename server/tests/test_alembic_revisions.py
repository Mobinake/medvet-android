from pathlib import Path

from alembic.config import Config
from alembic.script import ScriptDirectory

SERVER_DIR = Path(__file__).resolve().parents[1]
ALEMBIC_VERSION_MAX_LEN = 32


def _alembic_directory() -> ScriptDirectory:
    cfg = Config(str(SERVER_DIR / "alembic.ini"))
    cfg.set_main_option("script_location", str(SERVER_DIR / "alembic"))
    return ScriptDirectory.from_config(cfg)


def test_alembic_revisions_fit_postgres_varchar32() -> None:
    """Todas las revisiones deben entrar en alembic_version.version_num VARCHAR(32)."""
    directory = _alembic_directory()
    revisions = list(directory.walk_revisions())
    assert revisions
    assert len(directory.get_heads()) == 1

    too_long = [
        f"{script.revision} ({len(script.revision)} chars)"
        for script in revisions
        if len(script.revision) > ALEMBIC_VERSION_MAX_LEN
    ]
    assert not too_long, f"Revisiones Alembic > {ALEMBIC_VERSION_MAX_LEN} chars: {too_long}"
