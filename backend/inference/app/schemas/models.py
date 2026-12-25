from __future__ import annotations

from pydantic import BaseModel, Field


class DownloadModelRequest(BaseModel):
    hf_endpoint: str | None = Field(default=None, alias="hfEndpoint")
    auto_load: bool = Field(default=True, alias="autoLoad")

    model_config = {"populate_by_name": True}


class ModelInfoResponse(BaseModel):
    id: str
    name: str
    type: str
    dimension: int | None = None
    description: str
    languages: list[str]
    vramHint: str
    huggingFaceUrl: str
    state: str
    loaded: bool
    downloadProgress: float
    downloadedBytes: int
    totalBytes: int
    currentFile: str | None = None
    errorMessage: str | None = None
