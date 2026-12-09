from pydantic import BaseModel


class HealthOut(BaseModel):
    status: str
    database: str


class ApiInfoOut(BaseModel):
    service: str
    version: str
    environment: str
    timezone: str
    currency_symbol: str
    modules: dict[str, str]
