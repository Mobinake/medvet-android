from fastapi import status


class DomainError(Exception):
    status_code = status.HTTP_409_CONFLICT
    code = "DOMAIN_ERROR"

    def __init__(self, detail: str, code: str | None = None) -> None:
        super().__init__(detail)
        self.detail = detail
        if code is not None:
            self.code = code


class AppointmentOverlapError(DomainError):
    status_code = status.HTTP_409_CONFLICT
    code = "CONFLICT_APPOINTMENT_OVERLAP"


class PaymentValidationError(DomainError):
    """Cobro inválido: montos, cuotas o servicios fuera de la regla de negocio."""

    status_code = status.HTTP_422_UNPROCESSABLE_ENTITY
    code = "PAYMENT_INVALID"


class PaymentAlreadySettledError(DomainError):
    """Alguno de los servicios ya tenía cobro o factura."""

    status_code = status.HTTP_409_CONFLICT
    code = "PAYMENT_ALREADY_SETTLED"


class InvoiceSerieMissingError(DomainError):
    """No hay serie de facturación activa y vigente: no se puede cobrar."""

    status_code = status.HTTP_409_CONFLICT
    code = "INVOICING_NO_SERIE"


class InvoiceSerieNumberRegressionError(DomainError):
    """El correlativo sólo avanza: retrocederlo reutiliza números emitidos."""

    status_code = status.HTTP_422_UNPROCESSABLE_ENTITY
    code = "INVOICING_NUMBER_REGRESSION"


class InvoiceSerieInUseError(DomainError):
    """La serie ya emitió facturas y no se puede borrar."""

    status_code = status.HTTP_409_CONFLICT
    code = "INVOICING_SERIE_IN_USE"


class InvalidMovementError(DomainError):
    """Cuerpo de movimiento inconsistente: signo, tipo o lote inválidos."""

    status_code = status.HTTP_422_UNPROCESSABLE_ENTITY
    code = "INVALID_STOCK_MOVEMENT"


class InsufficientStockError(DomainError):
    """La salida dejaría el stock (o los lotes consumibles) en negativo."""

    status_code = status.HTTP_409_CONFLICT
    code = "INSUFFICIENT_STOCK"


class LotTraceabilityError(DomainError):
    """El producto ya está trazado por lotes y la entrada no indicó lote."""

    status_code = status.HTTP_422_UNPROCESSABLE_ENTITY
    code = "LOT_REQUIRED"


class TemplateValidationError(DomainError):
    """Plantilla documental inválida: kind/text inconsistentes o render no aplicable."""

    status_code = status.HTTP_422_UNPROCESSABLE_ENTITY
    code = "TEMPLATE_INVALID"


class DocumentValidationError(DomainError):
    """Documento inválido: alcance, plantilla, tipo o contenido del archivo."""

    status_code = status.HTTP_422_UNPROCESSABLE_ENTITY
    code = "DOCUMENT_INVALID"


class DocumentTooLargeError(DomainError):
    """El archivo del documento supera el límite de 10 MB."""

    status_code = status.HTTP_413_CONTENT_TOO_LARGE
    code = "DOCUMENT_TOO_LARGE"


class SmtpNotConfiguredError(DomainError):
    """Falta host o remitente SMTP en la configuración de la clínica."""

    status_code = status.HTTP_409_CONFLICT
    code = "SMTP_NOT_CONFIGURED"


class SmtpSendFailedError(DomainError):
    """El servidor SMTP rechazó la conexión, las credenciales o el envío."""

    status_code = status.HTTP_502_BAD_GATEWAY
    code = "SMTP_SEND_FAILED"


class InvalidCsvReportError(DomainError):
    """Reporte CSV contable inexistente."""

    status_code = status.HTTP_400_BAD_REQUEST
    code = "INVALID_CSV_REPORT"


class SignupClosedError(DomainError):
    """El registro inicial ya se cerró porque existe al menos un usuario."""

    status_code = status.HTTP_403_FORBIDDEN
    code = "SIGNUP_CLOSED"
