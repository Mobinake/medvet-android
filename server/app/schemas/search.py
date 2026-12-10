from pydantic import BaseModel


class SearchItemOut(BaseModel):
    id: int
    type: str
    label: str
    subtitle: str


class SearchOut(BaseModel):
    q: str
    clients: list[SearchItemOut]
    animals: list[SearchItemOut]
    appointments: list[SearchItemOut]
