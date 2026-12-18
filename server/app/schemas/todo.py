from pydantic import BaseModel


class TodoOut(BaseModel):
    key: str
    label: str
    completed: bool
    blocked: bool
    optional: bool


class TodoListOut(BaseModel):
    items: list[TodoOut]
