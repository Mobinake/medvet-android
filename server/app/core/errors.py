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
