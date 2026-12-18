from typing import Annotated

from fastapi import APIRouter, Depends, Path, Query, Response
from sqlalchemy.orm import Session

from app.api.deps import require_permission
from app.core import finance as finance_core
from app.core.clinical import today_local
from app.core.database import get_db
from app.models.user import User
from app.schemas.finance import (
    FinanceActivityOut,
    FinanceMonthOut,
    FinancePeriodOut,
    FinanceSummaryOut,
    TopDebtorOut,
)

router = APIRouter(prefix="/finance", tags=["finance"])

# Solo admin/administracion tienen la app invoicing en la matriz RBAC.
READ = "invoicing.view_invoice"


@router.get("/summary", response_model=FinanceSummaryOut)
def finance_summary(
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ))],
    year: Annotated[int | None, Query(ge=2000, le=2100)] = None,
    month: Annotated[int | None, Query(ge=1, le=12)] = None,
) -> FinanceSummaryOut:
    today = today_local()
    target_year = year if year is not None else today.year
    target_month = month if month is not None else today.month
    data = finance_core.summary(db, target_year, target_month)
    return FinanceSummaryOut(
        period=FinancePeriodOut(year=data["year"], month=data["month"]),
        billed=data["billed"],
        collected=data["collected"],
        pending=data["pending"],
        services_count=data["services_count"],
        top_debtors=[TopDebtorOut(**row) for row in data["top_debtors"]],
    )


@router.get("/activity/{year}", response_model=FinanceActivityOut)
def finance_activity(
    year: Annotated[int, Path(ge=2000, le=2100)],
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ))],
) -> FinanceActivityOut:
    months = finance_core.activity(db, year)
    return FinanceActivityOut(
        year=year,
        months=[FinanceMonthOut(**month) for month in months],
    )


@router.get("/csv/{report}/{year}")
def export_finance_csv(
    report: str,
    year: Annotated[int, Path(ge=2000, le=2100)],
    db: Annotated[Session, Depends(get_db)],
    _: Annotated[User, Depends(require_permission(READ))],
) -> Response:
    filename, content = finance_core.render_report(db, report, year)
    return Response(
        content=content,
        media_type="text/csv; charset=utf-8",
        headers={"Content-Disposition": f'attachment; filename="{filename}"'},
    )
