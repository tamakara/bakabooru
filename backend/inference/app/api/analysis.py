from __future__ import annotations

import asyncio
from io import BytesIO
from fastapi import APIRouter, File, HTTPException, Query, UploadFile
from PIL import Image

from app.core.concurrency import inference_slot
from app.registry.manager import registry
from app.schemas.analysis import PredictedTagItem, TagAnalyzeResponse, VectorAnalyzeResponse

router = APIRouter(prefix="/v1/images", tags=["analysis"])


def _run_tags(image_bytes: bytes, model_id: str, threshold: float) -> list[PredictedTagItem]:
    adapter = registry.get_tagger_adapter(model_id)
    with Image.open(BytesIO(image_bytes)) as img:
        img.load()
        predicted = adapter.predict_tags(img, threshold=threshold)
        return [PredictedTagItem(name=t.name, score=t.score, category=t.category) for t in predicted]


def _run_vector(image_bytes: bytes, model_id: str) -> list[float]:
    adapter = registry.get_embedding_adapter(model_id)
    with Image.open(BytesIO(image_bytes)) as img:
        img.load()
        return adapter.encode_image(img).tolist()


@router.post("/tags", response_model=TagAnalyzeResponse)
async def analyze_tags(
    file: UploadFile = File(...),
    model_id: str = Query(..., min_length=1),
    threshold: float = Query(default=0.55, ge=0.0, le=1.0),
) -> TagAnalyzeResponse:
    try:
        content = await file.read()
        async with inference_slot(model_id, registry.device):
            tags = await asyncio.to_thread(_run_tags, content, model_id, threshold)
        return TagAnalyzeResponse(model_id=model_id, tags=tags)
    except KeyError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(status_code=500, detail=str(exc)) from exc


@router.post("/vectors", response_model=VectorAnalyzeResponse)
async def analyze_vectors(
    file: UploadFile = File(...),
    model_id: str = Query(..., min_length=1),
) -> VectorAnalyzeResponse:
    try:
        content = await file.read()
        async with inference_slot(model_id, registry.device):
            embedding = await asyncio.to_thread(_run_vector, content, model_id)
        return VectorAnalyzeResponse(model_id=model_id, dimension=len(embedding), embedding=embedding)
    except KeyError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(status_code=500, detail=str(exc)) from exc
