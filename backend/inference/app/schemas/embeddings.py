from __future__ import annotations

from pydantic import BaseModel, Field


class TextEmbeddingRequest(BaseModel):
    query: str = Field(..., min_length=1)
    model_id: str = Field(..., min_length=1)


class TextEmbeddingResponse(BaseModel):
    query: str
    model_id: str
    dimension: int
    embedding: list[float]


class ImageEmbeddingResponse(BaseModel):
    model_id: str
    dimension: int
    embedding: list[float]
