from __future__ import annotations

import asyncio
from io import BytesIO
from fastapi import APIRouter, File, HTTPException, Query, UploadFile
from PIL import Image

from app.core.concurrency import inference_slot
from app.registry.manager import registry
from app.schemas.embeddings import ImageEmbeddingResponse, TextEmbeddingRequest, TextEmbeddingResponse

router = APIRouter(prefix="/v1/embeddings", tags=["embeddings"])


def _encode_text(query: str, model_id: str) -> list[float]:
    adapter = registry.get_embedding_adapter(model_id)
    return adapter.encode_text(query).tolist()


def _encode_image_bytes(data: bytes, model_id: str) -> list[float]:
    adapter = registry.get_embedding_adapter(model_id)
    with Image.open(BytesIO(data)) as img:
        img.load()
        return adapter.encode_image(img).tolist()


@router.post("/text", response_model=TextEmbeddingResponse)
async def text_embedding(body: TextEmbeddingRequest) -> TextEmbeddingResponse:
    try:
        cleaned = body.query.strip()
        async with inference_slot(body.model_id, registry.device):
            embedding = await asyncio.to_thread(_encode_text, cleaned, body.model_id)
        return TextEmbeddingResponse(
            query=cleaned,
            model_id=body.model_id,
            dimension=len(embedding),
            embedding=embedding,
        )
    except KeyError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(status_code=500, detail=str(exc)) from exc


@router.post("/image-file", response_model=ImageEmbeddingResponse)
async def image_file_embedding(
    file: UploadFile = File(...),
    model_id: str = Query(..., min_length=1),
) -> ImageEmbeddingResponse:
    try:
        content = await file.read()
        async with inference_slot(model_id, registry.device):
            embedding = await asyncio.to_thread(_encode_image_bytes, content, model_id)
        return ImageEmbeddingResponse(
            model_id=model_id,
            dimension=len(embedding),
            embedding=embedding,
        )
    except KeyError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(status_code=500, detail=str(exc)) from exc
