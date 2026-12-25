from __future__ import annotations

from pydantic import BaseModel


class TagAnalyzeResponse(BaseModel):
    model_id: str
    tags: dict[str, float]


class VectorAnalyzeResponse(BaseModel):
    model_id: str
    dimension: int
    embedding: list[float]
