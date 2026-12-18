from datetime import date

from pydantic import BaseModel


class FinancePeriodOut(BaseModel):
    year: int
    month: int


class TopDebtorOut(BaseModel):
    client_id: int
    client_name: str
    total_debt: str
    oldest_date: date
    days_owed: int
    unpaid_count: int


class FinanceSummaryOut(BaseModel):
    period: FinancePeriodOut
    billed: str
    collected: str
    pending: str
    services_count: int
    top_debtors: list[TopDebtorOut]


class FinanceMonthOut(BaseModel):
    month: int
    billed: str
    collected: str
    pending: str
    services_count: int


class FinanceActivityOut(BaseModel):
    year: int
    months: list[FinanceMonthOut]
