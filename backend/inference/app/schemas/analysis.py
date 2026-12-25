from __future__ import annotations

from pydantic import BaseModel


class PredictedTagItem(BaseModel):
    name: str
    score: float
    category: str = "general"


class TagAnalyzeResponse(BaseModel):
    model_id: str
    tags: list[PredictedTagItem]


class VectorAnalyzeResponse(BaseModel):
    model_id: str
    dimension: int
    embedding: list[float]
