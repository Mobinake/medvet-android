from pydantic import BaseModel, ConfigDict, Field, field_validator


class SpecieOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str


class BreedOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str
    specie_id: int


class ColorOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str
    specie_id: int


class SpecieIn(BaseModel):
    name: str = Field(min_length=1, max_length=100)

    @field_validator("name", mode="before")
    @classmethod
    def _strip_name(cls, value: str) -> str:
        return value.strip() if isinstance(value, str) else value


class BreedIn(BaseModel):
    name: str = Field(min_length=1, max_length=100)
    specie_id: int = Field(ge=1)

    @field_validator("name", mode="before")
    @classmethod
    def _strip_name(cls, value: str) -> str:
        return value.strip() if isinstance(value, str) else value


class ColorIn(BaseModel):
    name: str = Field(min_length=1, max_length=100)
    specie_id: int = Field(ge=1)

    @field_validator("name", mode="before")
    @classmethod
    def _strip_name(cls, value: str) -> str:
        return value.strip() if isinstance(value, str) else value
