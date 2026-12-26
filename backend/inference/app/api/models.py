from __future__ import annotations

import asyncio
from fastapi import APIRouter, HTTPException, Query

from app.registry.manager import registry
from app.schemas.models import DownloadModelRequest, ModelInfoResponse, RuntimeInfoResponse

router = APIRouter(prefix="/v1/models", tags=["models"])


@router.get("", response_model=list[ModelInfoResponse])
async def list_models() -> list[dict]:
    return registry.list_models()


@router.get("/runtime", response_model=RuntimeInfoResponse)
async def runtime_info() -> dict:
    return registry.get_runtime_info()


@router.post("/{model_id}/download", response_model=ModelInfoResponse)
async def download_model(model_id: str, body: DownloadModelRequest | None = None) -> dict:
    try:
        req = body or DownloadModelRequest()
        return registry.start_download(
            model_id,
            hf_token=req.hf_token,
            auto_load=req.auto_load,
        )
    except KeyError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(status_code=500, detail=str(exc)) from exc


@router.post("/{model_id}/load", response_model=ModelInfoResponse)
async def load_model(model_id: str, background: bool = Query(default=True)) -> dict:
    try:
        if background:
            return registry.start_load(model_id)
        return await asyncio.to_thread(registry.load, model_id)
    except KeyError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=409, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(status_code=500, detail=str(exc)) from exc


@router.post("/{model_id}/unload", response_model=ModelInfoResponse)
async def unload_model(model_id: str) -> dict:
    try:
        return await asyncio.to_thread(registry.unload, model_id)
    except KeyError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc


@router.delete("/{model_id}", response_model=ModelInfoResponse)
async def delete_model(model_id: str) -> dict:
    try:
        return await asyncio.to_thread(registry.delete_model, model_id)
    except KeyError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=409, detail=str(exc)) from exc
