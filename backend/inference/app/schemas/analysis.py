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


class BatchTagItem(BaseModel):
    tags: list[PredictedTagItem] | None = None
    error: str | None = None


class BatchTagAnalyzeResponse(BaseModel):
    model_id: str
    items: list[BatchTagItem]


class BatchVectorItem(BaseModel):
    embedding: list[float] | None = None
    error: str | None = None


class BatchVectorAnalyzeResponse(BaseModel):
    model_id: str
    dimension: int
    items: list[BatchVectorItem]
