from __future__ import annotations

from pydantic import BaseModel, Field


class DownloadModelRequest(BaseModel):
    hf_endpoint: str | None = Field(default=None, alias="hfEndpoint")
    hf_token: str | None = Field(default=None, alias="hfToken")
    auto_load: bool = Field(default=False, alias="autoLoad")

    model_config = {"populate_by_name": True}


class ModelInfoResponse(BaseModel):
    id: str
    name: str
    type: str
    dimension: int | None = None
    defaultThreshold: float | None = None
    requiresAuth: bool = False
    description: str
    languages: list[str]
    vramHint: str
    huggingFaceUrl: str
    state: str
    loaded: bool
    loadState: str = "UNLOADED"
    loadError: str | None = None
    downloadProgress: float
    downloadedBytes: int
    totalBytes: int
    currentFile: str | None = None
    errorMessage: str | None = None
