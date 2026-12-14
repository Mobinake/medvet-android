"""Saneamiento de celdas CSV compartido por las exportaciones (#79).

why: Excel y LibreOffice interpretan `=`, `+`, `-`, `@`, tab y CR al inicio de
una celda como fórmula; un nombre de cliente o una nota cargados desde la app
ejecutarían código al abrir el archivo. Prefijar con `'` deja el texto literal.
"""

FORMULA_PREFIXES = ("=", "+", "-", "@", "\t", "\r")


def csv_cell(value: object) -> str:
    """Texto de la celda con prefijo neutralizante si arranca como fórmula."""
    text = "" if value is None else str(value)
    if text.startswith(FORMULA_PREFIXES):
        return "'" + text
    return text
