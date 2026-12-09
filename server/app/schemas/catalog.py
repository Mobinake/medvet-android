from pydantic import BaseModel, ConfigDict, Field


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


class BreedIn(BaseModel):
    name: str = Field(min_length=1, max_length=100)
    specie_id: int = Field(ge=1)


class ColorIn(BaseModel):
    name: str = Field(min_length=1, max_length=100)
    specie_id: int = Field(ge=1)
