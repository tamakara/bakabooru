from __future__ import annotations

import asyncio
from concurrent.futures import ThreadPoolExecutor
from io import BytesIO
from fastapi import APIRouter, File, HTTPException, Query, UploadFile
from PIL import Image

from app.core.concurrency import inference_slot
from app.registry.manager import registry
from app.schemas.analysis import (
    BatchTagAnalyzeResponse,
    BatchTagItem,
    BatchVectorAnalyzeResponse,
    BatchVectorItem,
    PredictedTagItem,
    TagAnalyzeResponse,
    VectorAnalyzeResponse,
)

router = APIRouter(prefix="/v1/images", tags=["analysis"])

# Dedicated CPU pool for parallel PIL decoding so image I/O never stalls GPU slots.
_decode_pool = ThreadPoolExecutor(max_workers=8, thread_name_prefix="img-decode")


def _decode_image(image_bytes: bytes) -> Image.Image:
    img = Image.open(BytesIO(image_bytes))
    img.load()
    return img


def _decode_batch(raw_list: list[bytes]) -> list[tuple[Image.Image | None, str | None]]:
    def _one(data: bytes) -> tuple[Image.Image | None, str | None]:
        try:
            return _decode_image(data), None
        except Exception as exc:
            return None, f"图片解码失败: {exc}"

    if len(raw_list) <= 1:
        return [_one(d) for d in raw_list]
    return list(_decode_pool.map(_one, raw_list))


def _run_tags_img(img: Image.Image, model_id: str, threshold: float) -> list[PredictedTagItem]:
    adapter = registry.get_tagger_adapter(model_id)
    predicted = adapter.predict_tags(img, threshold=threshold)
    return [PredictedTagItem(name=t.name, score=t.score, category=t.category) for t in predicted]


def _run_vector_img(img: Image.Image, model_id: str) -> list[float]:
    adapter = registry.get_embedding_adapter(model_id)
    return adapter.encode_image(img).tolist()


def _run_tags_batch(images: list[Image.Image], model_id: str, threshold: float) -> list[list[PredictedTagItem]]:
    adapter = registry.get_tagger_adapter(model_id)
    batch_predicted = adapter.predict_tags_batch(images, threshold=threshold)
    return [
        [PredictedTagItem(name=t.name, score=t.score, category=t.category) for t in predicted]
        for predicted in batch_predicted
    ]


def _run_vectors_batch(images: list[Image.Image], model_id: str) -> list[list[float]]:
    adapter = registry.get_embedding_adapter(model_id)
    vectors = adapter.encode_images(images)
    return [vec.tolist() for vec in vectors]


@router.post("/tags", response_model=TagAnalyzeResponse)
async def analyze_tags(
    file: UploadFile = File(...),
    model_id: str = Query(..., min_length=1),
    threshold: float = Query(default=0.55, ge=0.0, le=1.0),
) -> TagAnalyzeResponse:
    try:
        content = await file.read()
        img = await asyncio.to_thread(_decode_image, content)
        try:
            async with inference_slot(model_id, registry.device):
                tags = await asyncio.to_thread(_run_tags_img, img, model_id, threshold)
        finally:
            img.close()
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
        img = await asyncio.to_thread(_decode_image, content)
        try:
            async with inference_slot(model_id, registry.device):
                embedding = await asyncio.to_thread(_run_vector_img, img, model_id)
        finally:
            img.close()
        return VectorAnalyzeResponse(model_id=model_id, dimension=len(embedding), embedding=embedding)
    except KeyError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(status_code=500, detail=str(exc)) from exc


@router.post("/tags/batch", response_model=BatchTagAnalyzeResponse)
async def analyze_tags_batch(
    files: list[UploadFile] = File(...),
    model_id: str = Query(..., min_length=1),
    threshold: float = Query(default=0.55, ge=0.0, le=1.0),
) -> BatchTagAnalyzeResponse:
    try:
        raw_list = [await f.read() for f in files]
        decoded = await asyncio.to_thread(_decode_batch, raw_list)
        valid_indices: list[int] = []
        valid_images: list[Image.Image] = []
        items: list[BatchTagItem] = [BatchTagItem() for _ in raw_list]

        for idx, (img, err) in enumerate(decoded):
            if img is not None:
                valid_indices.append(idx)
                valid_images.append(img)
            else:
                items[idx] = BatchTagItem(error=err or "图片解码失败")

        try:
            if valid_images:
                async with inference_slot(model_id, registry.device):
                    batch_tags = await asyncio.to_thread(_run_tags_batch, valid_images, model_id, threshold)
                for idx, tags in zip(valid_indices, batch_tags):
                    items[idx] = BatchTagItem(tags=tags)
        finally:
            for img in valid_images:
                img.close()

        return BatchTagAnalyzeResponse(model_id=model_id, items=items)
    except KeyError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(status_code=500, detail=str(exc)) from exc


@router.post("/vectors/batch", response_model=BatchVectorAnalyzeResponse)
async def analyze_vectors_batch(
    files: list[UploadFile] = File(...),
    model_id: str = Query(..., min_length=1),
) -> BatchVectorAnalyzeResponse:
    try:
        raw_list = [await f.read() for f in files]
        decoded = await asyncio.to_thread(_decode_batch, raw_list)
        valid_indices: list[int] = []
        valid_images: list[Image.Image] = []
        items: list[BatchVectorItem] = [BatchVectorItem() for _ in raw_list]
        dimension = 0

        for idx, (img, err) in enumerate(decoded):
            if img is not None:
                valid_indices.append(idx)
                valid_images.append(img)
            else:
                items[idx] = BatchVectorItem(error=err or "图片解码失败")

        try:
            if valid_images:
                async with inference_slot(model_id, registry.device):
                    batch_vecs = await asyncio.to_thread(_run_vectors_batch, valid_images, model_id)
                for idx, vec in zip(valid_indices, batch_vecs):
                    dimension = len(vec)
                    items[idx] = BatchVectorItem(embedding=vec)
        finally:
            for img in valid_images:
                img.close()

        return BatchVectorAnalyzeResponse(model_id=model_id, dimension=dimension, items=items)
    except KeyError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(status_code=500, detail=str(exc)) from exc
