from pydantic import BaseModel


class WhatsAppReminderOut(BaseModel):
    owner_id: int
    owner_name: str
    phone: str
    link: str
    message: str
    lines: list[str]
    boosters: int
    unpaid: int
    total: int


class WhatsAppRemindersOut(BaseModel):
    booster_days: int
    unpaid_days: int
    items: list[WhatsAppReminderOut]
    boosters: int
    unpaid: int
    clients: int
    with_phone: int
    without_phone: int
